package com.nexor.messenger

import android.content.Context
import java.util.UUID

/**
 * Connects WebRTC to signed/encrypted messages, authenticated delivery receipts,
 * retryable outgoing records and per-device encrypted history.
 *
 * Create/load this session off the UI thread. Supplied public keys must already
 * have been verified against the contact safety fingerprint.
 */
class P2PMessageSession(
    context: Context,
    signalingUrl: String?,
    roomToken: String?,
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
        fun onLocalDescription(descriptionJson: String) {}
        fun onMessageReceived(message: ReceivedMessage)
        fun onMessageRejected(reason: String)
        fun onDeliveryConfirmed(messageId: String) {}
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

            override fun onLocalDescription(descriptionJson: String) = listener.onLocalDescription(descriptionJson)

            override fun onEncryptedPayload(payload: String) {
                try {
                    when (val frame = MessageWireFrameCodec.decode(payload)) {
                        is MessageWireFrame.Message -> handleIncomingMessage(frame.encodedEnvelope)
                        is MessageWireFrame.Receipt -> handleDeliveryReceipt(frame.receipt)
                    }
                } catch (error: Exception) {
                    listener.onMessageRejected(error.message ?: "MESSAGE_REJECTED")
                }
            }
        }
    )

    fun applyRemoteDescription(descriptionJson: String): Boolean = transport.applyRemoteDescription(descriptionJson)

    /**
     * Saves locally before attempting transport. true means the local WebRTC
     * data channel accepted the frame, not that the remote app confirmed receipt.
     */
    @Synchronized
    fun send(plaintext: String): Boolean {
        require(plaintext.isNotBlank()) { "Message cannot be empty" }
        val record = LocalMessageRecord(
            messageId = UUID.randomUUID().toString(),
            conversationId = conversationId,
            senderId = localUserId,
            recipientId = remoteUserId,
            createdAtEpochMillis = System.currentTimeMillis(),
            plaintext = plaintext,
            direction = MessageDirection.OUTGOING,
            deliveryState = MessageDeliveryState.PENDING
        )
        historyStore.save(record)
        return transmit(record)
    }

    /**
     * Retries all locally saved outgoing messages that have not received a
     * verified receipt. Call when the data channel becomes OPEN/reconnects.
     * Duplicate retries are safe: the recipient deduplicates and re-acknowledges.
     */
    @Synchronized
    fun retryPending(): Int {
        var accepted = 0
        historyStore.pendingOutgoing(conversationId).forEach { record ->
            if (transmit(record)) accepted++
        }
        return accepted
    }

    @Synchronized
    private fun transmit(record: LocalMessageRecord): Boolean {
        val envelope = SignedEncryptedMessage.create(
            messageId = record.messageId,
            senderId = localUserId,
            recipientId = remoteUserId,
            conversationId = conversationId,
            createdAtEpochMillis = record.createdAtEpochMillis,
            plaintext = record.plaintext,
            recipientEncryptionPublicKeyJson = remoteEncryptionPublicKeyJson,
            senderSigningIdentity = localSigningIdentity
        )
        val frame = MessageWireFrameCodec.encodeMessage(SignedEncryptedMessageCodec.encode(envelope))
        val accepted = transport.sendText(frame)
        if (accepted) {
            historyStore.save(record.copy(deliveryState = MessageDeliveryState.SENT_TO_TRANSPORT))
        }
        return accepted
    }

    private fun handleIncomingMessage(encodedEnvelope: String) {
        val envelope = SignedEncryptedMessageCodec.decode(encodedEnvelope)
        val received = try {
            receiver.receive(
                encodedEnvelope = encodedEnvelope,
                recipientIdentity = localEncryptionIdentity,
                trustedSenderSigningPublicKeyJson = trustedRemoteSigningPublicKeyJson,
                expectedSenderId = remoteUserId,
                expectedRecipientId = localUserId,
                expectedConversationId = conversationId,
                persistBeforeReplayCommit = { accepted ->
                    historyStore.save(
                        LocalMessageRecord(
                            messageId = accepted.messageId,
                            conversationId = accepted.conversationId,
                            senderId = accepted.senderId,
                            recipientId = accepted.recipientId,
                            createdAtEpochMillis = accepted.createdAtEpochMillis,
                            plaintext = accepted.plaintext,
                            direction = MessageDirection.INCOMING,
                            deliveryState = MessageDeliveryState.RECEIVED
                        )
                    )
                }
            )
        } catch (_: DuplicateMessageException) {
            // The first receipt may have been lost. The receiver already verified
            // the signature and routing identity before duplicate detection.
            sendReceipt(envelope.messageId)
            return
        }

        // A receipt means the recipient has durably saved its encrypted local copy.
        sendReceipt(received.messageId)
        listener.onMessageReceived(received)
    }

    private fun sendReceipt(messageId: String) {
        val receipt = DeliveryReceipt.create(
            messageId = messageId,
            conversationId = conversationId,
            senderId = localUserId,
            recipientId = remoteUserId,
            signingIdentity = localSigningIdentity
        )
        transport.sendText(MessageWireFrameCodec.encodeReceipt(receipt))
    }

    private fun handleDeliveryReceipt(receipt: DeliveryReceipt) {
        receipt.verify(
            trustedSenderSigningPublicKeyJson = trustedRemoteSigningPublicKeyJson,
            expectedSenderId = remoteUserId,
            expectedRecipientId = localUserId,
            expectedConversationId = conversationId
        )
        if (historyStore.markDelivered(
                messageId = receipt.messageId,
                expectedConversationId = conversationId,
                expectedSenderId = localUserId,
                expectedRecipientId = remoteUserId
            )) {
            listener.onDeliveryConfirmed(receipt.messageId)
        }
    }

    fun close() = transport.close()
}
