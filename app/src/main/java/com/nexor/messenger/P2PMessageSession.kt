package com.nexor.messenger

import android.content.Context
import java.util.UUID

/**
 * Connects WebRTC to signed/encrypted messages and per-device encrypted history.
 * Load keysets and create this session off the UI thread. Supplied public keys must
 * already have been verified against the contact safety fingerprint.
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
                    historyStore.save(
                        LocalMessageRecord(
                            messageId = received.messageId,
                            conversationId = received.conversationId,
                            senderId = received.senderId,
                            recipientId = received.recipientId,
                            createdAtEpochMillis = received.createdAtEpochMillis,
                            plaintext = received.plaintext,
                            direction = MessageDirection.INCOMING,
                            deliveryState = MessageDeliveryState.RECEIVED
                        )
                    )
                    listener.onMessageReceived(received)
                } catch (error: Exception) {
                    // Never expose malformed, unauthenticated or undecryptable content.
                    listener.onMessageRejected(error.message ?: "MESSAGE_REJECTED")
                }
            }
        }
    )

    /**
     * Encrypts/signs before transport and saves a local copy. true means accepted
     * by the local WebRTC data channel, not confirmed delivered to the remote app.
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
        historyStore.save(
            LocalMessageRecord(
                messageId = envelope.messageId,
                conversationId = conversationId,
                senderId = localUserId,
                recipientId = remoteUserId,
                createdAtEpochMillis = envelope.createdAtEpochMillis,
                plaintext = plaintext,
                direction = MessageDirection.OUTGOING,
                deliveryState = MessageDeliveryState.PENDING
            )
        )
        val accepted = transport.sendEnvelope(envelope)
        if (accepted) {
            historyStore.save(
                LocalMessageRecord(
                    messageId = envelope.messageId,
                    conversationId = conversationId,
                    senderId = localUserId,
                    recipientId = remoteUserId,
                    createdAtEpochMillis = envelope.createdAtEpochMillis,
                    plaintext = plaintext,
                    direction = MessageDirection.OUTGOING,
                    deliveryState = MessageDeliveryState.SENT_TO_TRANSPORT
                )
            )
        }
        return accepted
    }

    fun close() = transport.close()
}
