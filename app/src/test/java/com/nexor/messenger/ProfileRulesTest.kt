package com.nexor.messenger

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRulesTest {
    @Test
    fun acceptsNicknamesWithinLengthRange() {
        assertTrue(ProfileRules.isValidNickname("Nexor"))
        assertTrue(ProfileRules.isValidNickname("A".repeat(24)))
    }

    @Test
    fun rejectsTooShortOrTooLongNicknames() {
        assertFalse(ProfileRules.isValidNickname("A"))
        assertFalse(ProfileRules.isValidNickname("A".repeat(25)))
        assertFalse(ProfileRules.isValidNickname("   "))
    }

    @Test
    fun rejectsControlCharacters() {
        assertFalse(ProfileRules.isValidNickname("Nexor\nAdmin"))
    }
}
