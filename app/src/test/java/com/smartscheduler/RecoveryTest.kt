package com.smartscheduler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

private const val NOW = 1_800_000_000_000L
private fun msg(status: Status, at: Long = NOW + 86_400_000) =
    Message(id = 7, name = "Alex", phone = "919876543210", text = "Hi", at = at, status = status)

class RecoveryTest {
    private fun start(p: FakePort) = runBlocking { startHandoff(msg(p.status), false, NOW, HandoffRules(), p) }
    private fun recover(p: FakePort) = runBlocking { holdIfHandedOff(msg(p.status), p) }

    @Test fun deathBeforePauseIsHeldOnRestart() {
        val p = FakePort(Status.SCHEDULED).apply { mark(7) }
        assertTrue(recover(p))
        assertEquals(Status.PAUSED, p.status); assertFalse(p.alarm); assertTrue(p.marked)
    }
    @Test fun repeatedRecoveryNeverRearms() {
        val p = FakePort(Status.SCHEDULED); start(p)
        repeat(2) { assertTrue(recover(p)) }
        assertFalse(p.alarm)
    }
    @Test fun unsavedMarkerChangesNothing() {
        val p = FakePort(Status.SCHEDULED).apply { saves = false }
        assertNotNull(start(p))
        assertEquals(Status.SCHEDULED, p.status); assertTrue(p.alarm); assertNull(p.alarmOnAtOpen)
    }
    @Test fun failedOpenRestoresAndClearsMarker() {
        val p = FakePort(Status.SCHEDULED, opens = false); start(p)
        assertTrue(p.alarm); assertFalse(p.marked)
    }
    @Test fun failedReopenKeepsEarlierHandoff() {
        val p = FakePort(Status.SCHEDULED); start(p); p.opens = false; start(p)
        assertTrue(p.marked); assertFalse(p.alarm); assertEquals(Status.PAUSED, p.status)
    }
    @Test fun editingHandoffForcesDraft() {
        assertEquals(Status.DRAFT, statusForSave(Status.SCHEDULED, true))
        assertEquals(Status.SCHEDULED, statusForSave(Status.SCHEDULED, false))
    }
    @Test fun confirmationAfterRestart() {
        val p = FakePort(Status.SCHEDULED); start(p); recover(p)
        assertEquals(Status.SCHEDULED_IN_WHATSAPP_UNVERIFIED, handoffAnswer(p.status, true))
    }
    @Test fun rejectionGivesDraftWithoutAlarm() {
        val p = FakePort(Status.SCHEDULED); start(p)
        assertEquals(Status.DRAFT, handoffAnswer(p.status, false))
        assertFalse(p.alarm)
    }
    @Test fun ordinaryMessageIsNotHeld() {
        val p = FakePort(Status.SCHEDULED)
        assertFalse(recover(p)); assertTrue(p.alarm)
    }
    @Test fun oldAlarmAfterEditIsIgnored() {
        assertTrue(staleAlarm(msg(Status.SCHEDULED), NOW))
        assertFalse(staleAlarm(msg(Status.SCHEDULED, NOW), NOW))
    }
    @Test fun pauseAndResume() {
        assertTrue(Status.SCHEDULED.canMoveTo(Status.PAUSED))
        assertTrue(canResume(msg(Status.PAUSED), NOW))
        assertFalse(canResume(msg(Status.PAUSED, NOW - 1), NOW))
    }
    @Test fun cancellationWarningIsExplicit() {
        assertTrue(STOP_TRACKING_WARNING.contains("does NOT cancel"))
    }
}
