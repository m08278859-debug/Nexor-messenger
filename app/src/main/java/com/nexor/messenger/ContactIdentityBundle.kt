package com.nexor.messenger

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/**
 * Public contact identity exchanged directly (for example as a QR payload).
 * Imported keys are not trusted until the fingerprint is checked through a separate channel.
 *
 * Version 2 additionally carries the public vodozemac/Olm account bundle. Version 1
 * remains readable so existing contacts are not silently discarded.
 */
data class ContactIdentityBundle(
    val nexorId: String,
    val encryptionPublicKeyJson: String,
    val signingPublicKeyJson: String,
    val olmPublicBundleJson: String? = null
) {
    init {
        require(nexorId.isNotBlank()) { "Nexor ID is required" }
        require(encryptionPublicKeyJson.isNotBlank()) { "Encryption public key is required" }
        require(signingPublicKeyJson.isNotBlank()) { "Signing public key is required" }
        olmPublicBundleJson?.let { encoded ->
            require(encoded.length <= MAX_OLM_BUNDLE_LENGTH) { "Olm public bundle is too large" }
            val json = JSONObject(encoded)
            require(json.has("curve25519_identity_key")) { "Olm identity key is missing" }
            require(json.has("ed25519_signing_key")) { "Olm signing key is missing" }
            require(json.has("one_time_key_id")) { "Olm one-time key ID is missing" }
            require(json.has("one_time_curve25519_key")) { "Olm one-time key is missing" }
            require(json.has("one_time_key_signature")) { "Olm one-time key signature is missing" }
        }
    }

    /** SHA-256 over length-prefixed identity fields, shown as 64 hex characters. */
    fun fingerprint(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(canonicalBytes())
        return digest.joinToString("") { "%02X".format(it) }
            .chunked(4)
            .joinToString("-")
    }

    fun sameIdentityAs(other: ContactIdentityBundle): Boolean =
        MessageDigest.isEqual(canonicalBytes(), other.canonicalBytes())

    fun encode(): String {
        val version = if (olmPublicBundleJson == null) LEGACY_VERSION else CURRENT_VERSION
        val json = JSONObject()
            .put("version", version)
            .put("nexorId", nexorId)
            .put("encryptionPublicKey", encryptionPublicKeyJson)
            .put("signingPublicKey", signingPublicKeyJson)
        if (olmPublicBundleJson != null) json.put("olmPublicBundle", olmPublicBundleJson)
        return json.toString()
    }

    private fun canonicalBytes(): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            val version = if (olmPublicBundleJson == null) LEGACY_VERSION else CURRENT_VERSION
            data.writeInt(version)
            writeField(data, nexorId)
            writeField(data, encryptionPublicKeyJson)
            writeField(data, signingPublicKeyJson)
            if (olmPublicBundleJson != null) writeField(data, olmPublicBundleJson)
        }
        return output.toByteArray()
    }

    companion object {
        const val CURRENT_VERSION = 2
        private const val LEGACY_VERSION = 1
        private const val MAX_BUNDLE_LENGTH = 32_768
        private const val MAX_OLM_BUNDLE_LENGTH = 8_192

        fun decode(encoded: String): ContactIdentityBundle {
            require(encoded.length <= MAX_BUNDLE_LENGTH) { "Contact bundle is too large" }
            val json = JSONObject(encoded)
            return when (json.getInt("version")) {
                LEGACY_VERSION -> ContactIdentityBundle(
                    nexorId = json.getString("nexorId"),
                    encryptionPublicKeyJson = json.getString("encryptionPublicKey"),
                    signingPublicKeyJson = json.getString("signingPublicKey")
                )
                CURRENT_VERSION -> ContactIdentityBundle(
                    nexorId = json.getString("nexorId"),
                    encryptionPublicKeyJson = json.getString("encryptionPublicKey"),
                    signingPublicKeyJson = json.getString("signingPublicKey"),
                    olmPublicBundleJson = json.getString("olmPublicBundle")
                )
                else -> throw IllegalArgumentException("Unsupported contact bundle version")
            }
        }

        private fun writeField(data: DataOutputStream, value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            data.writeInt(bytes.size)
            data.write(bytes)
        }
    }
}
