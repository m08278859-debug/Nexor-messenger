package com.nexor.messenger

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.GeneralSecurityException

/**
 * Signed application-level delivery receipt. It confirms that the recipient app
 * accepted and stored a message; it does not prove that a human read it.
 */
data class DeliveryReceipt(
    val version: Int,
    val messageId: String,
    val conversationId: String,
    val senderId: String,
    val recipientId: String,
    val issuedAtEpochMillis: Long,
    val signatureBase64: String
) {
    internal fun signedBytes(): ByteArray {
        require(version == CURRENT_VERSION) { "Unsupported receipt version" }
        require(messageId.isNotBlank() && conversationId.isNotBlank())
        require(senderId.isNotBlank() && recipientId.isNotBlank())
        require(issuedAtEpochMillis > 0L)
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(version)
            writeField(data, messageId)
            writeField(data, conversationId)
            writeField(data, senderId)
            writeField(data, recipientId)
            data.writeLong(issuedAtEpochMillis)
        }
        return output.toByteArray()
    }

    fun verify(
        trustedSenderSigningPublicKeyJson: String,
        expectedSenderId: String,
        expectedRecipientId: String,
        expectedConversationId: String
    ) {
        require(senderId == expectedSenderId) { "Unexpected receipt sender" }
        require(recipientId == expectedRecipientId) { "Unexpected receipt recipient" }
        require(conversationId == expectedConversationId) { "Unexpected receipt conversation" }
        try {
            MessageSigningIdentity.verify(trustedSenderSigningPublicKeyJson, signedBytes(), signatureBase64)
        } catch (error: Exception) {
            throw GeneralSecurityException("Invalid delivery receipt signature", error)
        }
    }

    companion object {
        const val CURRENT_VERSION = 1

        fun create(
            messageId: String,
            conversationId: String,
            senderId: String,
            recipientId: String,
            signingIdentity: MessageSigningIdentity
        ): DeliveryReceipt {
            val unsigned = DeliveryReceipt(
                CURRENT_VERSION, messageId, conversationId, senderId, recipientId,
                System.currentTimeMillis(), ""
            )
            return unsigned.copy(signatureBase64 = signingIdentity.sign(unsigned.signedBytes()))
        }

        private fun writeField(data: DataOutputStream, value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            data.writeInt(bytes.size)
            data.write(bytes)
        }
    }
}

/** Small versioned wrapper keeps control receipts distinct from message envelopes. */
sealed class MessageWireFrame {
    data class Message(val encodedEnvelope: String) : MessageWireFrame()
    data class Receipt(val receipt: DeliveryReceipt) : MessageWireFrame()
    data class Olm(val message: org.json.JSONObject) : MessageWireFrame()
}

object MessageWireFrameCodec {
    fun encodeMessage(encodedEnvelope: String): String =
        org.json.JSONObject().put("wireVersion", 1).put("type", "message")
            .put("payload", encodedEnvelope).toString()

    fun encodeReceipt(receipt: DeliveryReceipt): String =
        org.json.JSONObject()
            .put("wireVersion", 1)
            .put("type", "receipt")
            .put("version", receipt.version)
            .put("messageId", receipt.messageId)
            .put("conversationId", receipt.conversationId)
            .put("senderId", receipt.senderId)
            .put("recipientId", receipt.recipientId)
            .put("issuedAtEpochMillis", receipt.issuedAtEpochMillis)
            .put("signatureBase64", receipt.signatureBase64)
            .toString()

    fun encodeOlm(message: org.json.JSONObject): String =
        org.json.JSONObject().put("wireVersion", 1).put("type", "olm")
            .put("message", message).toString()

    fun decode(encoded: String): MessageWireFrame {
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_FRAME_BYTES) { "Wire frame is too large" }
        val json = org.json.JSONObject(encoded)
        require(json.getInt("wireVersion") == 1) { "Unsupported wire frame version" }
        return when (json.getString("type")) {
            "message" -> MessageWireFrame.Message(json.getString("payload").also { require(it.isNotBlank()) })
            "receipt" -> MessageWireFrame.Receipt(
                DeliveryReceipt(
                    version = json.getInt("version"),
                    messageId = json.getString("messageId"),
                    conversationId = json.getString("conversationId"),
                    senderId = json.getString("senderId"),
                    recipientId = json.getString("recipientId"),
                    issuedAtEpochMillis = json.getLong("issuedAtEpochMillis"),
                    signatureBase64 = json.getString("signatureBase64")
                )
            )
            "olm" -> MessageWireFrame.Olm(json.getJSONObject("message"))
            else -> throw IllegalArgumentException("Unknown wire frame type")
        }
    }

    private const val MAX_FRAME_BYTES = 256 * 1024
}
