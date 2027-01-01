package com.smartscheduler
import android.content.*
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

fun openWhatsApp(c: Context, m: Message, files: List<Attachment>) {
    try { share(c, m, files) } catch (e: Exception) { toast(c, "Could not open: ${e.message}") }
}
private fun share(c: Context, m: Message, files: List<Attachment>) {
    if (files.any { !File(it.path).exists() }) { toast(c, "Attachment missing"); return }
    val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { c.packageManager.getLaunchIntentForPackage(it) != null }
    val intent = if (files.isEmpty()) {
        Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${m.phone}?text=${Uri.encode(m.text)}"))
    } else {
        val uris = ArrayList(files.map { FileProvider.getUriForFile(c, "${c.packageName}.files", File(it.path)) })
        c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("message", m.text))
        toast(c, "Choose ${m.name} (+${m.phone}). Text is also copied.")
        Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = files.map { it.mime }.distinct().singleOrNull()
                ?: files.map { it.mime.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_TEXT, m.text)
            clipData = ClipData.newRawUri("files", uris[0]).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    intent.setPackage(pkg)
    try { c.startActivity(if (pkg == null) Intent.createChooser(intent, "Send with") else intent) }
    catch (e: ActivityNotFoundException) { toast(c, "No app can open this") }
}
fun canScheduleInWhatsApp(c: Context) = c.packageManager.getLaunchIntentForPackage("com.whatsapp") != null
/** Opens the prepared chat only. The user schedules it there. */
fun openForScheduling(c: Context, m: Message): Boolean = runCatching {
    c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${m.phone}?text=${Uri.encode(m.text)}")).setPackage("com.whatsapp"))
    toast(c, "Long-press Send, choose ${whenText(m.at)}, then return to this app")
}.isSuccess
fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()
