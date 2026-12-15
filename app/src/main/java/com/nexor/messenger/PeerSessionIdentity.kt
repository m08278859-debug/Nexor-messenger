package com.nexor.messenger

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/**
 * Stable binding between a conversation's Olm ratchet and the contact's long-term
 * device identity. One-time prekeys are intentionally excluded because they rotate.
 */
object PeerSessionIdentity {
    fun fingerprint(
        nexorId: String,
        curve25519IdentityKey: String,
        ed25519SigningKey: String,
        messageSigningPublicKeyJson: String
    ): String {
        require(SecurityInputPolicy.isSafeIdentifier(nexorId)) { "Invalid peer ID" }
        require(curve25519IdentityKey.isNotBlank() && curve25519IdentityKey.length <= 256) {
            "Invalid Curve25519 identity key"
        }
        require(ed25519SigningKey.isNotBlank() && ed25519SigningKey.length <= 256) {
            "Invalid Ed25519 signing key"
        }
        require(messageSigningPublicKeyJson.isNotBlank() &&
            messageSigningPublicKeyJson.toByteArray(Charsets.UTF_8).size <= 16_384) {
            "Invalid message-signing public key"
        }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            listOf(nexorId, curve25519IdentityKey, ed25519SigningKey, messageSigningPublicKeyJson).forEach { value ->
                val field = value.toByteArray(Charsets.UTF_8)
                out.writeInt(field.size)
                out.write(field)
            }
        }
        return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun matches(stored: String?, candidate: String): Boolean {
        if (stored == null || !stored.matches(Regex("[0-9a-f]{64}")) ||
            !candidate.matches(Regex("[0-9a-f]{64}"))) return false
        return MessageDigest.isEqual(
            stored.toByteArray(Charsets.US_ASCII),
            candidate.toByteArray(Charsets.US_ASCII)
        )
    }
}
