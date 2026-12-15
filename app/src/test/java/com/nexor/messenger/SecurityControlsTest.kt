package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityControlsTest {
    @Test
    fun identifierRejectsPathAndControlCharacters() {
        assertTrue(SecurityInputPolicy.isSafeIdentifier("device-01:user"))
        assertFalse(SecurityInputPolicy.isSafeIdentifier("../private"))
        assertFalse(SecurityInputPolicy.isSafeIdentifier("name\nforged"))
    }

    @Test
    fun utf8LimitCountsBytesNotCharacters() {
        assertTrue(SecurityInputPolicy.isBoundedUtf8("abc", 3))
        assertFalse(SecurityInputPolicy.isBoundedUtf8("я", 1))
    }

    @Test
    fun fileNameRejectsTraversalAndSeparators() {
        assertTrue(SecurityInputPolicy.isSafeFileName("photo_01.png"))
        assertFalse(SecurityInputPolicy.isSafeFileName("../photo.png"))
        assertFalse(SecurityInputPolicy.isSafeFileName("folder\\photo.png"))
        assertFalse(SecurityInputPolicy.isSafeFileName(".."))
    }

    @Test
    fun limiterDoesNotExpireAnEventAtMonotonicTimeZeroPrematurely() {
        val limiter = SecuritySlidingWindowRateLimiter(1, 1_000, 1)
        assertTrue(limiter.allow("deviceA", 0))
        assertFalse(limiter.allow("deviceA", 1))
        assertTrue(limiter.allow("deviceA", 1_000))
    }

    @Test
    fun limiterAllowsOnlyConfiguredCountWithinWindow() {
        val limiter = SecuritySlidingWindowRateLimiter(2, 1_000, 10)
        assertTrue(limiter.allow("deviceA", 100))
        assertTrue(limiter.allow("deviceA", 200))
        assertFalse(limiter.allow("deviceA", 300))
        assertTrue(limiter.allow("deviceA", 1_101))
    }

    @Test
    fun limiterFailsClosedOnClockRollbackAndTableExhaustion() {
        val limiter = SecuritySlidingWindowRateLimiter(3, 10_000, 1)
        assertTrue(limiter.allow("deviceA", 500))
        assertFalse(limiter.allow("deviceA", 499))
        assertFalse(limiter.allow("deviceB", 501))
        assertEquals(1, limiter.trackedSubjectCount())
    }

    @Test
    fun limiterExpiresOldSubjectsBeforeRejectingNewOnes() {
        val limiter = SecuritySlidingWindowRateLimiter(1, 100, 1)
        assertTrue(limiter.allow("deviceA", 10))
        assertTrue(limiter.allow("deviceB", 111))
    }
}
