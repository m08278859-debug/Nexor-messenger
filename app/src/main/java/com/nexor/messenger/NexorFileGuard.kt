package com.nexor.messenger

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Local intake guard for received files.
 *
 * This is NOT an antivirus engine and never claims a file is malware-free.
 * It only validates basic structure, prevents unsafe previews, and keeps
 * unrecognized/active-content files inside the app-private quarantine.
 */
object NexorFileGuard {
    enum class Verdict {
        MEDIA_PREVIEW_ALLOWED,
        QUARANTINED_FOR_REVIEW,
        REJECTED
    }

    data class Report(
        val verdict: Verdict,
        val title: String,
        val details: String,
        val detectedType: String
    )

    private val activeExtensions = setOf(
        "apk", "aab", "dex", "jar", "exe", "dll", "so", "elf", "msi",
        "bat", "cmd", "com", "scr", "ps1", "sh", "js", "vbs", "hta"
    )
    private val archiveExtensions = setOf("zip", "7z", "rar", "tar", "gz", "bz2", "xz", "apk", "aab", "jar")

    fun inspect(file: File, quarantineDirectory: File): Report {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            return Report(Verdict.REJECTED, "Файл отклонён", "Файл отсутствует или пуст.", "unknown")
        }
        if (file.length() > P2PFileTransferProtocol.MAX_FILE_BYTES) {
            return Report(Verdict.REJECTED, "Файл отклонён", "Размер превышает лимит Nexor.", "oversized")
        }
        val root = runCatching { quarantineDirectory.canonicalFile }.getOrNull()
            ?: return Report(Verdict.REJECTED, "Файл отклонён", "Не удалось проверить хранилище.", "unknown")
        val actual = runCatching { file.canonicalFile }.getOrNull()
            ?: return Report(Verdict.REJECTED, "Файл отклонён", "Не удалось проверить путь файла.", "unknown")
        if (actual.parentFile != root) {
            return Report(Verdict.REJECTED, "Файл отклонён", "Файл находится вне закрытой папки приёма.", "path")
        }

        val extension = file.extension.lowercase(Locale.ROOT)
        val header = ByteArray(16)
        val count = runCatching {
            RandomAccessFile(file, "r").use { input -> input.read(header) }
        }.getOrDefault(-1)
        if (count <= 0) {
            return Report(Verdict.REJECTED, "Файл отклонён", "Не удалось прочитать содержимое.", "unknown")
        }
        val bytes = header.copyOf(count)
        val detected = detectType(bytes)
        if (detected == "malformed") {
            return Report(Verdict.REJECTED, "Файл отклонён", "Формат файла повреждён или не распознан.", detected)
        }

        if (extension in activeExtensions || detected in setOf("apk-or-zip", "dex", "elf", "pe", "script")) {
            return Report(
                Verdict.QUARANTINED_FOR_REVIEW,
                "Подозрительный тип файла",
                "Файл может содержать исполняемый код. Nexor не будет его запускать или открывать автоматически.",
                detected
            )
        }
        if (extension in archiveExtensions || detected == "archive") {
            return Report(
                Verdict.QUARANTINED_FOR_REVIEW,
                "Архив помещён в карантин",
                "Архив не распаковывается автоматически. Антивирусная проверка содержимого ещё не выполнена.",
                detected
            )
        }

        val mediaType = when {
            detected == "jpeg" && extension in setOf("jpg", "jpeg") -> "image/jpeg"
            detected == "png" && extension == "png" -> "image/png"
            detected == "gif" && extension == "gif" -> "image/gif"
            detected == "mp4" && extension in setOf("mp4", "m4a") -> "video/mp4"
            detected == "webm" && extension == "webm" -> "video/webm"
            detected == "mp3" && extension == "mp3" -> "audio/mpeg"
            detected == "ogg" && extension in setOf("ogg", "opus") -> "audio/ogg"
            detected == "wav" && extension == "wav" -> "audio/wav"
            else -> null
        }
        if (mediaType != null) {
            return Report(
                Verdict.MEDIA_PREVIEW_ALLOWED,
                "Формат медиа проверен",
                "Проверена только структура и соответствие расширения. Это НЕ антивирусная проверка и не гарантия отсутствия вредоносного содержимого.",
                mediaType
            )
        }
        return Report(
            Verdict.QUARANTINED_FOR_REVIEW,
            "Файл помещён в карантин",
            "Тип файла неизвестен или расширение не совпадает с содержимым. Автоматический просмотр отключён.",
            detected
        )
    }

    private fun detectType(bytes: ByteArray): String {
        fun starts(vararg values: Int): Boolean =
            bytes.size >= values.size && values.indices.all { (bytes[it].toInt() and 0xff) == values[it] }
        if (starts(0x7f, 0x45, 0x4c, 0x46)) return "elf"
        if (starts(0x4d, 0x5a)) return "pe"
        if (starts(0x64, 0x65, 0x78, 0x0a, 0x30, 0x33, 0x35, 0x00)) return "dex"
        if (starts(0x23, 0x21)) return "script"
        if (starts(0xff, 0xd8, 0xff)) return "jpeg"
        if (starts(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) return "png"
        if (starts(0x47, 0x49, 0x46, 0x38)) return "gif"
        if (starts(0x49, 0x44, 0x33) || (bytes.size >= 2 && (bytes[0].toInt() and 0xff) == 0xff && (bytes[1].toInt() and 0xe0) == 0xe0)) return "mp3"
        if (starts(0x4f, 0x67, 0x67, 0x53)) return "ogg"
        if (starts(0x52, 0x49, 0x46, 0x46) && bytes.size >= 12) {
            val kind = String(bytes, 8, 4, Charsets.US_ASCII)
            if (kind == "WAVE") return "wav"
            if (kind == "WEBP") return "webp"
        }
        if (bytes.size >= 8 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp") return "mp4"
        if (starts(0x50, 0x4b, 0x03, 0x04) || starts(0x50, 0x4b, 0x05, 0x06) || starts(0x50, 0x4b, 0x07, 0x08)) {
            return "archive"
        }
        if (starts(0x37, 0x7a, 0xbc, 0xaf, 0x27, 0x1c) ||
            starts(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07)) return "archive"
        return "unknown"
    }
}
