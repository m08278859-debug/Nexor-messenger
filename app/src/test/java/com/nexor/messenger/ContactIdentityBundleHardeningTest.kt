package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactIdentityBundleHardeningTest {
    @Test
    fun rejectsUnsafeContactIdentifiers() {
        assertThrows(IllegalArgumentException::class.java) {
            ContactIdentityBundle("../CONTACT", "enc", "sign")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ContactIdentityBundle("CONTACT\\n2", "enc", "sign")
        }
    }

    @Test
    fun rejectsOversizedUtf8BundleEvenWhenCharacterCountIsSmaller() {
        val oversizedMultibyte = "я".repeat(17_000)
        assertTrue(oversizedMultibyte.length < 32_768)
        assertThrows(IllegalArgumentException::class.java) {
            ContactIdentityBundle("CONTACT3", oversizedMultibyte, "sign")
        }
    }

    @Test
    fun roundTripsSupportedIdentityBundle() {
        val bundle = ContactIdentityBundle("CONTACT4", "enc-key", "sign-key")
        val decoded = ContactIdentityBundle.decode(bundle.encode())
        assertTrue(bundle.sameIdentityAs(decoded))
        assertEquals(bundle.fingerprint(), decoded.fingerprint())
        assertFalse(bundle.fingerprint().isBlank())
    }
}
