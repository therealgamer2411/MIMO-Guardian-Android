package com.stackcore.mimoguardian.sensor

/**
 * Recovery policy for a persisted fall-confirmation countdown.
 * A recent countdown resumes with its original remaining time. A very old or invalid
 * timestamp is discarded rather than generating a stale alert after a later app launch.
 */
object FallCountdownRecovery {
    const val CONFIRMATION_WINDOW_MS = 20_000L
    const val MAX_RECOVERABLE_PENDING_AGE_MS = 2 * 60_000L

    /** Returns remaining time (zero if due), or null for invalid/stale state. */
    fun remainingMillis(startedAtEpochMs: Long, nowEpochMs: Long): Long? {
        if (startedAtEpochMs <= 0L || nowEpochMs < startedAtEpochMs) return null
        val elapsed = nowEpochMs - startedAtEpochMs
        if (elapsed > MAX_RECOVERABLE_PENDING_AGE_MS) return null
        return (CONFIRMATION_WINDOW_MS - elapsed).coerceAtLeast(0L)
    }
}
