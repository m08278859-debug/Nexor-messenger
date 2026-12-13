package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactIdentityBundleTest {
    @Test
    fun roundTripPreservesIdentityAndFingerprint() {
        val encryption = MessageCryptoIdentity.generate().exportPublicKey()
        val signing = MessageSigningIdentity.generate().exportPublicKey()
        val original = ContactIdentityBundle("NEXOR123", encryption, signing)

        val decoded = ContactIdentityBundle.decode(original.encode())

        assertTrue(original.sameIdentityAs(decoded))
        assertEquals(original.fingerprint(), decoded.fingerprint())
        assertEquals(64, original.fingerprint().count { it.isLetterOrDigit() })
    }

    @Test
    fun changingEitherPublicKeyChangesFingerprint() {
        val first = ContactIdentityBundle("NEXOR123", "encryption-A", "signing-A")
        val changedEncryption = ContactIdentityBundle("NEXOR123", "encryption-B", "signing-A")
        val changedSigning = ContactIdentityBundle("NEXOR123", "encryption-A", "signing-B")

        assertFalse(first.fingerprint() == changedEncryption.fingerprint())
        assertFalse(first.fingerprint() == changedSigning.fingerprint())
        assertFalse(first.sameIdentityAs(changedEncryption))
    }

    @Test
    fun rejectsUnsupportedVersionAndOversizedPayload() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ContactIdentityBundle.decode("""{"version":99,"nexorId":"x","encryptionPublicKey":"e","signingPublicKey":"s"}""")
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ContactIdentityBundle.decode(" ".repeat(32_769))
        }
    }
}
