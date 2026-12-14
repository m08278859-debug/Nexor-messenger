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

data class FallbackRelayConfig(val baseUrl: String, val bearerToken: String)

class FallbackRelayConfigStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, "nexor_fallback_relay_config.bin")

    @Synchronized
    fun read(): FallbackRelayConfig? {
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
            val config = FallbackRelayConfig(json.getString("baseUrl"), json.getString("bearerToken"))
            validate(config)
            config
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun save(config: FallbackRelayConfig) {
        validate(config)
        val plain = JSONObject()
            .put("baseUrl", config.baseUrl.trimEnd('/'))
            .put("bearerToken", config.bearerToken)
            .toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        cipher.updateAAD(AAD)
        val packed = MAGIC + cipher.iv + cipher.doFinal(plain)
        val temp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temp).use { it.write(packed); it.fd.sync() }
        if (!temp.renameTo(file)) {
            temp.delete()
            error("Не удалось сохранить настройки резервной доставки.")
        }
    }

    @Synchronized
    fun clear() { file.delete() }

    private fun validate(config: FallbackRelayConfig) {
        val url = config.baseUrl.trim()
        require(url.startsWith("https://", ignoreCase = true) && url.length <= 512) {
            "Адрес резервного сервиса должен начинаться с https://"
        }
        require(config.bearerToken.length in 32..512 && config.bearerToken.matches(Regex("[A-Za-z0-9._~-]+"))) {
            "Токен должен содержать от 32 до 512 символов URL-safe формата."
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
        const val KEY_ALIAS = "nexor_fallback_config_aes_v1"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = 16
        val MAGIC = byteArrayOf(0x4e, 0x58, 0x52, 0x31)
        val AAD = "NEXOR_FALLBACK_CONFIG_V1".toByteArray(Charsets.UTF_8)
    }
}
