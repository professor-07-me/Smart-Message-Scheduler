package com.smartscheduler
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.ContactsContract
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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

    private fun node(id: String): AccessibilityNodeInfo? =
        rootInActiveWindow?.takeIf { it.packageName == pkg }?.findAccessibilityNodeInfosByViewId("$pkg:id/$id")?.firstOrNull()

    /** The send button, only if both the text and the chat title match. */
    private fun verifiedSend(m: Message): AccessibilityNodeInfo? {
        if (node("entry")?.text?.toString()?.trim() != m.text.trim()) { why = "Chat with the prepared text was not found"; return null }
        val title = node("conversation_contact_name")?.text?.toString()
        if (title == null || !recipientMatches(title, m.phone, uniqueContactName(this, m.phone))) { why = "Recipient could not be verified"; return null }
        return node("send").also { if (it == null) why = "Send button not found" }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        prefs(this).edit().putLong("lastEvent", System.currentTimeMillis()).apply()
        attempt()
    }
    private fun attempt() {
        val m = job ?: return
        if (runCatching { verifiedSend(m) }.getOrNull() == null) return
        job = null
        sending = true
        scope.launch {
            withContext(NonCancellable) {
                var result = Status.UNVERIFIED
                try {
                    if (move(applicationContext, m.id, Status.SENDING)) {
                        // Check again: the screen may have changed during the database write.
                        if (verifiedSend(m)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) result = Status.FAILED
                        else delay(2000)
                    }
                } finally {
                    if (move(applicationContext, m.id, result)) notifyUser(applicationContext, m.id,
                        if (result == Status.FAILED) "Automatic send failed" else "Send tapped", "Check the chat in WhatsApp")
                    sending = false
                }
            }
        }
    }
    companion object { var instance: WhatsAppAccessibilityService? = null }
}

fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
fun automatic(c: Context) = prefs(c).getBoolean("auto", false)
fun setAutomatic(c: Context, on: Boolean) = prefs(c).edit().putBoolean("auto", on).apply()

/** A send left over from a killed service has an unknown result and is never retried. */
suspend fun recoverSends(c: Context) {
    if (WhatsAppAccessibilityService.instance?.busy != true) Db.dao(c).sending().forEach { move(c, it.id, Status.UNVERIFIED) }
}
/** Saved name for this number, only if exactly one contact has that name. */
fun uniqueContactName(c: Context, phone: String): String? = runCatching {
    val lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode("+$phone"))
    val names = c.contentResolver.query(lookup, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
        ?.use { q -> buildList { while (q.moveToNext()) add(q.getString(0)) } }.orEmpty()
    val name = names.singleOrNull() ?: return null
    val same = c.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID),
        "${ContactsContract.Contacts.DISPLAY_NAME} = ?", arrayOf(name), null)?.use { it.count }
    name.takeIf { same == 1 }
}.getOrNull()
fun accessibilityOn(c: Context): Boolean {
    val me = ComponentName(c, WhatsAppAccessibilityService::class.java)
    return android.provider.Settings.Secure.getString(c.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == me }
}
