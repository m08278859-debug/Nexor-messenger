package com.nexor.messenger

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class UserProfile(val nickname: String, val userId: String, val phoneNumber: String? = null)

sealed class ProfileReadResult {
    data object Empty : ProfileReadResult()
    data class Loaded(val profile: UserProfile) : ProfileReadResult()
    data object Unreadable : ProfileReadResult()
}

/** Local-at-rest profile encryption only. This is not message E2EE. */
class LocalProfileStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun read(): ProfileReadResult {
        val encoded = preferences.getString(PROFILE_BLOB_KEY, null) ?: return ProfileReadResult.Empty
        return try {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            val json = JSONObject(String(decrypt(packed), StandardCharsets.UTF_8))
            val nickname = json.getString("nickname")
            val userId = json.getString("userId")
            if (!ProfileRules.isValidNickname(nickname) || userId.isBlank()) {
                ProfileReadResult.Unreadable
            } else {
                ProfileReadResult.Loaded(UserProfile(nickname, userId, json.optString("phoneNumber").takeIf { it.isNotBlank() }))
            }
        } catch (_: Exception) {
            ProfileReadResult.Unreadable
        }
    }

    fun save(profile: UserProfile) {
        require(ProfileRules.isValidNickname(profile.nickname))
        require(profile.userId.isNotBlank())
        require(profile.phoneNumber == null || ProfileRules.isValidOptionalPhone(profile.phoneNumber))
        val json = JSONObject().put("nickname", profile.nickname).put("userId", profile.userId).put("phoneNumber", profile.phoneNumber.orEmpty()).toString()
        val packed = encrypt(json.toByteArray(StandardCharsets.UTF_8))
        val encoded = Base64.encodeToString(packed, Base64.NO_WRAP)
        check(preferences.edit().putString(PROFILE_BLOB_KEY, encoded).commit()) {
            "Could not save encrypted profile"
        }
    }

    fun clear() {
        check(preferences.edit().clear().commit()) { "Could not clear encrypted profile" }
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
    }

    private fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(ASSOCIATED_DATA)
        return cipher.iv + cipher.doFinal(plaintext)
    }

    private fun decrypt(packed: ByteArray): ByteArray {
        require(packed.size > GCM_IV_LENGTH_BYTES) { "Invalid encrypted profile" }
        val iv = packed.copyOfRange(0, GCM_IV_LENGTH_BYTES)
        val ciphertext = packed.copyOfRange(GCM_IV_LENGTH_BYTES, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getExistingKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        cipher.updateAAD(ASSOCIATED_DATA)
        return cipher.doFinal(ciphertext)
    }

    private fun getExistingKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw IllegalStateException("The local profile encryption key is missing")
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFERENCES_NAME = "nexor_profile_secure"
        const val PROFILE_BLOB_KEY = "encrypted_profile_v1"
        const val KEY_ALIAS = "nexor_local_profile_aes_v1"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_LENGTH_BYTES = 12
        const val GCM_TAG_LENGTH_BITS = 128
        val ASSOCIATED_DATA = "NexorProfile:v1".toByteArray(StandardCharsets.UTF_8)
    }
}
