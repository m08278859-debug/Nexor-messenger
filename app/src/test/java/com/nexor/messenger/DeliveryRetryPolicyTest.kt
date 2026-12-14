package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Test

class DeliveryRetryPolicyTest {
    @Test fun retryDelayStartsAtFiveSeconds() {
        assertEquals(5_000L, DeliveryQueueRunner.retryDelayMillis(0))
    }

    @Test fun retryDelayDoublesAndCapsAtThirtyMinutes() {
        assertEquals(10_000L, DeliveryQueueRunner.retryDelayMillis(1))
        assertEquals(30L * 60 * 1000, DeliveryQueueRunner.retryDelayMillis(20))
    }

    @Test fun negativeAttemptCountUsesInitialDelay() {
        assertEquals(5_000L, DeliveryQueueRunner.retryDelayMillis(-1))
    }
}
