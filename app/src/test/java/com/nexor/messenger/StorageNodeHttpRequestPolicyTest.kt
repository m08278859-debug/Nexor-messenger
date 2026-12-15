package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StorageNodeHttpRequestPolicyTest {
    private val chunkPath = "/v1/chunks/" + "a".repeat(64)

    @Test
    fun acceptsOnlyKnownCanonicalRequestTargets() {
        assertEquals("GET", StorageNodeHttpRequestPolicy.parseRequestLine("GET /health HTTP/1.1")?.method)
        assertEquals(chunkPath, StorageNodeHttpRequestPolicy.parseRequestLine("PUT $chunkPath HTTP/1.1")?.path)
        assertNull(StorageNodeHttpRequestPolicy.parseRequestLine("GET /health?debug=1 HTTP/1.1"))
        assertNull(StorageNodeHttpRequestPolicy.parseRequestLine("GET /v1/../health HTTP/1.1"))
        assertNull(StorageNodeHttpRequestPolicy.parseRequestLine("POST /health HTTP/1.1"))
        assertNull(StorageNodeHttpRequestPolicy.parseRequestLine("GET  /health HTTP/1.1"))
        assertNull(StorageNodeHttpRequestPolicy.parseRequestLine("DELETE /v1/node HTTP/1.1"))
    }

    @Test
    fun rejectsDuplicateAndAmbiguousHeaders() {
        assertNull(StorageNodeHttpRequestPolicy.parseHeaders(listOf("Content-Length: 1", "content-length: 2")))
        assertNull(StorageNodeHttpRequestPolicy.parseHeaders(listOf("Transfer-Encoding: chunked")))
        assertNull(StorageNodeHttpRequestPolicy.parseHeaders(listOf("Content-Encoding: gzip")))
        assertNull(StorageNodeHttpRequestPolicy.parseHeaders(listOf(" folded: value")))
        assertNull(StorageNodeHttpRequestPolicy.parseHeaders(listOf("Bad Header: value")))
        assertNull(StorageNodeHttpRequestPolicy.parseHeaders(listOf("X-Test: safe\u0000unsafe")))
    }

    @Test
    fun enforcesSingleCanonicalBodyLength() {
        assertEquals(48L, StorageNodeHttpRequestPolicy.contentLength(
            "PUT", chunkPath, mapOf("content-length" to "48")
        ))
        assertNull(StorageNodeHttpRequestPolicy.contentLength(
            "PUT", chunkPath, mapOf("content-length" to "048")
        ))
        assertNull(StorageNodeHttpRequestPolicy.contentLength(
            "PUT", chunkPath, mapOf("content-length" to "1048577")
        ))
        assertNull(StorageNodeHttpRequestPolicy.contentLength(
            "PUT", chunkPath, mapOf("content-length" to "1", "transfer-encoding" to "chunked")
        ))
        assertNull(StorageNodeHttpRequestPolicy.contentLength(
            "GET", "/health", mapOf("content-length" to "1")
        ))
        assertEquals(0L, StorageNodeHttpRequestPolicy.contentLength("GET", "/health", emptyMap()))
    }
}
