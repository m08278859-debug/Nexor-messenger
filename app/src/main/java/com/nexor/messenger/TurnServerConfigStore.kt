package com.nexor.messenger

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class TurnServerConfig(
    val url: String,
    val username: String,
    val credential: String
)

class TurnServerConfigStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "nexor_turn_config.bin")

    @Synchronized
    fun read(): TurnServerConfig? {
        if (!file.exists()) return null
        return try {
            val packed = file.readBytes()
            require(packed.size > MAGIC.size + IV_BYTES + TAG_BYTES)
            require(packed.copyOfRange(0, MAGIC.size).contentEquals(MAGIC))
            val iv = packed.copyOfRange(MAGIC.size, MAGIC.size + IV_BYTES)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(AAD)
            val json = JSONObject(String(cipher.doFinal(packed.copyOfRange(MAGIC.size + IV_BYTES, packed.size)), Charsets.UTF_8))
            TurnServerConfig(
                url = json.getString("url"),
                username = json.getString("username"),
                credential = json.getString("credential")
            ).also(::validate)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun save(config: TurnServerConfig) {
        validate(config)
        val plain = JSONObject()
            .put("url", config.url.trim())
            .put("username", config.username)
            .put("credential", config.credential)
            .toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        cipher.updateAAD(AAD)
        val packed = MAGIC + cipher.iv + cipher.doFinal(plain)
        val temp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temp).use { it.write(packed); it.fd.sync() }
        if (!temp.renameTo(file)) {
            temp.delete()
            error("Не удалось сохранить TURN-настройки.")
        }
    }

    @Synchronized
    fun clear() { file.delete() }

    private fun validate(config: TurnServerConfig) {
        val url = config.url.trim()
        require((url.startsWith("turn:", true) || url.startsWith("turns:", true)) && url.length <= 512) {
            "TURN URL должен начинаться с turn: или turns:."
        }
        require(config.username.isNotBlank() && config.username.length <= 256) {
            "Укажи отдельное имя пользователя TURN."
        }
        require(config.credential.isNotBlank() && config.credential.length <= 512) {
            "Укажи отдельный credential TURN."
        }
    }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "nexor_turn_config_aes_v1"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = 16
        val MAGIC = byteArrayOf(0x4e, 0x58, 0x54, 0x31)
        val AAD = "NEXOR_TURN_CONFIG_V1".toByteArray(Charsets.UTF_8)
    }
}
