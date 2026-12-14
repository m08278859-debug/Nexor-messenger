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
 * V2 records authenticate their purpose/version with GCM AAD. Legacy V1 wrapped
 * keys remain readable so existing Olm accounts and sessions are not discarded.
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

        val raw = ByteArray(PICKLE_KEY_BYTES).also(SecureRandom()::nextBytes)
        val encrypted = encrypt(raw)
        check(preferences.edit().putString(WRAPPED_KEY, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
            "Unable to persist the encrypted vodozemac key"
        }
        return raw
    }

    private fun encrypt(plaintext: ByteArray): ByteArray {
        require(plaintext.size == PICKLE_KEY_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateWrappingKey())
        cipher.updateAAD(V2_AAD)
        val ciphertext = cipher.doFinal(plaintext)
        return V2_MAGIC + cipher.iv + ciphertext
    }

    private fun decrypt(payload: ByteArray): ByteArray {
        val isV2 = payload.size >= V2_MAGIC.size && payload.copyOfRange(0, V2_MAGIC.size).contentEquals(V2_MAGIC)
        val iv: ByteArray
        val ciphertext: ByteArray
        val cipher = Cipher.getInstance(TRANSFORMATION)
        if (isV2) {
            require(payload.size > V2_MAGIC.size + GCM_IV_BYTES + GCM_TAG_BYTES) {
                "Invalid encrypted vodozemac key record"
            }
            iv = payload.copyOfRange(V2_MAGIC.size, V2_MAGIC.size + GCM_IV_BYTES)
            ciphertext = payload.copyOfRange(V2_MAGIC.size + GCM_IV_BYTES, payload.size)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateWrappingKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(V2_AAD)
        } else {
            // Legacy V1 layout: [12-byte IV][ciphertext + GCM tag].
            require(payload.size > GCM_IV_BYTES + GCM_TAG_BYTES) {
                "Invalid legacy encrypted vodozemac key record"
            }
            iv = payload.copyOfRange(0, GCM_IV_BYTES)
            ciphertext = payload.copyOfRange(GCM_IV_BYTES, payload.size)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateWrappingKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        }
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
        const val GCM_TAG_BYTES = 16
        const val PICKLE_KEY_BYTES = 32
        val V2_MAGIC = byteArrayOf(0x4e, 0x58, 0x4b, 0x32) // "NXK2"
        val V2_AAD = "NEXOR_OLM_PICKLE_KEY_V2".toByteArray(Charsets.UTF_8)
    }
}
