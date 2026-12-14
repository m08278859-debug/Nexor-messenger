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
        val time = timestamp.toLongOrNull() ?: return false
        if (kotlin.math.abs(System.currentTimeMillis() - time) > 60_000L) return false
        if (!nonce.matches(Regex("[A-Za-z0-9_-]{20,64}"))) return false
        val expected = runCatching { sign(secret, timestamp, nonce, method, path, body) }.getOrNull() ?: return false
        return runCatching {
            MessageDigest.isEqual(
                Base64.getUrlDecoder().decode(expected),
                Base64.getUrlDecoder().decode(suppliedSignature)
            )
        }.getOrDefault(false)
    }

    private fun sign(secret: String, timestamp: String, nonce: String, method: String, path: String, body: ByteArray): String {
        val key = Base64.getUrlDecoder().decode(secret)
        val canonical = timestamp + "\n" + nonce + "\n" + method.uppercase() + "\n" +
            path + "\n" + sha256(body)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val result = mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
        key.fill(0)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(result)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
