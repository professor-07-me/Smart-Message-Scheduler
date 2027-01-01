package com.smartscheduler

enum class Status {
    DRAFT, SCHEDULED, PAUSED, AWAITING_CONFIRMATION, SENDING, UNVERIFIED, SENT, FAILED, CANCELLED, SCHEDULED_IN_WHATSAPP_UNVERIFIED;
    fun canMoveTo(n: Status) = when (this) {
        DRAFT -> n == CANCELLED || n == SCHEDULED_IN_WHATSAPP_UNVERIFIED
        SCHEDULED -> n == AWAITING_CONFIRMATION || n == PAUSED || n == CANCELLED
        PAUSED -> n == SCHEDULED || n == CANCELLED || n == DRAFT || n == SCHEDULED_IN_WHATSAPP_UNVERIFIED
        AWAITING_CONFIRMATION -> n == SENDING || n == UNVERIFIED || n == FAILED || n == CANCELLED
        SENDING -> n == AWAITING_CONFIRMATION || n == SENT || n == UNVERIFIED || n == FAILED
        UNVERIFIED -> false
        SENT, FAILED, CANCELLED -> false
        // "Stop tracking" only. It cannot cancel anything in WhatsApp.
        SCHEDULED_IN_WHATSAPP_UNVERIFIED -> n == CANCELLED
    }
}
/** Next occurrence after [after], counted from the first date so month ends do not drift. */
fun nextTime(anchor: Long, repeat: String, after: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Long {
    val start = java.time.Instant.ofEpochMilli(anchor).atZone(zone)
    var n = 0L
    var t = anchor
    while (t <= after) {
        n++
        t = when (repeat) {
            "DAILY" -> start.plusDays(n); "WEEKLY" -> start.plusWeeks(n); "MONTHLY" -> start.plusMonths(n)
            else -> return anchor
        }.toInstant().toEpochMilli()
    }
    return t
}
fun validPhone(s: String) = s.matches(Regex("[1-9][0-9]{7,14}"))

/** A chat title is trusted if it is exactly the number, or the unique saved name for it. */
fun recipientMatches(title: String, phone: String, savedName: String?): Boolean {
    val t = normalizeText(title).replace('\u202f', ' ').replace('\u2011', '-')
    return if (t.matches(Regex("[+0-9 ()-]+"))) t.filter(Char::isDigit) == phone else savedName != null && t == savedName
}
