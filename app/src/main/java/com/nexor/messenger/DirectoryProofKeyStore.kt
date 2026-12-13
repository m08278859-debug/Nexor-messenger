package com.nexor.messenger

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.MessageDigest

/**
 * Separate device-ownership key for directory registration.
 * Its private half never leaves Android Keystore; it is not the chat signing key.
 */
class DirectoryProofKeyStore {
    fun publicKeyBase64(nexterId: String): String {
        val pair = loadOrCreate(nexterId)
        return Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP)
    }

    fun sign(nexterId: String, challenge: String): String {
        require(challenge.isNotBlank())
        val pair = loadOrCreate(nexterId)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(pair.private)
        signer.update(challenge.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(signer.sign(), Base64.NO_WRAP)
    }

    private fun loadOrCreate(nexterId: String): java.security.KeyPair {
        require(nexterId.matches(Regex("[A-Fa-f0-9]{6,32}")))
        val alias = aliasFor(nexterId)
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val privateKey = keyStore.getKey(alias, null) as? java.security.PrivateKey
        val certificate = keyStore.getCertificate(alias)
        if (privateKey != null && certificate != null) {
            return java.security.KeyPair(certificate.publicKey, privateKey)
        }

        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        generator.initialize(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKeyPair()
    }

    private fun aliasFor(nexterId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(nexterId.uppercase().toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        return "nexter_directory_proof_$digest"
    }
}
