package com.nexor.messenger

/**
 * Bounded exponential retry schedule for the encrypted local outbox.
 * The message remains pending until a verified recipient receipt is accepted.
 */
internal object P2PRetryPolicy {
    private val delaysMillis = longArrayOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L, 900_000L)

    fun delayMillis(attemptNumber: Int): Long {
        require(attemptNumber >= 1) { "Attempt number must be positive" }
        return delaysMillis[(attemptNumber - 1).coerceAtMost(delaysMillis.lastIndex)]
    }
}
