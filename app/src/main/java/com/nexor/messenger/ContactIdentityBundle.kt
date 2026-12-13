package com.nexor.messenger

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/**
 * Public contact identity that can be exchanged out-of-band (for example as a QR payload).
 * A bundle is NOT trusted merely because it was imported: users must compare its fingerprint
 * with the contact through a separate trusted channel before accepting it.
 */
data class ContactIdentityBundle(
    val nexorId: String,
    val encryptionPublicKeyJson: String,
    val signingPublicKeyJson: String
) {
    init {
        require(nexorId.isNotBlank()) { "Nexor ID is required" }
        require(encryptionPublicKeyJson.isNotBlank()) { "Encryption public key is required" }
        require(signingPublicKeyJson.isNotBlank()) { "Signing public key is required" }
    }

    /** SHA-256 over length-prefixed identity fields, shown as 60 hex characters. */
    fun fingerprint(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(canonicalBytes())
        return digest.joinToString("") { "%02X".format(it) }
            .chunked(4)
            .joinToString("-")
    }

    fun sameIdentityAs(other: ContactIdentityBundle): Boolean {
        if (nexorId != other.nexorId) return false
        return MessageDigest.isEqual(canonicalBytes(), other.canonicalBytes())
    }

    fun encode(): String = JSONObject()
        .put("version", CURRENT_VERSION)
        .put("nexorId", nexorId)
        .put("encryptionPublicKey", encryptionPublicKeyJson)
        .put("signingPublicKey", signingPublicKeyJson)
        .toString()

    private fun canonicalBytes(): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(CURRENT_VERSION)
            writeField(data, nexorId)
            writeField(data, encryptionPublicKeyJson)
            writeField(data, signingPublicKeyJson)
        }
        return output.toByteArray()
    }

    companion object {
        const val CURRENT_VERSION = 1

        fun decode(encoded: String): ContactIdentityBundle {
            require(encoded.length <= MAX_BUNDLE_LENGTH) { "Contact bundle is too large" }
            val json = JSONObject(encoded)
            require(json.getInt("version") == CURRENT_VERSION) { "Unsupported contact bundle version" }
            return ContactIdentityBundle(
                nexorId = json.getString("nexorId"),
                encryptionPublicKeyJson = json.getString("encryptionPublicKey"),
                signingPublicKeyJson = json.getString("signingPublicKey")
            )
        }

        private const val MAX_BUNDLE_LENGTH = 32_768

        private fun writeField(data: DataOutputStream, value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            data.writeInt(bytes.size)
            data.write(bytes)
        }
    }
}
