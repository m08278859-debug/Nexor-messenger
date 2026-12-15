package com.nexor.messenger

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageNodeRequestAuthTest {
    private val secret = "a".repeat(43) // URL-safe base64 token shape; decoded length is checked by the signer.

    @Test
    fun acceptsValidRequestSignature() {
        val body = "encrypted-block".toByteArray()
        val headers = StorageNodeRequestAuth.create(secret, "PUT", "/v1/chunks/test", body)
        assertTrue(
            StorageNodeRequestAuth.verify(
                secret, headers.timestamp, headers.nonce, "PUT", "/v1/chunks/test", body, headers.signature
            )
        )
    }

    @Test
    fun rejectsChangedBody() {
        val headers = StorageNodeRequestAuth.create(secret, "PUT", "/v1/chunks/test", "original".toByteArray())
        assertFalse(
            StorageNodeRequestAuth.verify(
                secret, headers.timestamp, headers.nonce, "PUT", "/v1/chunks/test", "changed".toByteArray(), headers.signature
            )
        )
    }

    @Test
    fun rejectsStaleTimestamp() {
        val headers = StorageNodeRequestAuth.create(secret, "GET", "/v1/node")
        assertFalse(
            StorageNodeRequestAuth.verify(
                secret, "1", headers.nonce, "GET", "/v1/node", ByteArray(0), headers.signature
            )
        )
    }

    @Test
    fun rejectsChangedMethodAndPath() {
        val headers = StorageNodeRequestAuth.create(secret, "PUT", "/v1/chunks/test", "body".toByteArray())
        assertFalse(
            StorageNodeRequestAuth.verify(
                secret, headers.timestamp, headers.nonce, "DELETE", "/v1/chunks/test", "body".toByteArray(), headers.signature
            )
        )
        assertFalse(
            StorageNodeRequestAuth.verify(
                secret, headers.timestamp, headers.nonce, "PUT", "/v1/chunks/other", "body".toByteArray(), headers.signature
            )
        )
    }

    @Test
    fun rejectsExtremeAndMalformedTimestampsWithoutOverflow() {
        assertFalse(StorageNodeRequestAuth.isTimestampWithinSkew(Long.MIN_VALUE.toString(), System.currentTimeMillis()))
        assertFalse(StorageNodeRequestAuth.isTimestampWithinSkew(Long.MAX_VALUE.toString(), System.currentTimeMillis()))
        assertFalse(StorageNodeRequestAuth.isTimestampWithinSkew("-123456789012", System.currentTimeMillis()))
        assertFalse(StorageNodeRequestAuth.isTimestampWithinSkew("not-a-time", System.currentTimeMillis()))
        assertTrue(StorageNodeRequestAuth.isTimestampWithinSkew(System.currentTimeMillis().toString(), System.currentTimeMillis()))
    }

    @Test
    fun rejectsMalformedSignatureAndNonCanonicalNonce() {
        val headers = StorageNodeRequestAuth.create(secret, "GET", "/v1/node")
        assertFalse(
            StorageNodeRequestAuth.verify(
                secret, headers.timestamp, headers.nonce, "GET", "/v1/node", ByteArray(0), "!"
            )
        )
        assertFalse(
            StorageNodeRequestAuth.verify(
                secret, headers.timestamp, headers.nonce + "=", "GET", "/v1/node", ByteArray(0), headers.signature
            )
        )
    }

    @Test
    fun rejectsMalformedNonce() {
        val headers = StorageNodeRequestAuth.create(secret, "GET", "/v1/node")
        assertFalse(
            StorageNodeRequestAuth.verify(
                secret, headers.timestamp, "bad nonce", "GET", "/v1/node", ByteArray(0), headers.signature
            )
        )
    }
}