package com.stackcore.mimoguardian.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FallCountdownRecoveryTest {
    @Test fun freshCountdownResumesWithOriginalRemainingTime() {
        assertEquals(12_000L, FallCountdownRecovery.remainingMillis(100_000L, 108_000L))
    }

    @Test fun elapsedCountdownResumesAsImmediatelyDue() {
        assertEquals(0L, FallCountdownRecovery.remainingMillis(100_000L, 121_000L))
    }

    @Test fun staleCountdownIsDiscardedInsteadOfSendingOldSos() {
        assertNull(FallCountdownRecovery.remainingMillis(
            100_000L,
            100_000L + FallCountdownRecovery.MAX_RECOVERABLE_PENDING_AGE_MS + 1L
        ))
    }

    @Test fun invalidOrFutureTimestampIsRejected() {
        assertNull(FallCountdownRecovery.remainingMillis(0L, 10_000L))
        assertNull(FallCountdownRecovery.remainingMillis(20_000L, 10_000L))
    }
}
