package com.nexor.messenger

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageEnvelopeFreshnessPolicyTest {
    @Test
    fun acceptsCurrentAndOlderMessagesForOfflineDelivery() {
        val policy = MessageEnvelopeFreshnessPolicy(nowEpochMillis = { 1_800_000_000_000L })

        assertTrue(policy.accepts(1_800_000_000_000L))
        assertTrue(policy.accepts(1_700_000_000_000L))
    }

    @Test
    fun acceptsSmallClockSkewButRejectsImplausiblyFutureTimestamp() {
        val now = 1_800_000_000_000L
        val policy = MessageEnvelopeFreshnessPolicy(nowEpochMillis = { now })

        assertTrue(policy.accepts(now + 60_000L))
        assertFalse(policy.accepts(now + 25L * 60L * 60L * 1000L))
    }

    @Test
    fun rejectsInvalidTimestampsAndInvalidLocalClock() {
        assertFalse(MessageEnvelopeFreshnessPolicy(nowEpochMillis = { 1_800_000_000_000L }).accepts(0L))
        assertFalse(MessageEnvelopeFreshnessPolicy(nowEpochMillis = { 0L }).accepts(1L))
    }

    @Test
    fun rejectsOverflowingFutureTimestamp() {
        val policy = MessageEnvelopeFreshnessPolicy(nowEpochMillis = { 1L })
        assertFalse(policy.accepts(Long.MAX_VALUE))
    }
}
