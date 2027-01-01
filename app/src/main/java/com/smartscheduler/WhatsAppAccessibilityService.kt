package com.smartscheduler
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.ContactsContract
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.*

class WhatsAppAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var job: Message? = null
    private var pkg = ""

    val busy get() = job != null || sending
    private var sending = false
    private var why = ""

    override fun onServiceConnected() {
        instance = this
        scope.launch { recoverSends(applicationContext) }
    }
    override fun onUnbind(intent: Intent?): Boolean { give("Accessibility service stopped"); instance = null; return false }
    override fun onDestroy() { instance = null; handler.removeCallbacksAndMessages(null); scope.cancel(); super.onDestroy() }
    override fun onInterrupt() {}

    /** Returns null if the attempt started, otherwise why it could not. */
    fun start(m: Message, hasFiles: Boolean): String? {
        if (hasFiles || m.text.isBlank()) return "Attachments need manual sending"
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !getSystemService(PowerManager::class.java).isInteractive) return "Phone was locked or screen off"
        if (busy) return "Another send was in progress"
        pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
            ?: return "WhatsApp not installed"
        job = m
        why = "WhatsApp did not open"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${m.phone}?text=${Uri.encode(m.text)}"))
                .setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        } catch (e: Exception) { job = null; return "Could not open WhatsApp" }
        poll(m.id, SystemClock.elapsedRealtime() + 20_000)
        return null
    }
    // Polls as well as listening, in case no further event arrives after the chat is drawn.
    private fun poll(id: Long, deadline: Long) {
        handler.postDelayed({
            if (job?.id == id) {
                attempt()
                if (job?.id == id) { if (SystemClock.elapsedRealtime() >= deadline) give(why) else poll(id, deadline) }
            }
        }, 1000)
    }
    /** Nothing was tapped: the message stays Ready and the user is asked to send it. */
    private fun give(reason: String) {
        val m = job ?: return
        job = null
        notifyUser(applicationContext, m.id, "Send this message manually", reason)
        scope.launch { Db.dao(applicationContext).log(History(messageId = m.id, time = System.currentTimeMillis(), event = "Not auto sent: $reason")) }
    }

    /** WhatsApp's window, even when an overlay is reported as the active one. */
    private fun whatsAppRoot(): AccessibilityNodeInfo? =
        rootInActiveWindow?.takeIf { it.packageName?.toString() == pkg }
            ?: windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isActive || it.isFocused) }
                .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName?.toString() == pkg } }

    private fun snapshot(n: AccessibilityNodeInfo, depth: Int, budget: IntArray): UiNode {
        // Cached text can lag behind the screen, for example while the prepared text is being filled in.
        if (n.isEditable) n.refresh()
        val children = ArrayList<UiNode>()
        if (depth < 40) for (i in 0 until n.childCount) {
            if (budget[0] <= 0) break
            budget[0]--
            n.getChild(i)?.let { children.add(snapshot(it, depth + 1, budget)) }
        }
        return UiNode(n.viewIdResourceName, n.text?.toString(), n.isEditable, n.isVisibleToUser, n.isEnabled, children, n)
    }

    /** Ready only if both the message box text and the chat title match. Null if WhatsApp is not in front. */
    private fun check(m: Message): Check? {
        val root = whatsAppRoot() ?: return null
        return verifyChat(snapshot(root, 0, intArrayOf(2000)), pkg, m.text, m.phone, uniqueContactName(this, m.phone))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        prefs(this).edit().putLong("lastEvent", System.currentTimeMillis()).apply()
        attempt()
    }
    private fun attempt() {
        val m = job ?: return
        when (val c = runCatching { check(m) }.getOrElse { Check.NotReady("Could not read the WhatsApp screen") }) {
            // Keep the last reason seen inside WhatsApp if the user has since left it.
            null -> return
            is Check.NotReady -> { why = c.reason; return }
            is Check.Ready -> {}
        }
        job = null
        sending = true
        scope.launch {
            withContext(NonCancellable) {
                // If anything throws from here on, whether a tap happened is unknown.
                var result = Status.UNVERIFIED
                var reason = "Check the chat in WhatsApp"
                try {
                    if (move(applicationContext, m.id, Status.SENDING)) {
                        // Check again: the screen may have changed during the database write.
                        val again = runCatching { check(m) }.getOrNull()
                        val tapped = again is Check.Ready &&
                            (again.send.source as? AccessibilityNodeInfo)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                        if (!tapped) reason = (again as? Check.NotReady)?.reason ?: "Send could not be tapped"
                        result = statusAfterSendStep(tapped)
                        if (tapped) delay(2000)
                    }
                } finally {
                    if (move(applicationContext, m.id, result)) {
                        val manual = result == Status.AWAITING_CONFIRMATION
                        if (manual) Db.dao(applicationContext).log(History(messageId = m.id, time = System.currentTimeMillis(), event = "Not auto sent: $reason"))
                        notifyUser(applicationContext, m.id, if (manual) "Send this message manually" else "Send tapped", reason)
                    }
                    sending = false
                }
            }
        }
    }
    companion object { var instance: WhatsAppAccessibilityService? = null }
}

fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
fun sendMode(c: Context) = sendModeFrom(prefs(c).getString("mode", null))
fun setSendMode(c: Context, m: SendMode) = prefs(c).edit().putString("mode", m.name).apply()
fun automatic(c: Context) = sendMode(c) == SendMode.AUTOMATIC
fun quietReminders(c: Context) = prefs(c).getBoolean("quiet", false)
fun setQuietReminders(c: Context, on: Boolean) = prefs(c).edit().putBoolean("quiet", on).apply()
fun handoffRules(c: Context) = HandoffRules(prefs(c).getLong("waMinMinutes", 10), prefs(c).getLong("waMaxDays", 14))
fun setHandoffRules(c: Context, min: Long, days: Long) =
    prefs(c).edit().putLong("waMinMinutes", min.coerceIn(1, 1440)).putLong("waMaxDays", days.coerceIn(1, 365)).apply()
/** Messages opened in WhatsApp and not yet answered. */
fun handoffMarks(c: Context): Set<String> = prefs(c).getStringSet("handoffs", emptySet()).orEmpty().toSet()
fun markHandoff(c: Context, id: Long) = prefs(c).edit().putStringSet("handoffs", handoffMarks(c) + "$id").putLong("ask", id).commit()
fun clearHandoff(c: Context, id: Long) = prefs(c).edit().putStringSet("handoffs", handoffMarks(c) - "$id").remove("ask").commit()

/** A send left over from a killed service has an unknown result and is never retried. */
suspend fun recoverSends(c: Context) {
    if (WhatsAppAccessibilityService.instance?.busy != true) Db.dao(c).sending().forEach { move(c, it.id, Status.UNVERIFIED) }
}
/** Saved name for this number, only if exactly one contact has that name. */
fun uniqueContactName(c: Context, phone: String): String? = runCatching {
    val lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode("+$phone"))
    // One contact can be returned on several rows (for example synced from two accounts).
    val found = c.contentResolver.query(lookup, arrayOf(ContactsContract.PhoneLookup._ID, ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
        ?.use { q -> buildList { while (q.moveToNext()) add(q.getLong(0) to q.getString(1)) } }.orEmpty()
    val name = found.distinct().singleOrNull()?.second ?: return null
    val same = c.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID),
        "${ContactsContract.Contacts.DISPLAY_NAME} = ?", arrayOf(name), null)?.use { it.count }
    name.takeIf { same == 1 }
}.getOrNull()
fun accessibilityOn(c: Context): Boolean {
    val me = ComponentName(c, WhatsAppAccessibilityService::class.java)
    return android.provider.Settings.Secure.getString(c.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == me }
}
