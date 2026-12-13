package com.nexor.messenger

import android.util.Base64
import org.json.JSONObject

data class ChatAttachment(
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray
)

/**
 * Small attachment payload carried inside the normal signed, end-to-end encrypted message.
 * The size cap keeps the complete encrypted envelope below the WebRTC data-channel limit.
 * Large-file transfer/chunking is intentionally not claimed by this first implementation.
 */
object ChatAttachmentCodec {
    const val MAX_ATTACHMENT_BYTES = 96 * 1024
    private const val PREFIX = "NEXOR_ATTACHMENT_V1:"

    fun encode(fileName: String, mimeType: String, bytes: ByteArray): String {
        require(bytes.isNotEmpty()) { "Файл пустой." }
        require(bytes.size <= MAX_ATTACHMENT_BYTES) { "Файл больше 96 КБ. Пока доступны небольшие вложения." }
        val safeName = sanitizeFileName(fileName)
        val safeMime = mimeType.takeIf { MIME_PATTERN.matches(it) } ?: "application/octet-stream"
        return PREFIX + JSONObject()
            .put("version", 1)
            .put("name", safeName)
            .put("mime", safeMime)
            .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .toString()
    }

    fun decodeOrNull(value: String): ChatAttachment? {
        if (!value.startsWith(PREFIX)) return null
        val json = JSONObject(value.removePrefix(PREFIX))
        require(json.getInt("version") == 1) { "Неподдерживаемый формат вложения." }
        val name = sanitizeFileName(json.getString("name"))
        val mime = json.getString("mime").takeIf { MIME_PATTERN.matches(it) }
            ?: "application/octet-stream"
        val bytes = Base64.decode(json.getString("data"), Base64.NO_WRAP)
        require(bytes.isNotEmpty() && bytes.size <= MAX_ATTACHMENT_BYTES) { "Размер вложения недопустим." }
        return ChatAttachment(name, mime, bytes)
    }

    fun isAttachment(value: String): Boolean = value.startsWith(PREFIX)

    fun sanitizeFileName(value: String): String {
        val leaf = value.substringAfterLast('/').substringAfterLast('\\')
        val clean = leaf.filterNot { it.isISOControl() || it == ':' || it == '*' || it == '?' || it == '"' || it == '<' || it == '>' || it == '|' }
            .trim()
            .take(80)
        return clean.ifBlank { "attachment.bin" }
    }

    private val MIME_PATTERN = Regex("[A-Za-z0-9.+-]{1,80}/[A-Za-z0-9.+-]{1,80}")
}
