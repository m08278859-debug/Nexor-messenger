package com.nexor.messenger

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class MessageDirection { OUTGOING, INCOMING }
enum class MessageDeliveryState { PENDING, SENT_TO_TRANSPORT, DELIVERED, RECEIVED }

data class LocalMessageRecord(
    val messageId: String,
    val conversationId: String,
    val senderId: String,
    val recipientId: String,
    val createdAtEpochMillis: Long,
    val plaintext: String,
    val direction: MessageDirection,
    val deliveryState: MessageDeliveryState
)

/**
 * Per-device message history encrypted at rest with an AES-256-GCM key held by
 * Android Keystore. Each record is stored in the app-private files directory.
 * This is a local copy only; it is not synchronized or backed up to a server.
 */
class EncryptedMessageHistoryStore(context: Context) {
    private val directory = File(context.applicationContext.filesDir, "nexor_history_v1").apply {
        if (!exists() && !mkdirs()) error("Cannot create local history directory")
    }

    @Synchronized
    fun save(record: LocalMessageRecord) {
        require(record.messageId.isNotBlank() && record.conversationId.isNotBlank())
        val payload = JSONObject()
            .put("messageId", record.messageId)
            .put("conversationId", record.conversationId)
            .put("senderId", record.senderId)
            .put("recipientId", record.recipientId)
            .put("createdAtEpochMillis", record.createdAtEpochMillis)
            .put("plaintext", record.plaintext)
            .put("direction", record.direction.name)
            .put("deliveryState", record.deliveryState.name)
            .toString()
            .toByteArray(Charsets.UTF_8)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        val ciphertext = cipher.doFinal(payload)
        val iv = cipher.iv
        val packed = byteArrayOf(iv.size.toByte()) + iv + ciphertext
        val target = recordFile(record.messageId)
        val temp = File(directory, target.name + ".tmp")
        FileOutputStream(temp).use { it.write(packed); it.fd.sync() }
        if (!temp.renameTo(target)) {
            temp.delete()
            error("Could not commit encrypted message history")
        }
    }

    @Synchronized
    fun readConversation(conversationId: String): List<LocalMessageRecord> {
        require(conversationId.isNotBlank())
        return directory.listFiles { file -> file.isFile && file.name.endsWith(".bin") }
            .orEmpty()
            .mapNotNull { file ->
                try { decryptRecord(file) } catch (_: Exception) { null }
            }
            .filter { it.conversationId == conversationId }
            .sortedBy { it.createdAtEpochMillis }
    }

    /** Outgoing messages remain retryable until a verified app-level receipt arrives. */
    @Synchronized
    fun pendingOutgoing(conversationId: String): List<LocalMessageRecord> =
        readConversation(conversationId).filter {
            it.direction == MessageDirection.OUTGOING &&
                (it.deliveryState == MessageDeliveryState.PENDING ||
                 it.deliveryState == MessageDeliveryState.SENT_TO_TRANSPORT)
        }

    /** Marks a record delivered only when its immutable routing identity matches the receipt. */
    @Synchronized
    fun markDelivered(
        messageId: String,
        expectedConversationId: String,
        expectedSenderId: String,
        expectedRecipientId: String
    ): Boolean {
        val existing = readConversation(expectedConversationId).firstOrNull { it.messageId == messageId }
            ?: return false
        if (existing.direction != MessageDirection.OUTGOING ||
            existing.senderId != expectedSenderId ||
            existing.recipientId != expectedRecipientId) return false
        if (existing.deliveryState == MessageDeliveryState.DELIVERED) return true
        save(existing.copy(deliveryState = MessageDeliveryState.DELIVERED))
        return true
    }

    @Synchronized
    fun deleteMessage(messageId: String): Boolean = recordFile(messageId).delete()

    @Synchronized
    fun deleteConversation(conversationId: String) {
        readConversation(conversationId).forEach { recordFile(it.messageId).delete() }
    }

    private fun decryptRecord(file: File): LocalMessageRecord {
        val packed = file.readBytes()
        require(packed.size > 13)
        val ivLength = packed[0].toInt() and 0xff
        require(ivLength == 12 && packed.size > 1 + ivLength + 16)
        val iv = packed.copyOfRange(1, 1 + ivLength)
        val ciphertext = packed.copyOfRange(1 + ivLength, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(128, iv))
        val json = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
        return LocalMessageRecord(
            messageId = json.getString("messageId"),
            conversationId = json.getString("conversationId"),
            senderId = json.getString("senderId"),
            recipientId = json.getString("recipientId"),
            createdAtEpochMillis = json.getLong("createdAtEpochMillis"),
            plaintext = json.getString("plaintext"),
            direction = MessageDirection.valueOf(json.getString("direction")),
            deliveryState = MessageDeliveryState.valueOf(json.getString("deliveryState"))
        )
    }

    private fun recordFile(messageId: String): File {
        require(messageId.isNotBlank())
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(messageId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory, "$digest.bin")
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
        const val KEY_ALIAS = "nexor_local_history_aes_v1"
    }
}
