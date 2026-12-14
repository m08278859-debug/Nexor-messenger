package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class P2PRetryPolicyTest {
    @Test
    fun usesIncreasingBoundedDelays() {
        assertEquals(15_000L, P2PRetryPolicy.delayMillis(1))
        assertEquals(30_000L, P2PRetryPolicy.delayMillis(2))
        assertEquals(60_000L, P2PRetryPolicy.delayMillis(3))
        assertEquals(120_000L, P2PRetryPolicy.delayMillis(4))
        assertEquals(300_000L, P2PRetryPolicy.delayMillis(5))
        assertEquals(900_000L, P2PRetryPolicy.delayMillis(6))
        assertEquals(900_000L, P2PRetryPolicy.delayMillis(100))
    }

    @Test
    fun rejectsInvalidAttemptNumber() {
        assertThrows(IllegalArgumentException::class.java) {
            P2PRetryPolicy.delayMillis(0)
        }
    }
}
