package com.smartscheduler
import org.junit.Assert.*
import org.junit.Test

class StatusTest {
    @Test fun neverSentWithoutConfirmationStep() = assertFalse(Status.SCHEDULED.canMoveTo(Status.SENT))
    @Test fun noRetrigger() = assertFalse(Status.AWAITING_CONFIRMATION.canMoveTo(Status.AWAITING_CONFIRMATION))
    @Test fun phone() { assertTrue(validPhone("919876543210")); assertFalse(validPhone("0123")) }
    @Test fun sentNeedsSendingFirst() = assertFalse(Status.AWAITING_CONFIRMATION.canMoveTo(Status.SENT))
    @Test fun unverifiedIsNeverResent() = assertFalse(Status.UNVERIFIED.canMoveTo(Status.SENDING))
    @Test fun recipient() {
        assertTrue(recipientMatches("+91 98765 43210", "919876543210", null))
        assertFalse(recipientMatches("+91 98765 43211", "919876543210", null))
        assertTrue(recipientMatches("Alex", "919876543210", "Alex"))
        assertFalse(recipientMatches("Alex", "919876543210", null))
        assertFalse(recipientMatches("Alex Work", "919876543210", "Alex"))
    }
}
