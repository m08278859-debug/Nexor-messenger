package com.nexor.messenger

import android.content.Context
import java.util.UUID

/**
 * Connects the P2P data channel to the existing signed-encrypted message pipeline.
 *
 * The caller must load keysets and invoke this class off the UI thread, supply public
 * keys verified against the contact safety fingerprint, and own the UI/local history.
 * No plaintext is passed to the signaling service.
 */
class P2PMessageSession(
    context: Context,
    signalingUrl: String,
    roomToken: String,
    localPeerId: String,
    initiator: Boolean,
    private val localUserId: String,
    private val remoteUserId: String,
    private val conversationId: String,
    private val localEncryptionIdentity: MessageCryptoIdentity,
    private val localSigningIdentity: MessageSigningIdentity,
    private val remoteEncryptionPublicKeyJson: String,
    private val trustedRemoteSigningPublicKeyJson: String,
    replayGuard: MessageReplayGuard,
    private val historyStore: EncryptedMessageHistoryStore,
    private val listener: Listener
) {
    interface Listener {
        fun onConnectionState(state: String)
        fun onMessageReceived(message: ReceivedMessage)
        fun onMessageRejected(reason: String)
    }

    private val receiver = MessageEnvelopeReceiver(replayGuard)
    private val transport = WebRtcP2PTransport(
        context = context,
        signalingUrl = signalingUrl,
        roomToken = roomToken,
        localPeerId = localPeerId,
        initiator = initiator,
        listener = object : WebRtcP2PTransport.Listener {
            override fun onStateChanged(state: String) = listener.onConnectionState(state)

            override fun onEncryptedPayload(payload: String) {
                try {
                    val received = receiver.receive(
                        encodedEnvelope = payload,
                        recipientIdentity = localEncryptionIdentity,
                        trustedSenderSigningPublicKeyJson = trustedRemoteSigningPublicKeyJson,
                        expectedSenderId = remoteUserId,
                        expectedRecipientId = localUserId,
                        expectedConversationId = conversationId
                    )
                    historyStore.save(LocalMessageRecord(\n                        messageId = received.messageId,\n                        conversationId = received.conversationId,\n                        senderId = received.senderId,\n                        recipientId = received.recipientId,\n                        createdAtEpochMillis = received.createdAtEpochMillis,\n                        plaintext = received.plaintext,\n                        direction = MessageDirection.INCOMING,\n                        deliveryState = MessageDeliveryState.RECEIVED\n                    ))\n                    listener.onMessageReceived(received)
                } catch (error: Exception) {
                    // Never expose malformed, unauthenticated or undecryptable content.
                    listener.onMessageRejected(error.message ?: "MESSAGE_REJECTED")
                }
            }
        }
    )

    /**
     * Encrypts and signs locally, then sends only the encoded ciphertext envelope.
     * A true result means accepted by the local WebRTC data channel, not confirmed
     * delivered or stored by the remote app.
     */
    fun send(plaintext: String): Boolean {
        require(plaintext.isNotBlank()) { "Message cannot be empty" }
        val envelope = SignedEncryptedMessage.create(
            messageId = UUID.randomUUID().toString(),
            senderId = localUserId,
            recipientId = remoteUserId,
            conversationId = conversationId,
            createdAtEpochMillis = System.currentTimeMillis(),
            plaintext = plaintext,
            recipientEncryptionPublicKeyJson = remoteEncryptionPublicKeyJson,
            senderSigningIdentity = localSigningIdentity
        )
        historyStore.save(LocalMessageRecord(\n            messageId = envelope.messageId,\n            conversationId = conversationId,\n            senderId = localUserId,\n            recipientId = remoteUserId,\n            createdAtEpochMillis = envelope.createdAtEpochMillis,\n            plaintext = plaintext,\n            direction = MessageDirection.OUTGOING,\n            deliveryState = MessageDeliveryState.PENDING\n        ))\n        val accepted = transport.sendEnvelope(envelope)\n        if (accepted) historyStore.save(LocalMessageRecord(\n            messageId = envelope.messageId,\n            conversationId = conversationId,\n            senderId = localUserId,\n            recipientId = remoteUserId,\n            createdAtEpochMillis = envelope.createdAtEpochMillis,\n            plaintext = plaintext,\n            direction = MessageDirection.OUTGOING,\n            deliveryState = MessageDeliveryState.SENT_TO_TRANSPORT\n        ))\n        return accepted
    }

    fun close() = transport.close()
}
