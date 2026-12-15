package com.nexor.messenger

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Persists the coordinator-issued node token encrypted with Android Keystore. */
internal class StorageCoordinatorTokenStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "nexor_storage_coordinator_token.bin")

    @Synchronized
    fun save(token: String) {
        require(token.length in 32..512 && token.matches(Regex("[A-Za-z0-9._~-]+")))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        cipher.updateAAD(AAD)
        val packed = MAGIC + cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val temp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temp).use { it.write(packed); it.fd.sync() }
        check(temp.renameTo(file)) { "Не удалось безопасно сохранить токен координатора." }
    }

    @Synchronized
    fun read(): String? {
        if (!file.exists()) return null
        check(file.isFile && file.length() in MIN_PACKED_BYTES..MAX_PACKED_BYTES) {
            "Токен координатора повреждён или имеет неверный размер. Файл сохранён; требуется явное восстановление."
        }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw IllegalStateException("Ключ Android Keystore отсутствует. Токен сохранён без изменений; требуется повторная регистрация.")
        val packed = file.readBytes()
        require(packed.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            "Формат токена координатора повреждён."
        }
        val iv = packed.copyOfRange(MAGIC.size, MAGIC.size + IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        return String(
            cipher.doFinal(packed.copyOfRange(MAGIC.size + IV_BYTES, packed.size)),
            Charsets.UTF_8
        ).also {
            require(it.length in 32..512 && it.matches(Regex("[A-Za-z0-9._~-]+"))) {
                "Расшифрованный токен координатора имеет неверный формат."
            }
        }
    }

    @Synchronized
    fun clear() { file.delete() }

    private fun loadOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "nexor_storage_coordinator_token_v1"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = 16
        const val MIN_PACKED_BYTES = 4 + 12 + 32 + 16L
        const val MAX_PACKED_BYTES = 4 + 12 + 512 + 16L
        val MAGIC = byteArrayOf(0x4e, 0x58, 0x43, 0x31)
        val AAD = "NEXOR_STORAGE_COORDINATOR_TOKEN_V1".toByteArray(Charsets.UTF_8)
    }
}
