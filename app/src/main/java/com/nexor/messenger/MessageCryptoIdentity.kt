package com.nexor.messenger

import android.util.Base64
import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.TinkJsonProtoKeysetFormat
import com.google.crypto.tink.hybrid.HybridConfig
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException

/**
 * HPKE-based message confidentiality primitive.
 *
 * IMPORTANT:
 * - This encrypts to a recipient public key; only its matching private key can decrypt.
 * - HPKE alone does NOT authenticate the sender. Contact-key verification and message
 *   signatures must be implemented before this is presented as complete E2EE.
 * - Private key serialization is deliberately not exposed here. It must be persisted only
 *   through an Android Keystore-protected encrypted keyset store.
 */
class MessageCryptoIdentity private constructor(
    private val privateKeyset: KeysetHandle
) {
    fun exportPublicKey(): String {
        val publicKeyset = privateKeyset.publicKeysetHandle
        return TinkJsonProtoKeysetFormat.serializeKeysetWithoutSecret(publicKeyset)
    }

    fun decrypt(ciphertextBase64: String, conversationContext: String): String {
        require(conversationContext.isNotBlank()) { "Conversation context is required" }
        val ciphertext = try {
            Base64.decode(ciphertextBase64, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            throw GeneralSecurityException("Invalid encrypted message encoding")
        }
        val decryptor = privateKeyset.getPrimitive(HybridDecrypt::class.java)
        val plaintext = decryptor.decrypt(ciphertext, contextInfo(conversationContext))
        return String(plaintext, StandardCharsets.UTF_8)
    }

    companion object {
        private const val HPKE_TEMPLATE =
            "DHKEM_X25519_HKDF_SHA256_HKDF_SHA256_AES_256_GCM"
        private const val CONTEXT_PREFIX = "NexorMessage:v1:"

        init {
            HybridConfig.register()
        }

        fun generate(): MessageCryptoIdentity {
            val template = KeyTemplates.get(HPKE_TEMPLATE)
            return MessageCryptoIdentity(KeysetHandle.generateNew(template))
        }

        fun encryptFor(
            recipientPublicKeyJson: String,
            plaintext: String,
            conversationContext: String
        ): String {
            require(plaintext.isNotEmpty()) { "Message cannot be empty" }
            require(conversationContext.isNotBlank()) { "Conversation context is required" }

            val recipientPublicKey = TinkJsonProtoKeysetFormat.parseKeysetWithoutSecret(
                recipientPublicKeyJson
            )
            val encryptor = recipientPublicKey.getPrimitive(HybridEncrypt::class.java)
            val ciphertext = encryptor.encrypt(
                plaintext.toByteArray(StandardCharsets.UTF_8),
                contextInfo(conversationContext)
            )
            return Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        }

        private fun contextInfo(conversationContext: String): ByteArray =
            (CONTEXT_PREFIX + conversationContext).toByteArray(StandardCharsets.UTF_8)
    }
}
