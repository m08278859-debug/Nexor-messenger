package com.nexor.messenger

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Local prototype gate for the owner screen.
 * This is not server-side authorization and can be bypassed by a modified APK.
 * Never store or commit the owner's password.
 */
class AdminCredentialStore(context: Context) {
    private val prefs = context.getSharedPreferences("nexor_admin_gate", Context.MODE_PRIVATE)

    fun isConfigured(): Boolean = prefs.contains(SALT_KEY) && prefs.contains(HASH_KEY)

    fun setPassword(password: CharArray) {
        require(password.size >= 12) { "Use at least 12 characters" }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val verifier = derive(password, salt)
        check(prefs.edit()
            .putString(SALT_KEY, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(HASH_KEY, Base64.encodeToString(verifier, Base64.NO_WRAP))
            .commit())
        password.fill('\u0000')
    }

    fun verify(password: CharArray): Boolean {
        val saltText = prefs.getString(SALT_KEY, null) ?: return false
        val hashText = prefs.getString(HASH_KEY, null) ?: return false
        return try {
            val salt = Base64.decode(saltText, Base64.NO_WRAP)
            val expected = Base64.decode(hashText, Base64.NO_WRAP)
            val actual = derive(password, salt)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Exception) {
            false
        } finally {
            password.fill('\u0000')
        }
    }

    private fun derive(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private companion object {
        const val SALT_KEY = "admin_salt_v1"
        const val HASH_KEY = "admin_verifier_v1"
        const val SALT_BYTES = 16
        const val ITERATIONS = 310_000
        const val KEY_BITS = 256
    }
}
