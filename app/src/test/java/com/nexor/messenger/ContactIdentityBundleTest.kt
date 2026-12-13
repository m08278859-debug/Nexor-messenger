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
    fun versionTwoBundleIncludesOlmKeysInFingerprint() {
        val olm = org.json.JSONObject()
            .put("curve25519_identity_key", "curve")
            .put("ed25519_signing_key", "ed")
            .put("one_time_key_id", "1")
            .put("one_time_curve25519_key", "otk")
            .put("one_time_key_signature", "sig")
            .toString()
        val original = ContactIdentityBundle("NEXOR123", "enc", "sign", olm)
        val decoded = ContactIdentityBundle.decode(original.encode())
        val changedOlm = ContactIdentityBundle("NEXOR123", "enc", "sign", olm.replace("otk", "changed"))
        assertTrue(original.sameIdentityAs(decoded))
        assertEquals(original.fingerprint(), decoded.fingerprint())
        assertFalse(original.fingerprint() == changedOlm.fingerprint())
        assertEquals(2, org.json.JSONObject(original.encode()).getInt("version"))
    }

    @Test
    fun versionOneBundleRemainsReadable() {
        val legacy = """{"version":1,"nexorId":"NEXOR123","encryptionPublicKey":"enc","signingPublicKey":"sign"}"""
        val decoded = ContactIdentityBundle.decode(legacy)
        assertEquals("NEXOR123", decoded.nexorId)
        assertEquals("enc", decoded.encryptionPublicKeyJson)
        assertEquals("sign", decoded.signingPublicKeyJson)
        assertEquals(null, decoded.olmPublicBundleJson)

        // JSON object key order/formatting is not part of the v1 wire contract.
        val reEncoded = org.json.JSONObject(decoded.encode())
        assertEquals(1, reEncoded.getInt("version"))
        assertEquals("NEXOR123", reEncoded.getString("nexorId"))
        assertEquals("enc", reEncoded.getString("encryptionPublicKey"))
        assertEquals("sign", reEncoded.getString("signingPublicKey"))
        assertFalse(reEncoded.has("olmPublicBundle"))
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
