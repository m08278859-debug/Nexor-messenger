package com.nexor.messenger

import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.PublicKeySign
import com.google.crypto.tink.PublicKeyVerify
import com.google.crypto.tink.TinkJsonProtoKeysetFormat
import com.google.crypto.tink.signature.SignatureConfig
import java.security.GeneralSecurityException
import java.util.Base64

/**
 * Device signing identity. The public key must be verified out-of-band by the contact
 * (for example by comparing a safety number/QR fingerprint) before it is trusted.
 */
class MessageSigningIdentity private constructor(
    private val privateKeyset: KeysetHandle
) {
    fun exportPublicKey(): String =
        TinkJsonProtoKeysetFormat.serializeKeysetWithoutSecret(privateKeyset.publicKeysetHandle)

    fun sign(data: ByteArray): String {
        require(data.isNotEmpty()) { "Nothing to sign" }
        val signer = privateKeyset.getPrimitive(PublicKeySign::class.java)
        return Base64.getEncoder().withoutPadding().encodeToString(signer.sign(data))
    }

    internal companion object {
        private const val KEY_TEMPLATE = "ECDSA_P256"

        init {
            SignatureConfig.register()
        }

        fun fromKeysetHandle(handle: KeysetHandle) = MessageSigningIdentity(handle)

        fun generate(): MessageSigningIdentity =
            MessageSigningIdentity(KeysetHandle.generateNew(KeyTemplates.get(KEY_TEMPLATE)))

        fun verify(publicKeyJson: String, data: ByteArray, signatureBase64: String) {
            require(data.isNotEmpty()) { "Nothing to verify" }
            val signature = try {
                Base64.getDecoder().decode(signatureBase64)
            } catch (_: IllegalArgumentException) {
                throw GeneralSecurityException("Invalid signature encoding")
            }
            val publicKeyset = TinkJsonProtoKeysetFormat.parseKeysetWithoutSecret(publicKeyJson)
            val verifier = publicKeyset.getPrimitive(PublicKeyVerify::class.java)
            verifier.verify(signature, data)
        }
    }
}
