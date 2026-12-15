package com.nexor.messenger

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/**
 * Streaming file-transfer protocol. Frames are intended to be passed through
 * P2PMessageSession's Olm encryption before they reach the WebRTC data channel.
 * No complete file is ever held in memory.
 */
object P2PFileTransferProtocol {
    const val MAX_FILE_BYTES = 500L * 1024L * 1024L
    const val CHUNK_BYTES = 48 * 1024
    private const val VERSION = 1

    data class Manifest(
        val transferId: String,
        val fileName: String,
        val mimeType: String,
        val fileSize: Long,
        val chunkCount: Int,
        val sha256: String
    )

    data class Progress(val transferredBytes: Long, val totalBytes: Long)

    fun manifest(
        fileName: String,
        mimeType: String,
        fileSize: Long,
        sha256: String,
        transferId: String = UUID.randomUUID().toString()
    ): Manifest {
        require(fileSize in 1..MAX_FILE_BYTES) { "Файл должен быть не больше 500 МБ." }
        require(transferId.matches(Regex("[a-f0-9-]{36}"))) { "Некорректный ID передачи." }
        require(sha256.matches(Regex("[a-f0-9]{64}"))) { "Некорректная SHA-256 сумма." }
        val safeName = ChatAttachmentCodec.sanitizeFileName(fileName)
        require(SecurityInputPolicy.isSafeFileName(safeName)) { "Некорректное имя файла." }
        val chunks = ((fileSize + CHUNK_BYTES - 1) / CHUNK_BYTES).toInt()
        return Manifest(
            transferId,
            safeName,
            mimeType.takeIf { MIME_PATTERN.matches(it) } ?: "application/octet-stream",
            fileSize,
            chunks,
            sha256
        )
    }

    fun encodeManifest(value: Manifest): String = JSONObject()
        .put("v", VERSION).put("kind", "file_manifest").put("id", value.transferId)
        .put("name", value.fileName).put("mime", value.mimeType).put("size", value.fileSize)
        .put("chunks", value.chunkCount).put("sha256", value.sha256).toString()

    fun encodeChunk(transferId: String, index: Int, bytes: ByteArray): String {
        require(transferId.isNotBlank() && index >= 0)
        require(bytes.isNotEmpty() && bytes.size <= CHUNK_BYTES)
        return JSONObject().put("v", VERSION).put("kind", "file_chunk").put("id", transferId)
            .put("index", index).put("data", Base64.getEncoder().encodeToString(bytes)).toString()
    }

    fun encodeComplete(transferId: String): String =
        JSONObject().put("v", VERSION).put("kind", "file_complete").put("id", transferId).toString()

    fun decodeManifest(frame: String): Manifest {
        require(SecurityInputPolicy.isBoundedUtf8(frame, MAX_MANIFEST_FRAME_BYTES)) {
            "Описание файла превышает допустимый размер."
        }
        val json = JSONObject(frame)
        require(json.getInt("v") == VERSION && json.getString("kind") == "file_manifest")
        return manifest(
            json.getString("name"), json.getString("mime"), json.getLong("size"),
            json.getString("sha256"), json.getString("id")
        ).also { require(it.chunkCount == json.getInt("chunks")) { "Неверное число частей файла." } }
    }

    fun decodeChunk(frame: String): Triple<String, Int, ByteArray> {
        require(SecurityInputPolicy.isBoundedUtf8(frame, MAX_CHUNK_FRAME_BYTES)) {
            "Кадр части файла превышает допустимый размер."
        }
        val json = JSONObject(frame)
        require(json.getInt("v") == VERSION && json.getString("kind") == "file_chunk")
        val bytes = Base64.getDecoder().decode(json.getString("data"))
        require(bytes.isNotEmpty() && bytes.size <= CHUNK_BYTES)
        return Triple(json.getString("id"), json.getInt("index"), bytes)
    }

    private const val MAX_MANIFEST_FRAME_BYTES = 8 * 1024
    private const val MAX_CHUNK_FRAME_BYTES = 96 * 1024
    private val MIME_PATTERN = Regex("[A-Za-z0-9.+-]{1,80}/[A-Za-z0-9.+-]{1,80}")
}

/**
 * Sender reads the source twice (hash pass, then transfer pass) and emits small
 * encrypted-ready frames. The caller must invoke this on an IO thread and apply
 * data-channel backpressure in sendFrame.
 */
class P2PFileTransferSender {
    fun send(
        openInput: () -> InputStream,
        fileName: String,
        mimeType: String,
        fileSize: Long,
        sendFrame: (String) -> Boolean,
        onProgress: (P2PFileTransferProtocol.Progress) -> Unit = { }
    ): String {
        require(fileSize in 1..P2PFileTransferProtocol.MAX_FILE_BYTES) {
            "Файл должен быть не больше 500 МБ."
        }
        val digest = MessageDigest.getInstance("SHA-256")
        openInput().use { input ->
            val buffer = ByteArray(P2PFileTransferProtocol.CHUNK_BYTES)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= fileSize) { "Файл изменился во время подготовки." }
                digest.update(buffer, 0, count)
            }
            require(total == fileSize) { "Размер файла изменился во время подготовки." }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val manifest = P2PFileTransferProtocol.manifest(fileName, mimeType, fileSize, sha)
        check(sendFrame(P2PFileTransferProtocol.encodeManifest(manifest))) {
            "Не удалось отправить описание файла."
        }

        openInput().use { input ->
            val buffer = ByteArray(P2PFileTransferProtocol.CHUNK_BYTES)
            var index = 0
            var sent = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(index < manifest.chunkCount) { "Файл изменился во время отправки." }
                val chunk = buffer.copyOf(count)
                check(sendFrame(P2PFileTransferProtocol.encodeChunk(manifest.transferId, index, chunk))) {
                    "Соединение прервано на части ${index + 1}."
                }
                sent += count
                index++
                onProgress(P2PFileTransferProtocol.Progress(sent, fileSize))
            }
            require(index == manifest.chunkCount && sent == fileSize) { "Файл изменился во время отправки." }
        }
        check(sendFrame(P2PFileTransferProtocol.encodeComplete(manifest.transferId))) {
            "Не удалось завершить передачу файла."
        }
        return manifest.transferId
    }
}

/**
 * Receiver writes to an app-private temporary file and publishes it only after
 * ordered chunks, exact size and SHA-256 all match the authenticated manifest.
 */
class P2PFileTransferReceiver(private val directory: File) {
    private data class Active(
        val manifest: P2PFileTransferProtocol.Manifest,
        val part: File,
        var nextIndex: Int = 0,
        var received: Long = 0L
    )

    private var active: Active? = null

    @Synchronized
    fun accept(frame: String): File? {
        require(SecurityInputPolicy.isBoundedUtf8(frame, 96 * 1024)) {
            "Кадр передачи файла превышает допустимый размер."
        }
        val json = JSONObject(frame)
        require(json.getInt("v") == 1)
        return when (json.getString("kind")) {
            "file_manifest" -> {
                require(active == null) { "Уже принимается другой файл." }
                val manifest = P2PFileTransferProtocol.decodeManifest(frame)
                directory.mkdirs()
                val part = File(directory, "${manifest.transferId}.part")
                if (part.exists()) part.delete()
                part.createNewFile()
                active = Active(manifest, part)
                null
            }
            "file_chunk" -> {
                val current = active ?: error("Сначала нужно получить описание файла.")
                val (id, index, bytes) = P2PFileTransferProtocol.decodeChunk(frame)
                require(id == current.manifest.transferId && index == current.nextIndex) {
                    "Части файла пришли не по порядку."
                }
                require(current.received + bytes.size <= current.manifest.fileSize) {
                    "Полученный файл превышает заявленный размер."
                }
                current.part.appendBytes(bytes)
                current.received += bytes.size
                current.nextIndex++
                null
            }
            "file_complete" -> {
                val current = active ?: error("Нет активной передачи файла.")
                require(json.getString("id") == current.manifest.transferId)
                require(current.nextIndex == current.manifest.chunkCount &&
                    current.received == current.manifest.fileSize) { "Файл получен не полностью." }
                val actual = current.part.inputStream().use { input ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                    digest.digest().joinToString("") { "%02x".format(it) }
                }
                require(actual == current.manifest.sha256) { "Файл не прошёл проверку SHA-256." }
                val completed = File(directory, current.manifest.fileName)
                require(!completed.exists()) { "Файл с таким именем уже существует." }
                check(current.part.renameTo(completed)) { "Не удалось сохранить полученный файл." }
                active = null
                completed
            }
            else -> throw IllegalArgumentException("Неизвестный кадр передачи файла.")
        }
    }

    @Synchronized
    fun cancel() {
        active?.part?.delete()
        active = null
    }

    private fun File.appendBytes(bytes: ByteArray) {
        java.io.RandomAccessFile(this, "rw").use { file ->
            file.seek(file.length())
            file.write(bytes)
        }
    }
}
