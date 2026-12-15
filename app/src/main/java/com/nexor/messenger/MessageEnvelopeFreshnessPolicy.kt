package com.nexor.messenger

/**
 * Rejects malformed timestamps and envelopes dated implausibly far in the future.
 *
 * Old timestamps are intentionally accepted: the sender's encrypted local outbox may
 * remain undelivered while the recipient is offline. This policy is not a replay guard;
 * MessageReplayGuard independently rejects already accepted message IDs.
 */
class MessageEnvelopeFreshnessPolicy(
    private val nowEpochMillis: () -> Long = System::currentTimeMillis,
    private val maximumFutureSkewMillis: Long = DEFAULT_MAXIMUM_FUTURE_SKEW_MILLIS
) {
    init {
        require(maximumFutureSkewMillis >= 0L)
    }

    fun accepts(createdAtEpochMillis: Long): Boolean {
        if (createdAtEpochMillis <= 0L) return false
        val now = nowEpochMillis()
        if (now <= 0L) return false
        // Subtraction is safe after the ordering check and avoids now + skew overflow.
        if (createdAtEpochMillis <= now) return true
        return createdAtEpochMillis - now <= maximumFutureSkewMillis
    }

    companion object {
        const val DEFAULT_MAXIMUM_FUTURE_SKEW_MILLIS = 24L * 60L * 60L * 1000L
    }
}
