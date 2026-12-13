package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactTrustPolicyTest {
    @Test
    fun distinguishesUnknownMatchingAndChangedKeys() {
        val first = ContactIdentityBundle("CONTACT1", "enc-A", "sign-A")
        val same = ContactIdentityBundle("CONTACT1", "enc-A", "sign-A")
        val changed = ContactIdentityBundle("CONTACT1", "enc-B", "sign-A")

        assertEquals(ContactTrustStatus.UNKNOWN_CONTACT, ContactTrustPolicy.evaluate(null, first))
        assertEquals(ContactTrustStatus.VERIFIED_MATCH, ContactTrustPolicy.evaluate(first, same))
        assertEquals(ContactTrustStatus.KEY_CHANGED, ContactTrustPolicy.evaluate(first, changed))
    }

    @Test
    fun fingerprintComparisonAcceptsGroupedDisplayButRejectsWrongValue() {
        val bundle = ContactIdentityBundle("CONTACT2", "enc", "sign")
        val grouped = bundle.fingerprint().chunked(4).joinToString("-")
        assertTrue(ContactTrustPolicy.matchesDisplayedFingerprint(bundle, grouped))
        assertFalse(ContactTrustPolicy.matchesDisplayedFingerprint(bundle, "00".repeat(32)))
        assertFalse(ContactTrustPolicy.matchesDisplayedFingerprint(bundle, "not-a-fingerprint"))
    }
}
