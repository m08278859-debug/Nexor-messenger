package com.nexor.messenger

/**
 * Validates an incoming wire envelope before exposing its plaintext to the chat layer.
 *
 * The caller must supply a signing public key that was verified for this contact
 * (for example by comparing the contact safety fingerprint out-of-band). Never use
 * a key supplied by the incoming envelope itself.
 *
 * Invoke from a background dispatcher. The returned plaintext is for the local chat
 * UI/history only; this class does not send it back to signaling or another peer.
 */
class MessageEnvelopeReceiver(
    private val replayGuard: MessageReplayGuard
) {
    @Synchronized
    fun receive(
        encodedEnvelope: String,
        recipientIdentity: MessageCryptoIdentity,
        trustedSenderSigningPublicKeyJson: String,
        expectedSenderId: String,
        expectedRecipientId: String,
        expectedConversationId: String,
        persistBeforeReplayCommit: (ReceivedMessage) -> Unit = {}
    ): ReceivedMessage {
        val envelope = SignedEncryptedMessageCodec.decode(encodedEnvelope)

        require(envelope.senderId == expectedSenderId) { "Unexpected sender" }
        require(envelope.recipientId == expectedRecipientId) { "Unexpected recipient" }
        require(envelope.conversationId == expectedConversationId) { "Unexpected conversation" }

        // Verify before decrypting or recording acceptance.
        envelope.verifySender(trustedSenderSigningPublicKeyJson)

        if (replayGuard.contains(envelope.conversationId, envelope.messageId)) {
            throw DuplicateMessageException()
        }

        val plaintext = recipientIdentity.decrypt(
            envelope.ciphertextBase64,
            envelope.conversationId
        )

        val received = ReceivedMessage(
            messageId = envelope.messageId,
            senderId = envelope.senderId,
            recipientId = envelope.recipientId,
            conversationId = envelope.conversationId,
            createdAtEpochMillis = envelope.createdAtEpochMillis,
            plaintext = plaintext
        )
        // Persist the recipient's local copy before committing replay state. If
        // storage fails, the sender receives no ACK and a later retry can be tried.
        persistBeforeReplayCommit(received)
        replayGuard.remember(envelope.conversationId, envelope.messageId)
        return received
    }
}

data class ReceivedMessage(
    val messageId: String,
    val senderId: String,
    val recipientId: String,
    val conversationId: String,
    val createdAtEpochMillis: Long,
    val plaintext: String
)

class DuplicateMessageException : IllegalArgumentException("Duplicate message rejected")
