package com.nexor.messenger

import org.junit.Assert.*
import org.junit.Test

class ChatAttachmentCodecTest {
    @Test fun attachmentRoundTripsWithoutChangingBytes() {
        val bytes = ByteArray(4096) { (it % 251).toByte() }
        val encoded = ChatAttachmentCodec.encode("photo test.png", "image/png", bytes)
        val decoded = ChatAttachmentCodec.decodeOrNull(encoded)
        assertNotNull(decoded)
        assertEquals("photo test.png", decoded!!.fileName)
        assertEquals("image/png", decoded.mimeType)
        assertArrayEquals(bytes, decoded.bytes)
    }

    @Test fun ordinaryTextIsNotTreatedAsAttachment() {
        assertNull(ChatAttachmentCodec.decodeOrNull("hello Nexor"))
    }

    @Test fun fileNameCannotEscapeTargetDirectory() {
        val encoded = ChatAttachmentCodec.encode("../../secret.txt", "text/plain", byteArrayOf(1, 2, 3))
        assertEquals("secret.txt", ChatAttachmentCodec.decodeOrNull(encoded)!!.fileName)
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedAttachmentIsRejected() {
        ChatAttachmentCodec.encode("large.bin", "application/octet-stream", ByteArray(ChatAttachmentCodec.MAX_ATTACHMENT_BYTES + 1))
    }

    @Test(expected = Exception::class)
    fun malformedAttachmentIsRejected() {
        ChatAttachmentCodec.decodeOrNull("NEXOR_ATTACHMENT_V1:not-json")
    }
}
