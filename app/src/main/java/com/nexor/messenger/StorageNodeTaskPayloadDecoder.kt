package com.nexor.messenger

import java.util.Base64

/** Strict, allocation-bounded decoder for ciphertext blocks returned by the coordinator. */
internal object StorageNodeTaskPayloadDecoder {
    const val MAX_CHUNK_BYTES = 1024 * 1024
    private const val MAX_BASE64_CHARS = ((MAX_CHUNK_BYTES + 2) / 3) * 4
    private val CANONICAL_BASE64 = Regex("^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$")

    fun decodeChunk(value: String): ByteArray {
        require(value.isNotEmpty() && value.length <= MAX_BASE64_CHARS) {
            "Кодированный блок превышает допустимый размер."
        }
        require(CANONICAL_BASE64.matches(value)) { "Некорректный формат Base64 блока." }
        val decoded = Base64.getDecoder().decode(value)
        require(decoded.isNotEmpty() && decoded.size <= MAX_CHUNK_BYTES) {
            "Размер блока превышает допустимый предел."
        }
        require(Base64.getEncoder().encodeToString(decoded) == value) {
            "Блок имеет неканоническое представление Base64."
        }
        return decoded
    }
}
