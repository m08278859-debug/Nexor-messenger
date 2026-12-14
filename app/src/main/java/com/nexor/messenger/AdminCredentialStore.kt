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

    init {
        // Shared bootstrap credential for the first release. The plaintext password is
        // intentionally not stored here; only a PBKDF2 hash and per-build salt are shipped.
        // Users should replace this shared password after first login.
        if (!isConfigured()) {
            val initialized = prefs.edit()
                .putString(SALT_KEY, "1ZVgyYBSUFAl94p+sWTDpA==")
                .putString(HASH_KEY, "SBfj4Y87Ez2Aan8yVy2p8gYRGNeGXXjktuJT7A9fGX0=")
                .commit()
            check(initialized) { "Не удалось включить пароль владельца по умолчанию." }
        } else if (prefs.getString(HASH_KEY, null) == PREVIOUS_BOOTSTRAP_HASH) {
            // Migrate only the previous app-shipped bootstrap verifier.
            // A password chosen by the owner is never overwritten.
            val migrated = prefs.edit()
                .putString(SALT_KEY, "1ZVgyYBSUFAl94p+sWTDpA==")
                .putString(HASH_KEY, "SBfj4Y87Ez2Aan8yVy2p8gYRGNeGXXjktuJT7A9fGX0=")
                .commit()
            check(migrated) { "Не удалось обновить пароль владельца по умолчанию." }
        }
    }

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
            password.fill('\u0000')
        }
    }

    @Synchronized
    fun login(password: CharArray): Boolean {
        try {
            require(isConfigured()) { "Пароль владельца ещё не настроен." }
            val now = System.currentTimeMillis()
            val blockedUntil = prefs.getLong(LOCKED_UNTIL_KEY, 0L)
            if (now < blockedUntil) {
                val seconds = ((blockedUntil - now + 999L) / 1000L).coerceAtLeast(1L)
                throw IllegalStateException("Слишком много попыток. Повтори вход через $seconds сек.")
            }
            if (password.size < MIN_PASSWORD_LENGTH) {
                recordFailedAttempt(now)
                throw IllegalStateException("Неверный пароль владельца.")
            }
            val salt = Base64.decode(prefs.getString(SALT_KEY, null), Base64.NO_WRAP)
            val expected = Base64.decode(prefs.getString(HASH_KEY, null), Base64.NO_WRAP)
            val actual = derive(password, salt)
            if (!MessageDigest.isEqual(expected, actual)) {
                recordFailedAttempt(now)
                throw IllegalStateException("Неверный пароль владельца.")
            }
            prefs.edit()
                .remove(FAILED_ATTEMPTS_KEY)
                .remove(LOCKED_UNTIL_KEY)
                .commit()
            unlocked = true
            return true
        } finally {
            password.fill('\u0000')
        }
    }

    private fun recordFailedAttempt(now: Long) {
        val attempts = (prefs.getInt(FAILED_ATTEMPTS_KEY, 0) + 1).coerceAtMost(MAX_FAILED_ATTEMPTS)
        val editor = prefs.edit().putInt(FAILED_ATTEMPTS_KEY, attempts)
        if (attempts >= MAX_FAILED_ATTEMPTS) {
            val previousLockouts = prefs.getInt(LOCKOUT_COUNT_KEY, 0)
            val durationSeconds = (BASE_LOCKOUT_SECONDS * (1L shl previousLockouts.coerceIn(0, 4)))
                .coerceAtMost(MAX_LOCKOUT_SECONDS)
            editor.putLong(LOCKED_UNTIL_KEY, now + durationSeconds * 1000L)
                .putInt(LOCKOUT_COUNT_KEY, (previousLockouts + 1).coerceAtMost(5))
                .putInt(FAILED_ATTEMPTS_KEY, 0)
        }
        check(editor.commit()) { "Не удалось сохранить защиту от подбора пароля." }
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
        const val PREVIOUS_BOOTSTRAP_HASH = "EIqkJDS5MJh3f5khVwzQaTCSMYqka/wicMcRVCykiXo="
        const val FAILED_ATTEMPTS_KEY = "owner_failed_attempts_v1"
        const val LOCKED_UNTIL_KEY = "owner_locked_until_v1"
        const val LOCKOUT_COUNT_KEY = "owner_lockout_count_v1"
        const val MAX_FAILED_ATTEMPTS = 5
        const val BASE_LOCKOUT_SECONDS = 30L
        const val MAX_LOCKOUT_SECONDS = 15 * 60L
        const val MIN_PASSWORD_LENGTH = 12
        const val SALT_BYTES = 16
        const val PBKDF2_ITERATIONS = 210_000
        const val HASH_BITS = 256
    }
}
