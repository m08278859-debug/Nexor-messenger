package com.nexor.messenger

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Wraps the vodozemac pickle-encryption key with an AES-GCM key held by Android
 * Keystore. Only the wrapped bytes are persisted in app-private preferences.
 *
 * The returned 32-byte value exists in process memory for the duration of a
 * native call; callers must not log it or send it over the network.
 */
class VodozemacKeyStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun loadOrCreatePickleKey(): ByteArray {
        val wrapped = preferences.getString(WRAPPED_KEY, null)
        if (wrapped != null) return decrypt(Base64.decode(wrapped, Base64.NO_WRAP))

        val raw = ByteArray(32).also(SecureRandom()::nextBytes)
        val encrypted = encrypt(raw)
        check(preferences.edit().putString(WRAPPED_KEY, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
            "Unable to persist the encrypted vodozemac key"
        }
        return raw
    }

    private fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateWrappingKey())
        val ciphertext = cipher.doFinal(plaintext)
        return cipher.iv + ciphertext
    }

    private fun decrypt(payload: ByteArray): ByteArray {
        require(payload.size > GCM_IV_BYTES) { "Invalid encrypted vodozemac key record" }
        val iv = payload.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = payload.copyOfRange(GCM_IV_BYTES, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateWrappingKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext).also {
            check(it.size == PICKLE_KEY_BYTES) { "Invalid vodozemac pickle key length" }
        }
    }

    private fun getOrCreateWrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "nexor_vodozemac_pickle_wrap_v1"
        const val PREFS_NAME = "nexor_vodozemac_secure"
        const val WRAPPED_KEY = "wrapped_pickle_key_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val PICKLE_KEY_BYTES = 32
    }
}
