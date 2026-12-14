package com.nexor.messenger

/**
 * Runs one bounded delivery pass. The transport must perform real P2P delivery and
 * validate the recipient's authenticated receipt before returning true.
 *
 * This class deliberately does not pretend to discover peers: peer discovery and
 * transport are provided by the networking layer.
 */
class DeliveryQueueRunner(
    private val queue: LocalDeliveryQueue,
    private val transport: PendingDeliveryTransport,
    private val clock: () -> Long = System::currentTimeMillis
) {
    suspend fun runOnce(batchSize: Int = 20): DeliveryPassResult {
        require(batchSize in 1..100)
        val now = clock()
        val expired = queue.removeExpired(now)
        val due = queue.due(now, batchSize)
        var delivered = 0
        var deferred = 0

        for (envelope in due) {
            // A previous attempt may have taken long enough for this item to expire.
            if (envelope.expiresAt <= clock()) {
                queue.removeExpired(clock())
                deferred++
                continue
            }

            val acknowledged = try {
                transport.deliver(envelope)
            } catch (_: Exception) {
                false
            }

            if (acknowledged) {
                // Transport contract: true means the authenticated recipient receipt
                // has already been checked against this message and recipient device.
                queue.markDelivered(envelope.messageId)
                delivered++
            } else {
                val retryAt = clock() + retryDelayMillis(envelope.attempts)
                queue.scheduleRetry(envelope.messageId, retryAt)
                deferred++
            }
        }

        return DeliveryPassResult(
            attempted = due.size,
            delivered = delivered,
            deferred = deferred,
            expiredRemoved = expired,
            remaining = queue.pendingCount()
        )
    }

    companion object {
        /** Exponential retry: 5s, 10s, 20s ... capped at 30 minutes. */
        fun retryDelayMillis(previousAttempts: Int): Long {
            val exponent = previousAttempts.coerceIn(0, 9)
            val base = 5_000L shl exponent
            return base.coerceAtMost(30L * 60 * 1000)
        }
    }
}

data class DeliveryPassResult(
    val attempted: Int,
    val delivered: Int,
    val deferred: Int,
    val expiredRemoved: Int,
    val remaining: Int
)
