package com.nexor.messenger

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Separate device-local moderator gate. It is intentionally independent from
 * AdminCredentialStore and does not grant administrator permissions.
 */
class ModeratorCredentialStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile private var unlocked = false

    fun isConfigured(): Boolean = prefs.contains(SALT_KEY) && prefs.contains(HASH_KEY)

    @Synchronized
    fun setup(password: CharArray, confirmation: CharArray) {
        try {
            require(password.size >= MIN_PASSWORD_LENGTH) {
                "Пароль модератора должен содержать не менее 12 символов."
            }
            require(password.contentEquals(confirmation)) { "Пароли модератора не совпадают." }
            check(!isConfigured()) { "Пароль модератора уже создан." }
            val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
            val hash = derive(password, salt)
            check(prefs.edit()
                .putString(SALT_KEY, Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString(HASH_KEY, Base64.encodeToString(hash, Base64.NO_WRAP))
                .commit()) { "Не удалось сохранить пароль модератора." }
            unlocked = true
        } finally {
            password.fill('\u0000')
            confirmation.fill('\u0000')
        }
    }


    /** Replaces the moderator password after the administrator has unlocked the owner panel. */
    @Synchronized
    fun replace(password: CharArray, confirmation: CharArray) {
        try {
            require(isConfigured()) { "Пароль модератора ещё не создан." }
            require(password.size >= MIN_PASSWORD_LENGTH) {
                "Пароль модератора должен содержать не менее 12 символов."
            }
            require(password.contentEquals(confirmation)) { "Пароли модератора не совпадают." }
            val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
            val hash = derive(password, salt)
            check(prefs.edit()
                .putString(SALT_KEY, Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString(HASH_KEY, Base64.encodeToString(hash, Base64.NO_WRAP))
                .commit()) { "Не удалось обновить пароль модератора." }
            unlocked = false
        } finally {
            password.fill('\\u0000')
            confirmation.fill('\\u0000')
        }
    }

    @Synchronized
    fun login(password: CharArray): Boolean {
        try {
            require(isConfigured()) { "Пароль модератора ещё не создан администратором." }
            require(password.size >= MIN_PASSWORD_LENGTH) { "Неверный пароль модератора." }
            val salt = Base64.decode(prefs.getString(SALT_KEY, null), Base64.NO_WRAP)
            val expected = Base64.decode(prefs.getString(HASH_KEY, null), Base64.NO_WRAP)
            val actual = derive(password, salt)
            if (!MessageDigest.isEqual(expected, actual)) {
                throw IllegalStateException("Неверный пароль модератора.")
            }
            unlocked = true
            return true
        } finally {
            password.fill('\u0000')
        }
    }

    fun clearSession() { unlocked = false }

    private fun derive(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, HASH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private companion object {
        const val PREFS = "nexor_local_moderator_gate"
        const val SALT_KEY = "moderator_password_salt_v1"
        const val HASH_KEY = "moderator_password_hash_v1"
        const val MIN_PASSWORD_LENGTH = 12
        const val SALT_BYTES = 16
        const val PBKDF2_ITERATIONS = 210_000
        const val HASH_BITS = 256
    }
}
