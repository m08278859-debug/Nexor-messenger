package com.nexor.messenger

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NexorFileGuardTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun validPngCanBePreviewedButIsNotDeclaredVirusFree() {
        val root = temporaryFolder.newFolder("received_files")
        val file = File(root, "picture.png")
        file.writeBytes(byteArrayOf(
            0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a
        ))
        val result = NexorFileGuard.inspect(file, root)
        assertEquals(NexorFileGuard.Verdict.MEDIA_PREVIEW_ALLOWED, result.verdict)
        assertTrue(result.details.contains("НЕ антивирусная проверка"))
    }

    @Test
    fun executableAndArchiveFilesAreQuarantined() {
        val root = temporaryFolder.newFolder("received_files")
        val executable = File(root, "payload.apk")
        executable.writeBytes(byteArrayOf(0x50, 0x4b, 0x03, 0x04))
        val archive = File(root, "archive.zip")
        archive.writeBytes(byteArrayOf(0x50, 0x4b, 0x03, 0x04))

        assertEquals(
            NexorFileGuard.Verdict.QUARANTINED_FOR_REVIEW,
            NexorFileGuard.inspect(executable, root).verdict
        )
        assertEquals(
            NexorFileGuard.Verdict.QUARANTINED_FOR_REVIEW,
            NexorFileGuard.inspect(archive, root).verdict
        )
    }

    @Test
    fun unknownFileAndMismatchedExtensionAreNotPreviewed() {
        val root = temporaryFolder.newFolder("received_files")
        val unknown = File(root, "notes.bin")
        unknown.writeBytes("not a known media format".toByteArray())
        val disguised = File(root, "picture.jpg")
        disguised.writeBytes(byteArrayOf(0x4d, 0x5a, 0x00, 0x00))

        assertEquals(
            NexorFileGuard.Verdict.QUARANTINED_FOR_REVIEW,
            NexorFileGuard.inspect(unknown, root).verdict
        )
        assertEquals(
            NexorFileGuard.Verdict.QUARANTINED_FOR_REVIEW,
            NexorFileGuard.inspect(disguised, root).verdict
        )
    }

    @Test
    fun fileOutsidePrivateReceiveDirectoryIsRejected() {
        val root = temporaryFolder.newFolder("received_files")
        val outside = File(temporaryFolder.root, "outside.png")
        outside.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
        assertEquals(
            NexorFileGuard.Verdict.REJECTED,
            NexorFileGuard.inspect(outside, root).verdict
        )
    }
}
