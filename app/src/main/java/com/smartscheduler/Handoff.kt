package com.smartscheduler

/** "Schedule in WhatsApp": the user sets the schedule inside WhatsApp. This app cannot see or check it. */
enum class SendMode { MANUAL, WHATSAPP, AUTOMATIC }

/** Unknown or missing means Manual. The old "auto" preference is deliberately not read. */
fun sendModeFrom(stored: String?) = SendMode.entries.firstOrNull { it.name == stored } ?: SendMode.MANUAL

/** What this app checks before a handoff. WhatsApp decides what it really accepts, so these can be changed in Settings. */
data class HandoffRules(val minMinutes: Long = 10, val maxDays: Long = 14, val typingMinutes: Long = 2)

fun handoffProblem(m: Message, hasFiles: Boolean, now: Long, rules: HandoffRules): String? = when {
    m.status !in listOf(Status.DRAFT, Status.SCHEDULED, Status.PAUSED) -> "This message can no longer be handed to WhatsApp"
    hasFiles -> "Schedule in WhatsApp is text only. Use Manual mode for attachments"
    m.repeat != "NONE" -> "Schedule in WhatsApp is one-time only. Use Manual mode for repeats"
    m.text.isBlank() -> "Enter a message"
    !validPhone(m.phone) -> "Check the number and country code"
    m.at < now + (rules.minMinutes + rules.typingMinutes) * 60_000 ->
        "Pick a time at least ${rules.minMinutes + rules.typingMinutes} minutes from now"
    m.at > now + rules.maxDays * 86_400_000 -> "Pick a time within ${rules.maxDays} days"
    else -> null
}

interface HandoffPort {
    fun available(): Boolean
    /** True only if the message moved from Scheduled to Paused, so its alarm can no longer act. */
    suspend fun pause(m: Message): Boolean
    fun cancelAlarm(id: Long)
    fun open(m: Message): Boolean
    suspend fun restore(m: Message)
    fun marked(id: Long): Boolean
    /** Must be on disk before returning true, so it survives process death. */
    fun mark(id: Long): Boolean
    fun unmark(id: Long)
}

/** Returns null if WhatsApp was opened, otherwise why not. The app's alarm is off before WhatsApp opens. */
suspend fun startHandoff(m: Message, hasFiles: Boolean, now: Long, rules: HandoffRules, port: HandoffPort): String? {
    handoffProblem(m, hasFiles, now, rules)?.let { return it }
    if (!port.available()) return "Regular WhatsApp is needed (not WhatsApp Business)"
    val wasScheduled = m.status == Status.SCHEDULED
    val had = port.marked(m.id)
    if (!port.mark(m.id)) return "Could not save the handoff. Nothing was changed"
    if (wasScheduled && !port.pause(m)) {
        if (!had) port.unmark(m.id)
        return "This message has already triggered"
    }
    port.cancelAlarm(m.id)
    if (!port.open(m)) {
        // An earlier unanswered handoff stays held: it may already be scheduled in WhatsApp.
        if (!had) {
            port.unmark(m.id)
            if (wasScheduled) port.restore(m)
        }
        return "Could not open WhatsApp"
    }
    return null
}

/** True if this message has an unanswered handoff: its alarm is turned off and it must not fire. */
suspend fun holdIfHandedOff(m: Message, port: HandoffPort): Boolean {
    if (!port.marked(m.id) || m.status !in listOf(Status.SCHEDULED, Status.PAUSED)) return false
    if (m.status == Status.SCHEDULED) port.pause(m)
    port.cancelAlarm(m.id)
    return true
}

/** An edit of an unanswered handoff is kept as a Draft, so it can never gain a second alarm. */
fun statusForSave(requested: Status, replacesHandoff: Boolean) = if (replacesHandoff) Status.DRAFT else requested

/** An alarm arriving well before the saved time belongs to an older version of the message. */
fun staleAlarm(m: Message, now: Long) = m.at > now + 60_000

/** New status after the user answers "did you schedule it?", or null to leave it unchanged. */
fun handoffAnswer(status: Status, scheduled: Boolean): Status? = when {
    status != Status.DRAFT && status != Status.PAUSED -> null
    scheduled -> Status.SCHEDULED_IN_WHATSAPP_UNVERIFIED
    status == Status.PAUSED -> Status.DRAFT
    else -> null
}

fun canResume(m: Message, now: Long) = m.status == Status.PAUSED && m.at > now

const val STOP_TRACKING_WARNING = "This does NOT cancel the message in WhatsApp. It will still be sent unless you " +
    "delete it there: open the chat, then its scheduled messages."
const val DOUBLE_SEND_WARNING = "If this message is already scheduled in WhatsApp, continuing can send it twice. " +
    "Check WhatsApp's scheduled messages first."
