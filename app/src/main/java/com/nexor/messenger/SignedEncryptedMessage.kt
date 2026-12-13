package com.nexor.messenger

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Signed ciphertext envelope. Signature covers every routing/identity field and the
 * ciphertext, so changing metadata or payload invalidates the sender signature.
 *
 * The sender public key is deliberately not embedded as trusted identity: callers must
 * obtain it from a verified contact record.
 */
data class SignedEncryptedMessage(
    val version: Int,
    val messageId: String,
    val senderId: String,
    val recipientId: String,
    val conversationId: String,
    val createdAtEpochMillis: Long,
    val ciphertextBase64: String,
    val signatureBase64: String
) {
    fun verifySender(senderSigningPublicKeyJson: String) {
        MessageSigningIdentity.verify(
            senderSigningPublicKeyJson,
            signedBytes(),
            signatureBase64
        )
    }

    fun verifyAndDecrypt(
        senderSigningPublicKeyJson: String,
        recipientIdentity: MessageCryptoIdentity,
        expectedSenderId: String,
        expectedRecipientId: String,
        expectedConversationId: String
    ): String {
        require(senderId == expectedSenderId) { "Unexpected sender identity" }
        require(recipientId == expectedRecipientId) { "Unexpected recipient identity" }
        require(conversationId == expectedConversationId) { "Unexpected conversation" }
        verifySender(senderSigningPublicKeyJson)
        return recipientIdentity.decrypt(ciphertextBase64, conversationId)
    }

    internal fun signedBytes(): ByteArray {
        require(version == CURRENT_VERSION) { "Unsupported message version" }
        require(messageId.isNotBlank() && senderId.isNotBlank()) { "Message identity is required" }
        require(recipientId.isNotBlank() && conversationId.isNotBlank()) {
            "Recipient and conversation are required"
        }
        require(createdAtEpochMillis > 0L) { "Message timestamp is invalid" }
        require(ciphertextBase64.isNotBlank()) { "Ciphertext is required" }

        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(version)
            writeField(data, messageId)
            writeField(data, senderId)
            writeField(data, recipientId)
            writeField(data, conversationId)
            data.writeLong(createdAtEpochMillis)
            writeField(data, ciphertextBase64)
        }
        return output.toByteArray()
    }

    companion object {
        const val CURRENT_VERSION = 1

        fun create(
            messageId: String,
            senderId: String,
            recipientId: String,
            conversationId: String,
            createdAtEpochMillis: Long,
            plaintext: String,
            recipientEncryptionPublicKeyJson: String,
            senderSigningIdentity: MessageSigningIdentity
        ): SignedEncryptedMessage {
            require(plaintext.isNotEmpty()) { "Message cannot be empty" }
            val ciphertext = MessageCryptoIdentity.encryptFor(
                recipientEncryptionPublicKeyJson,
                plaintext,
                conversationId
            )
            val unsigned = SignedEncryptedMessage(
                version = CURRENT_VERSION,
                messageId = messageId,
                senderId = senderId,
                recipientId = recipientId,
                conversationId = conversationId,
                createdAtEpochMillis = createdAtEpochMillis,
                ciphertextBase64 = ciphertext,
                signatureBase64 = ""
            )
            return unsigned.copy(signatureBase64 = senderSigningIdentity.sign(unsigned.signedBytes()))
        }

        private fun writeField(data: DataOutputStream, value: String) {
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            data.writeInt(bytes.size)
            data.write(bytes)
        }
    }
}
