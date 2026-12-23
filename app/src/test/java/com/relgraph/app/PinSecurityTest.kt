package com.relgraph.app

import com.relgraph.app.domain.security.PinLockoutTracker
import com.relgraph.app.domain.security.PinSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinSecurityTest {

    @Test
    fun saltedSha256VerifiesPinAndGeneratesUniqueSalts() {
        val h1 = PinSecurity.hashPin("4829")
        val h2 = PinSecurity.hashPin("4829")
        assertNotEquals(h1.saltBase64, h2.saltBase64)
        assertNotEquals(h1.hashBase64, h2.hashBase64)

        assertTrue(PinSecurity.verifyPin("4829", h1.hashBase64, h1.saltBase64))
        assertTrue(PinSecurity.verifyPin("4829", h2.hashBase64, h2.saltBase64))
        assertFalse(PinSecurity.verifyPin("4828", h1.hashBase64, h1.saltBase64))
        assertFalse(PinSecurity.verifyPin("", h1.hashBase64, h1.saltBase64))
        assertFalse(PinSecurity.verifyPin("4829", "invalid!!!", h1.saltBase64))
    }

    @Test
    fun lockoutTriggersAfterFiveFailuresAndExpiresAfterThirtySeconds() {
        var fakeNow = 1_000_000L
        val tracker = PinLockoutTracker(
            maxAttempts = 5,
            lockoutDurationMs = 30_000L,
            clockMs = { fakeNow }
        )

        repeat(4) {
            tracker.recordFailure("p1")
            assertFalse(tracker.isLockedOut("p1"))
            assertEquals(0, tracker.remainingLockoutSeconds("p1"))
        }

        // 5th failure locks for 30 seconds
        tracker.recordFailure("p1")
        assertTrue(tracker.isLockedOut("p1"))
        assertEquals(30, tracker.remainingLockoutSeconds("p1"))

        // Advance 12.5 seconds -> 18 seconds remaining
        fakeNow += 12_500L
        assertTrue(tracker.isLockedOut("p1"))
        assertEquals(18, tracker.remainingLockoutSeconds("p1"))

        // Advance past 30 seconds -> auto resets
        fakeNow += 18_000L
        assertFalse(tracker.isLockedOut("p1"))
        assertEquals(0, tracker.remainingLockoutSeconds("p1"))
        assertEquals(0, tracker.getSnapshot("p1").failedAttempts)

        // Successful unlock resets counter
        tracker.recordFailure("p1")
        tracker.recordFailure("p1")
        tracker.recordSuccess("p1")
        assertEquals(0, tracker.getSnapshot("p1").failedAttempts)
    }
}
