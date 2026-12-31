package com.smartscheduler
import org.junit.Assert.*
import org.junit.Test

class StatusTest {
    @Test fun neverSentWithoutConfirmationStep() = assertFalse(Status.SCHEDULED.canMoveTo(Status.SENT))
    @Test fun noRetrigger() = assertFalse(Status.AWAITING_CONFIRMATION.canMoveTo(Status.AWAITING_CONFIRMATION))
    @Test fun phone() { assertTrue(validPhone("919876543210")); assertFalse(validPhone("0123")) }
}
