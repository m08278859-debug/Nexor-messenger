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

/** Keeps the node API bearer token encrypted with a non-exportable Android Keystore key. */
internal class StorageNodeSecretStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "nexor_storage_node_secret.bin")

    @Synchronized
    fun getOrCreateToken(): String {
        if (file.exists()) {
            return try { decrypt(file.readBytes()) } catch (_: Exception) {
                file.delete()
                createToken()
            }
        }
        return createToken()
    }

    private fun createToken(): String {
        val bytes = ByteArray(32).also(SecureRandom()::nextBytes)
        val token = android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        bytes.fill(0)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        cipher.updateAAD(AAD)
        val packed = MAGIC + cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val temp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temp).use { it.write(packed); it.fd.sync() }
        check(temp.renameTo(file)) { "Не удалось сохранить секрет узла." }
        return token
    }

    private fun decrypt(packed: ByteArray): String {
        require(packed.size > MAGIC.size + IV_BYTES + TAG_BYTES)
        require(packed.copyOfRange(0, MAGIC.size).contentEquals(MAGIC))
        val iv = packed.copyOfRange(MAGIC.size, MAGIC.size + IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        return String(cipher.doFinal(packed.copyOfRange(MAGIC.size + IV_BYTES, packed.size)), Charsets.UTF_8)
            .also { require(it.length >= 40) }
    }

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
        const val KEY_ALIAS = "nexor_storage_node_aes_v1"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = 16
        val MAGIC = byteArrayOf(0x4e, 0x58, 0x53, 0x31)
        val AAD = "NEXOR_STORAGE_NODE_SECRET_V1".toByteArray(Charsets.UTF_8)
    }
}
