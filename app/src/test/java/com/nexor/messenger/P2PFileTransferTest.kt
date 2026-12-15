package com.nexor.messenger

import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class P2PFileTransferTest {
    @Test
    fun streamsChunksAndReassemblesExactFile() {
        val bytes = ByteArray(300_123) { (it % 239).toByte() }
        val frames = mutableListOf<String>()
        val sender = P2PFileTransferSender()
        sender.send(
            openInput = { ByteArrayInputStream(bytes) },
            fileName = "../sample.bin",
            mimeType = "application/octet-stream",
            fileSize = bytes.size.toLong(),
            sendFrame = { frames += it; true }
        )
        assertTrue(frames.size > 3)

        val directory = createTempDir(prefix = "nexor-file-transfer-test")
        try {
            val receiver = P2PFileTransferReceiver(directory)
            var completed: File? = null
            frames.forEach { frame -> receiver.accept(frame)?.let { completed = it } }
            assertNotNull(completed)
            assertEquals("sample.bin", completed!!.name)
            assertArrayEquals(bytes, completed!!.readBytes())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsOversizedChunkFramesBeforeJsonParsing() {
        try {
            P2PFileTransferProtocol.decodeChunk("x".repeat(96 * 1024 + 1))
            fail("Expected oversized frame rejection")
        } catch (_: IllegalArgumentException) {
            // Expected: size is checked before JSON parsing.
        }
    }

    @Test
    fun rejectsFilesLargerThan500MiB() {
        try {
            P2PFileTransferProtocol.manifest(
                "huge.bin", "application/octet-stream",
                P2PFileTransferProtocol.MAX_FILE_BYTES + 1,
                "0".repeat(64)
            )
            fail("Expected oversize rejection")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun receiverRejectsOutOfOrderChunks() {
        val bytes = ByteArray(100) { it.toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        val manifest = P2PFileTransferProtocol.manifest(
            "ordered.bin", "application/octet-stream", bytes.size.toLong(), sha
        )
        val directory = createTempDir(prefix = "nexor-file-transfer-order")
        try {
            val receiver = P2PFileTransferReceiver(directory)
            receiver.accept(P2PFileTransferProtocol.encodeManifest(manifest))
            try {
                receiver.accept(P2PFileTransferProtocol.encodeChunk(manifest.transferId, 1, bytes))
                fail("Expected out-of-order rejection")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
