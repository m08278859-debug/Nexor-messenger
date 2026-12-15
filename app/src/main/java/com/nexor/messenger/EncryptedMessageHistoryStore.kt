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

/**
 * Per-device message history encrypted at rest with an AES-256-GCM key held by
 * Android Keystore. V2 records authenticate their storage filename as GCM AAD.
 * V1 records remain readable for an in-place, backward-compatible upgrade.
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
            .put("attemptCount", record.attemptCount)
            .put("nextAttemptAtEpochMillis", record.nextAttemptAtEpochMillis)
            .put("fallbackQueued", record.fallbackQueued)
            .put("encryptedFrameBase64", record.encryptedFrameBase64)
            .toString()
            .toByteArray(Charsets.UTF_8)
        require(payload.size <= MAX_PLAINTEXT_BYTES) { "Message history record is too large" }

        val target = recordFile(record.messageId)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        cipher.updateAAD(aadFor(target.name))
        val ciphertext = cipher.doFinal(payload)
        val packed = V2_MAGIC + cipher.iv + ciphertext
        val temp = File(directory, target.name + ".tmp")
        FileOutputStream(temp).use { it.write(packed); it.fd.sync() }
        if (!temp.renameTo(target)) {
            temp.delete()
            error("Could not commit encrypted message history")
        }
    }

    /**
     * Reads a conversation without hiding damaged records. Corrupt files are left untouched
     * so a later recovery/export path can inspect them; their hashed filenames are reported,
     * never their contents or cryptographic material.
     */
    @Synchronized
    fun readConversationWithIntegrity(conversationId: String): MessageHistoryReadResult {
        require(conversationId.isNotBlank())
        val records = mutableListOf<LocalMessageRecord>()
        val corruptRecordIds = mutableListOf<String>()
        directory.listFiles { file -> file.isFile && file.name.endsWith(".bin") }
            .orEmpty()
            .forEach { file ->
                try {
                    val record = decryptRecord(file)
                    if (record.conversationId == conversationId) records += record
                } catch (_: Exception) {
                    corruptRecordIds += file.nameWithoutExtension
                }
            }
        return MessageHistoryReadResult(
            records = records.sortedBy { it.createdAtEpochMillis },
            corruptRecordIds = corruptRecordIds
        )
    }

    /**
     * Compatibility API: fail closed if any history record cannot be authenticated or parsed.
     * Call readConversationWithIntegrity when the UI needs to display a recoverable warning.
     */
    @Synchronized
    fun readConversation(conversationId: String): List<LocalMessageRecord> =
        readConversationWithIntegrity(conversationId).requireClean().records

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
        require(file.length() in (MIN_PACKED_BYTES.toLong())..MAX_PACKED_BYTES.toLong()) {
            "Invalid message history record size"
        }
        val packed = file.readBytes()
        val isV2 = packed.size >= V2_MAGIC.size && packed.copyOfRange(0, V2_MAGIC.size).contentEquals(V2_MAGIC)
        val iv: ByteArray
        val ciphertext: ByteArray
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (isV2) {
            require(packed.size > V2_MAGIC.size + GCM_IV_BYTES + GCM_TAG_BYTES)
            iv = packed.copyOfRange(V2_MAGIC.size, V2_MAGIC.size + GCM_IV_BYTES)
            ciphertext = packed.copyOfRange(V2_MAGIC.size + GCM_IV_BYTES, packed.size)
            cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aadFor(file.name))
        } else {
            // Legacy V1 layout: [one-byte IV length][12-byte IV][ciphertext + GCM tag].
            val ivLength = packed[0].toInt() and 0xff
            require(ivLength == GCM_IV_BYTES && packed.size > 1 + ivLength + GCM_TAG_BYTES)
            iv = packed.copyOfRange(1, 1 + ivLength)
            ciphertext = packed.copyOfRange(1 + ivLength, packed.size)
            cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        val json = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
        val record = LocalMessageRecord(
            messageId = json.getString("messageId"),
            conversationId = json.getString("conversationId"),
            senderId = json.getString("senderId"),
            recipientId = json.getString("recipientId"),
            createdAtEpochMillis = json.getLong("createdAtEpochMillis"),
            plaintext = json.getString("plaintext"),
            direction = MessageDirection.valueOf(json.getString("direction")),
            deliveryState = MessageDeliveryState.valueOf(json.getString("deliveryState")),
            attemptCount = json.optInt("attemptCount", 0).coerceAtLeast(0),
            nextAttemptAtEpochMillis = json.optLong("nextAttemptAtEpochMillis", 0L).coerceAtLeast(0L),
            fallbackQueued = json.optBoolean("fallbackQueued", false),
            encryptedFrameBase64 = json.optString("encryptedFrameBase64").takeIf { it.isNotBlank() }
        )
        // Also protects legacy records against being copied under another record's filename.
        require(recordFile(record.messageId).name == file.name) { "Message history filename mismatch" }
        return record
    }

    private fun aadFor(fileName: String): ByteArray =
        "NEXOR_LOCAL_HISTORY_V2|$fileName".toByteArray(Charsets.UTF_8)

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
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val GCM_TAG_BYTES = 16
        const val MAX_PLAINTEXT_BYTES = 1024 * 1024
        const val MAX_PACKED_BYTES = MAX_PLAINTEXT_BYTES + 128
        const val MIN_PACKED_BYTES = 4 + GCM_IV_BYTES + GCM_TAG_BYTES + 1
        val V2_MAGIC = byteArrayOf(0x4e, 0x58, 0x48, 0x32) // "NXH2"
    }
}


/** Result of an authenticated history scan. Corrupt records are never silently deleted. */
data class MessageHistoryReadResult(
    val records: List<LocalMessageRecord>,
    val corruptRecordIds: List<String>
) {
    fun requireClean(): MessageHistoryReadResult {
        if (corruptRecordIds.isNotEmpty()) {
            throw MessageHistoryIntegrityException(corruptRecordIds.size)
        }
        return this
    }
}

class MessageHistoryIntegrityException(val corruptRecordCount: Int) :
    IllegalStateException(
        "Не удалось проверить целостность $corruptRecordCount записей истории. Исходные файлы сохранены."
    )

data class LocalMessageRecord(
    val messageId: String,
    val conversationId: String,
    val senderId: String,
    val recipientId: String,
    val createdAtEpochMillis: Long,
    val plaintext: String,
    val direction: MessageDirection,
    val deliveryState: MessageDeliveryState,
    val attemptCount: Int = 0,
    val nextAttemptAtEpochMillis: Long = 0L,
    val fallbackQueued: Boolean = false,
    val encryptedFrameBase64: String? = null
)
