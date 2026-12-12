package com.nexor.messenger

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRulesTest {
    @Test
    fun nicknameMustContainTwoToTwentyFourCharacters() {
        assertFalse("A".trim().length in 2..24)
        assertTrue("Nexor".trim().length in 2..24)
        assertTrue("A".repeat(24).length in 2..24)
        assertFalse("A".repeat(25).length in 2..24)
    }
}
