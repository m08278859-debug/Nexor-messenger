package com.nexor.messenger

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HMAC request authentication; the shared secret is never sent over the local network. */
internal object StorageNodeRequestAuth {
    data class Headers(val timestamp: String, val nonce: String, val signature: String)

    fun create(secret: String, method: String, path: String, body: ByteArray = ByteArray(0)): Headers {
        val timestamp = System.currentTimeMillis().toString()
        val nonceBytes = ByteArray(24).also(SecureRandom()::nextBytes)
        val nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes)
        nonceBytes.fill(0)
        return Headers(timestamp, nonce, sign(secret, timestamp, nonce, method, path, body))
    }

    fun verify(
        secret: String,
        timestamp: String,
        nonce: String,
        method: String,
        path: String,
        body: ByteArray,
        suppliedSignature: String
    ): Boolean {
        if (!isTimestampWithinSkew(timestamp, System.currentTimeMillis())) return false
        if (!nonce.matches(NONCE_PATTERN) || !suppliedSignature.matches(SIGNATURE_PATTERN)) return false
        val expected = runCatching { sign(secret, timestamp, nonce, method, path, body) }.getOrNull() ?: return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.US_ASCII),
            suppliedSignature.toByteArray(Charsets.US_ASCII)
        )
    }

    internal fun isTimestampWithinSkew(timestamp: String, nowMillis: Long): Boolean {
        // Generated timestamps are 13-digit Unix epoch milliseconds. Avoid abs(now - value):
        // subtraction/abs can overflow for attacker-controlled Long.MIN_VALUE.
        if (!timestamp.matches(TIMESTAMP_PATTERN)) return false
        val value = timestamp.toLongOrNull() ?: return false
        return value >= nowMillis - MAX_CLOCK_SKEW_MS && value <= nowMillis + MAX_CLOCK_SKEW_MS
    }

    private fun sign(secret: String, timestamp: String, nonce: String, method: String, path: String, body: ByteArray): String {
        val key = Base64.getUrlDecoder().decode(secret)
        require(key.size >= MIN_KEY_BYTES)
        val canonical = timestamp + "\n" + nonce + "\n" + method.uppercase() + "\n" +
            path + "\n" + sha256(body)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val result = mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
        key.fill(0)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(result)
    }

    private const val MAX_CLOCK_SKEW_MS = 60_000L
    private const val MIN_KEY_BYTES = 32
    private val TIMESTAMP_PATTERN = Regex("[0-9]{13}")
    private val NONCE_PATTERN = Regex("[A-Za-z0-9_-]{32}")
    private val SIGNATURE_PATTERN = Regex("[A-Za-z0-9_-]{43}")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
