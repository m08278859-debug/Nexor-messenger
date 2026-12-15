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
    private val replayGuard: MessageReplayGuard,
    private val freshnessPolicy: MessageEnvelopeFreshnessPolicy = MessageEnvelopeFreshnessPolicy()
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

        // Verify the signature before applying timestamp policy or decrypting.
        envelope.verifySender(trustedSenderSigningPublicKeyJson)
        require(freshnessPolicy.accepts(envelope.createdAtEpochMillis)) {
            "Message timestamp is invalid or implausibly far in the future"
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
        // Persist the local copy and commit replay protection as one serialized step.
        // Concurrent duplicate deliveries cannot both pass the acceptance check.
        val accepted = replayGuard.persistIfNew(
            envelope.conversationId,
            envelope.messageId
        ) {
            persistBeforeReplayCommit(received)
        }
        if (!accepted) throw DuplicateMessageException()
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
