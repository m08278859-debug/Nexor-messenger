package com.nexor.messenger

/** Fixed-format guard so a corrupted secret file is rejected before readBytes(). */
internal object StorageNodeSecretFormat {
    private const val MAGIC_BYTES = 4
    private const val IV_BYTES = 12
    private const val TOKEN_UTF8_BYTES = 43
    private const val GCM_TAG_BYTES = 16
    private const val PACKED_BYTES = MAGIC_BYTES + IV_BYTES + TOKEN_UTF8_BYTES + GCM_TAG_BYTES

    fun isValidPackedSize(size: Long): Boolean = size == PACKED_BYTES.toLong()
}
