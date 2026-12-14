package com.nexor.messenger

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Device-local owner gate. It deliberately has no network client or server dependency.
 * This only protects the local owner panel; it is not a remote account or server identity.
 */
class AdminCredentialStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile private var unlocked = false

    fun isConfigured(): Boolean =
        prefs.contains(SALT_KEY) && prefs.contains(HASH_KEY)

    @Synchronized
    fun setup(password: CharArray, confirmation: CharArray) {
        try {
            require(password.size >= MIN_PASSWORD_LENGTH) {
                "Пароль должен содержать не менее 12 символов."
            }
            require(password.contentEquals(confirmation)) {
                "Пароли не совпадают."
            }
            check(!isConfigured()) {
                "Пароль владельца уже создан. Используй вход."
            }
            val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
            val hash = derive(password, salt)
            val saved = prefs.edit()
                .putString(SALT_KEY, Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString(HASH_KEY, Base64.encodeToString(hash, Base64.NO_WRAP))
                .commit()
            check(saved) { "Не удалось сохранить пароль на устройстве." }
            unlocked = true
        } finally {
            password.fill('\u0000')
            confirmation.fill('\u0000')
        }
    }

    @Synchronized
    fun matchesConfiguredPassword(password: CharArray): Boolean {
        try {
            if (!isConfigured() || password.isEmpty()) return false
            val salt = Base64.decode(prefs.getString(SALT_KEY, null), Base64.NO_WRAP)
            val expected = Base64.decode(prefs.getString(HASH_KEY, null), Base64.NO_WRAP)
            val actual = derive(password, salt)
            return MessageDigest.isEqual(expected, actual)
        } finally {
            password.fill('\\u0000')
        }
    }

    @Synchronized
    fun login(password: CharArray): Boolean {
        try {
            require(isConfigured()) { "Сначала создай пароль владельца." }
            require(password.size >= MIN_PASSWORD_LENGTH) { "Неверный пароль владельца." }
            val salt = Base64.decode(prefs.getString(SALT_KEY, null), Base64.NO_WRAP)
            val expected = Base64.decode(prefs.getString(HASH_KEY, null), Base64.NO_WRAP)
            val actual = derive(password, salt)
            if (!MessageDigest.isEqual(expected, actual)) {
                throw IllegalStateException("Неверный пароль владельца.")
            }
            unlocked = true
            return true
        } finally {
            password.fill('\u0000')
        }
    }

    fun clearSession() {
        unlocked = false
    }

    private fun derive(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, HASH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private companion object {
        const val PREFS = "nexor_local_owner_gate"
        const val SALT_KEY = "owner_password_salt_v1"
        const val HASH_KEY = "owner_password_hash_v1"
        const val MIN_PASSWORD_LENGTH = 12
        const val SALT_BYTES = 16
        const val PBKDF2_ITERATIONS = 210_000
        const val HASH_BITS = 256
    }
}
