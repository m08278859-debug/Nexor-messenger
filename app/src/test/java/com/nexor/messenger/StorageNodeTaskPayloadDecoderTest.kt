package com.nexor.messenger

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

class StorageNodeTaskPayloadDecoderTest {
    @Test
    fun decodesCanonicalCiphertextBlock() {
        val expected = ByteArray(4097) { (it % 251).toByte() }
        val encoded = Base64.getEncoder().encodeToString(expected)
        assertArrayEquals(expected, StorageNodeTaskPayloadDecoder.decodeChunk(encoded))
    }

    @Test
    fun rejectsEmptyWhitespaceAndMalformedBase64() {
        assertThrows(IllegalArgumentException::class.java) {
            StorageNodeTaskPayloadDecoder.decodeChunk("")
        }
        assertThrows(IllegalArgumentException::class.java) {
            StorageNodeTaskPayloadDecoder.decodeChunk("AAAA\n")
        }
        assertThrows(IllegalArgumentException::class.java) {
            StorageNodeTaskPayloadDecoder.decodeChunk("A===")
        }
    }

    @Test
    fun rejectsEncodedPayloadLargerThanOneMiBBeforeDecoding() {
        val oversized = "A".repeat(((StorageNodeTaskPayloadDecoder.MAX_CHUNK_BYTES + 2) / 3) * 4 + 4)
        assertThrows(IllegalArgumentException::class.java) {
            StorageNodeTaskPayloadDecoder.decodeChunk(oversized)
        }
    }
}
