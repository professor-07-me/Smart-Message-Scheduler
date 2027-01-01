package com.smartscheduler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

private const val NOW = 1_800_000_000_000L
private const val MIN = 60_000L
private const val DAY = 86_400_000L
private val WA = Status.SCHEDULED_IN_WHATSAPP_UNVERIFIED

private fun msg(status: Status = Status.SCHEDULED, at: Long = NOW + DAY, repeat: String = "NONE", text: String = "Hi") =
    Message(id = 7, name = "Alex", phone = "919876543210", text = text, at = at, status = status, repeat = repeat)

/** Stands in for the database, alarm manager and WhatsApp. */
internal class FakePort(var status: Status, var installed: Boolean = true, var opens: Boolean = true) : HandoffPort {
    var alarm = status == Status.SCHEDULED
    var marked = false
    var alarmOnAtOpen: Boolean? = null
    override fun available() = installed
    private fun move(to: Status) = status.canMoveTo(to).also { if (it) status = to }
    override suspend fun pause(m: Message) = move(Status.PAUSED)
    override fun cancelAlarm(id: Long) { alarm = false }
    override fun open(m: Message): Boolean { alarmOnAtOpen = alarm; return opens }
    override suspend fun restore(m: Message) { if (move(Status.SCHEDULED)) alarm = true }
    var saves = true
    override fun marked(id: Long) = marked
    override fun mark(id: Long): Boolean { if (saves) marked = true; return saves }
    override fun unmark(id: Long) { marked = false }
}

class HandoffTest {
    private val rules = HandoffRules()
    private fun run(port: FakePort, m: Message = msg(port.status), files: Boolean = false) =
        runBlocking { startHandoff(m, files, NOW, rules, port) }

    @Test fun alarmIsOffBeforeWhatsAppOpens() {
        val p = FakePort(Status.SCHEDULED)
        assertNull(run(p))
        assertEquals(false, p.alarmOnAtOpen)
        assertEquals(Status.PAUSED, p.status)
        assertTrue(p.marked)
    }
    @Test fun lateAlarmCannotTriggerAfterHandoff() {
        for (s in listOf(Status.PAUSED, Status.DRAFT, WA))
            assertFalse(s.canMoveTo(Status.AWAITING_CONFIRMATION))
    }
    @Test fun alreadyTriggeredMessageIsNotOpened() {
        val p = FakePort(Status.AWAITING_CONFIRMATION)
        assertNotNull(run(p, msg(Status.SCHEDULED)))
        assertNull(p.alarmOnAtOpen)
    }
    @Test fun failedOpenRestoresSchedule() {
        val p = FakePort(Status.SCHEDULED, opens = false)
        assertNotNull(run(p))
        assertEquals(Status.SCHEDULED, p.status)
        assertTrue(p.alarm)
        assertFalse(p.marked)
    }
    @Test fun missingWhatsAppLeavesAlarmAlone() {
        val p = FakePort(Status.SCHEDULED, installed = false)
        assertNotNull(run(p))
        assertTrue(p.alarm)
        assertEquals(Status.SCHEDULED, p.status)
    }
    @Test fun ineligibleLeavesEverythingAlone() {
        val p = FakePort(Status.SCHEDULED)
        assertNotNull(run(p, files = true))
        assertTrue(p.alarm)
        assertNull(p.alarmOnAtOpen)
    }
    @Test fun draftStaysDraftUntilAnswered() {
        val p = FakePort(Status.DRAFT)
        assertNull(run(p))
        assertEquals(Status.DRAFT, p.status)
    }
    @Test fun answers() {
        assertEquals(WA, handoffAnswer(Status.DRAFT, true))
        assertEquals(WA, handoffAnswer(Status.PAUSED, true))
        assertEquals(Status.DRAFT, handoffAnswer(Status.PAUSED, false))
        assertNull(handoffAnswer(Status.DRAFT, false))
        for (s in Status.entries - Status.DRAFT - Status.PAUSED) {
            assertNull(handoffAnswer(s, true)); assertNull(handoffAnswer(s, false))
        }
    }
    @Test fun handedOffCanOnlyStopBeingTracked() =
        assertEquals(listOf(Status.CANCELLED), Status.entries.filter { WA.canMoveTo(it) })
    @Test fun handedOffCannotBeHandedOffAgain() = assertNotNull(handoffProblem(msg(WA), false, NOW, rules))
    @Test fun timeLimits() {
        fun ok(at: Long, r: HandoffRules = rules) = handoffProblem(msg(at = at), false, NOW, r) == null
        assertFalse(ok(NOW + 11 * MIN)); assertTrue(ok(NOW + 12 * MIN))
        assertTrue(ok(NOW + 14 * DAY)); assertFalse(ok(NOW + 14 * DAY + 1))
        assertTrue(ok(NOW + 5 * MIN, HandoffRules(minMinutes = 1)))
        assertTrue(ok(NOW + 20 * DAY, HandoffRules(maxDays = 30)))
    }
    @Test fun contentLimits() {
        assertNotNull(handoffProblem(msg(repeat = "DAILY"), false, NOW, rules))
        assertNotNull(handoffProblem(msg(text = " "), false, NOW, rules))
        assertNotNull(handoffProblem(msg(), true, NOW, rules))
    }
    @Test fun automaticIsOffUnlessChosenAgain() {
        assertEquals(SendMode.MANUAL, sendModeFrom(null))
        assertEquals(SendMode.MANUAL, sendModeFrom("garbage"))
        assertEquals(SendMode.AUTOMATIC, sendModeFrom("AUTOMATIC"))
    }
    @Test fun pauseAndResume() {
        assertTrue(Status.SCHEDULED.canMoveTo(Status.PAUSED))
        assertTrue(Status.PAUSED.canMoveTo(Status.SCHEDULED))
        assertTrue(canResume(msg(Status.PAUSED), NOW))
        assertFalse(canResume(msg(Status.PAUSED, at = NOW), NOW))
        assertFalse(canResume(msg(Status.DRAFT), NOW))
    }
    /** Every transition that existed before 0.3 is unchanged, apart from PAUSED to DRAFT. */
    @Test fun manualModeTransitionsUnchanged() {
        val before = mapOf(
            Status.DRAFT to setOf(Status.CANCELLED),
            Status.SCHEDULED to setOf(Status.AWAITING_CONFIRMATION, Status.PAUSED, Status.CANCELLED),
            Status.PAUSED to setOf(Status.SCHEDULED, Status.CANCELLED, Status.DRAFT),
            Status.AWAITING_CONFIRMATION to setOf(Status.SENDING, Status.UNVERIFIED, Status.FAILED, Status.CANCELLED),
            Status.SENDING to setOf(Status.AWAITING_CONFIRMATION, Status.SENT, Status.UNVERIFIED, Status.FAILED),
        )
        val old = Status.entries - WA
        for (from in old) assertEquals(from.name, before[from].orEmpty(), old.filter { from.canMoveTo(it) }.toSet())
    }
    @Test fun repeatTimesUnchanged() {
        val utc = java.time.ZoneOffset.UTC
        assertEquals(NOW + DAY, nextTime(NOW, "DAILY", NOW, utc))
        assertEquals(NOW + 7 * DAY, nextTime(NOW, "WEEKLY", NOW, utc))
        assertEquals(NOW, nextTime(NOW, "NONE", NOW + DAY, utc))
    }
}
