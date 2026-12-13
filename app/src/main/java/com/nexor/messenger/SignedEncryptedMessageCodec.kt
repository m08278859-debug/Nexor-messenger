package com.nexor.messenger

import org.json.JSONObject

/** JSON wire representation for the signed ciphertext envelope; never serializes plaintext or private keys. */
object SignedEncryptedMessageCodec {
    fun encode(message: SignedEncryptedMessage): String = JSONObject()
        .put("version", message.version)
        .put("messageId", message.messageId)
        .put("senderId", message.senderId)
        .put("recipientId", message.recipientId)
        .put("conversationId", message.conversationId)
        .put("createdAtEpochMillis", message.createdAtEpochMillis)
        .put("ciphertextBase64", message.ciphertextBase64)
        .put("signatureBase64", message.signatureBase64)
        .toString()

    fun decode(json: String): SignedEncryptedMessage {
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_ENVELOPE_BYTES) { "Envelope is too large" }
        val value = JSONObject(json)
        val message = SignedEncryptedMessage(
            version = value.getInt("version"),
            messageId = value.getString("messageId"),
            senderId = value.getString("senderId"),
            recipientId = value.getString("recipientId"),
            conversationId = value.getString("conversationId"),
            createdAtEpochMillis = value.getLong("createdAtEpochMillis"),
            ciphertextBase64 = value.getString("ciphertextBase64"),
            signatureBase64 = value.getString("signatureBase64")
        )
        message.signedBytes()
        require(message.signatureBase64.isNotBlank()) { "Message signature is required" }
        return message
    }

    private const val MAX_ENVELOPE_BYTES = 256 * 1024
}
