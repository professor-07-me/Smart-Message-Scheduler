package com.smartscheduler
import android.app.*
import android.content.*
import android.os.Build
import androidx.room.withTransaction
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*

private fun alarmIntent(c: Context, id: Long) = PendingIntent.getBroadcast(c, id.toInt(),
    Intent(c, AlarmReceiver::class.java).putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

fun setAlarm(c: Context, m: Message) {
    val am = c.getSystemService(AlarmManager::class.java)
    if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
        try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, m.at, alarmIntent(c, m.id)) }
        catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, m.at, alarmIntent(c, m.id)) }
    else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, m.at, alarmIntent(c, m.id))
}
fun cancelAlarm(c: Context, id: Long) = c.getSystemService(AlarmManager::class.java).cancel(alarmIntent(c, id))

private fun BroadcastReceiver.async(block: suspend () -> Unit) {
    val result = goAsync()
    CoroutineScope(Dispatchers.IO).launch { try { block() } catch (e: Exception) { android.util.Log.e("Scheduler", "Receiver failed", e) } finally { result.finish() } }
}
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = async {
        val id = i.getLongExtra("id", -1)
        var next: Message? = null
        val fired = Db.get(c).withTransaction {
            val m = Db.dao(c).get(id)
            val ok = m != null && move(c, id, Status.AWAITING_CONFIRMATION)
            if (ok && m != null && m.repeat != "NONE") {
                val n = m.copy(id = 0, status = Status.SCHEDULED, at = nextTime(m.anchor, m.repeat, maxOf(m.at, System.currentTimeMillis())))
                next = n.copy(id = Db.dao(c).create(n, Db.dao(c).files(id)))
            }
            ok
        }
        next?.let { setAlarm(c, it) }
        if (fired) withContext(Dispatchers.Main) {
            var reason = "Tap to open WhatsApp"
            if (automatic(c)) {
                val problem = runCatching {
                    val m = Db.dao(c).get(id)
                    val service = WhatsAppAccessibilityService.instance
                    if (service == null || m == null) "Accessibility service is not running"
                    else service.start(m, Db.dao(c).files(id).isNotEmpty())
                }.getOrElse { "Automatic sending failed to start" }
                if (problem == null) return@withContext
                reason = "$problem. Tap to send manually."
            }
            notifyUser(c, id, "Message ready to send", reason)
        }
    }
}
fun notifyUser(c: Context, id: Long, title: String, body: String) {
    val nm = c.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("send", "Send reminders", NotificationManager.IMPORTANCE_HIGH))
    val open = PendingIntent.getActivity(c, id.toInt(), Intent(c, MainActivity::class.java).putExtra("id", id)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    nm.notify(id.toInt(), NotificationCompat.Builder(c, "send").setSmallIcon(android.R.drawable.ic_dialog_email)
        .setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setContentIntent(open).setAutoCancel(true).build())
}
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = async { recoverSends(c); Db.dao(c).pending().forEach { m -> runCatching { setAlarm(c, m) } } }
}
