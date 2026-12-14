package com.nexor.messenger

import android.content.Context
import org.webrtc.SurfaceViewRenderer
import org.json.JSONObject
import java.util.UUID
import java.security.MessageDigest
import android.util.Base64

/**
 * WebRTC transport backed by the vodozemac Olm ratchet.
 * The contact bundle must have been fingerprint-verified before constructing this session.
 */
class P2PMessageSession(
    context: Context,
    initiator: Boolean,
    private val localUserId: String,
    private val remoteUserId: String,
    private val conversationId: String,
    private val localSigningIdentity: MessageSigningIdentity,
    remoteOlmPublicBundleJson: String,
    private val trustedRemoteSigningPublicKeyJson: String,
    private val replayGuard: MessageReplayGuard,
    private val historyStore: EncryptedMessageHistoryStore,
    private val listener: Listener,
    fallbackRelayClient: FallbackRelayClient? = null,
    turnServerConfig: TurnServerConfig? = null,
    private val strictServerless: Boolean = false
) {
    interface Listener {
        fun onConnectionState(state: String)
        fun onLocalDescription(descriptionJson: String) {}
        fun onMessageReceived(message: ReceivedMessage)
        fun onMessageRejected(reason: String)
        fun onDeliveryConfirmed(messageId: String) {}
        fun onFileTransferPayload(frame: String) {}
        fun onAudioCallEnded() {}
    }

    private val activeFallbackRelayClient = if (strictServerless) null else fallbackRelayClient
    private val activeTurnServerConfig = if (strictServerless) null else turnServerConfig
    private val olm = VodozemacCryptoCore(context)
    private val sessionStore = VodozemacSessionStore(context)
    private val remoteOlmBundle = JSONObject(remoteOlmPublicBundleJson)
    private val remoteCurve25519IdentityKey =
        remoteOlmBundle.getString("curve25519_identity_key")
    private val restoredHandshake = sessionStore.loadPendingHandshake(conversationId)
    @Volatile private var olmSessionId: String? =
        restoredHandshake?.sessionId ?: sessionStore.loadConversationSession(conversationId)
    @Volatile private var pendingFirstFrame: String? = restoredHandshake?.frame
    private var pendingFileTransferPlainFrame: String? = null
    private var pendingFileTransferEncryptedFrame: String? = null
    private val transport = WebRtcP2PTransport(
        context = context,
        initiator = initiator,
        turnServer = activeTurnServerConfig,
        serverlessOnly = strictServerless,
        listener = object : WebRtcP2PTransport.Listener {
            override fun onStateChanged(state: String) {
                listener.onConnectionState(state)
                if (state == "DATA_CHANNEL_OPEN") {
                    if (initiator && olmSessionId == null) startOutboundOlmHandshake()
                    else {
                        flushPendingFirstFrame()
                        retryPending()
                    }
                }
            }

            override fun onLocalDescription(descriptionJson: String) =
                listener.onLocalDescription(descriptionJson)

            override fun onEncryptedPayload(payload: String) {
                try {
                    when (val frame = MessageWireFrameCodec.decode(payload)) {
                        is MessageWireFrame.Olm -> handleOlmMessage(frame.message)
                        is MessageWireFrame.Receipt -> handleDeliveryReceipt(frame.receipt)
                        is MessageWireFrame.Message -> throw IllegalArgumentException(
                            "Legacy HPKE frame rejected: update the contact and establish an Olm session."
                        )
                    }
                } catch (error: Exception) {
                    listener.onMessageRejected(error.message ?: "OLM_MESSAGE_REJECTED")
                }
            }
        }
    )

    fun applyRemoteDescription(descriptionJson: String): Boolean =
        transport.applyRemoteDescription(descriptionJson)

    fun prepareAudioCall(): Boolean = transport.prepareAudioCall()

    fun startAudioCall(): Boolean = transport.startAudioCall()

    fun prepareVideoCall(): Boolean = transport.prepareVideoCall()

    fun startVideoCall(): Boolean = transport.startVideoCall()

    fun setCameraEnabled(enabled: Boolean) = transport.setCameraEnabled(enabled)

    fun switchCamera(): Boolean = transport.switchCamera()

    fun stopVideoCall() = transport.stopVideoCall()

    fun createVideoRenderer(context: Context, local: Boolean): SurfaceViewRenderer =
        transport.createVideoRenderer(context, local)

    fun endAudioCall(): Boolean {
        transport.endAudioCall()
        val sessionId = olmSessionId ?: return false
        val payload = JSONObject()
            .put("kind", "call_control")
            .put("control", "hangup")
            .put("senderId", localUserId)
            .put("recipientId", remoteUserId)
            .put("conversationId", conversationId)
            .toString()
        return try {
            transport.sendText(MessageWireFrameCodec.encodeOlm(olm.encryptMessage(sessionId, payload)))
        } catch (_: Exception) {
            false
        }
    }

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

    @Synchronized
    fun sendFileTransferFrame(frame: String): Boolean {
        require(frame.isNotBlank()) { "Пустой кадр передачи файла." }
        val sessionId = olmSessionId ?: return false
        if (pendingFileTransferPlainFrame != frame) {
            if (pendingFileTransferPlainFrame != null) return false
            val payload = JSONObject().put("kind", "file_transfer").put("frame", frame).toString()
            val encrypted = olm.encryptMessage(sessionId, payload)
            pendingFileTransferPlainFrame = frame
            pendingFileTransferEncryptedFrame = MessageWireFrameCodec.encodeOlm(encrypted)
        }
        val accepted = transport.sendText(pendingFileTransferEncryptedFrame ?: return false)
        if (accepted) {
            pendingFileTransferPlainFrame = null
            pendingFileTransferEncryptedFrame = null
        }
        return accepted
    }

    @Synchronized
    fun retryPending(): Int {
        if (olmSessionId == null) return 0
        var accepted = 0
        historyStore.pendingOutgoing(conversationId)
            .filter { it.nextAttemptAtEpochMillis <= System.currentTimeMillis() }
            .forEach { record ->
                if (transmit(record)) accepted++
            }
        return accepted
    }

    @Synchronized
    private fun startOutboundOlmHandshake() {
        if (olmSessionId != null || pendingFirstFrame != null) {
            flushPendingFirstFrame()
            return
        }
        val started = olm.startOutboundSession(
            remoteOlmBundle,
            JSONObject()
                .put("kind", "session_init")
                .put("senderId", localUserId)
                .put("recipientId", remoteUserId)
                .put("conversationId", conversationId)
                .put("createdAt", System.currentTimeMillis())
                .toString()
        )
        val sessionId = started.getString("session_id")
        val firstFrame = MessageWireFrameCodec.encodeOlm(started.getJSONObject("first_message"))
        sessionStore.savePendingHandshake(conversationId, sessionId, firstFrame)
        olmSessionId = sessionId
        pendingFirstFrame = firstFrame
        flushPendingFirstFrame()
    }

    @Synchronized
    private fun flushPendingFirstFrame() {
        val frame = pendingFirstFrame ?: return
        if (transport.sendText(frame)) {
            pendingFirstFrame = null
            sessionStore.clearPendingHandshake(conversationId)
        }
    }

    @Synchronized
    private fun transmit(record: LocalMessageRecord): Boolean {
        val sessionId = olmSessionId ?: return false
        val payload = JSONObject()
            .put("kind", "chat")
            .put("messageId", record.messageId)
            .put("senderId", localUserId)
            .put("recipientId", remoteUserId)
            .put("conversationId", conversationId)
            .put("createdAt", record.createdAtEpochMillis)
            .put("plaintext", record.plaintext)
            .toString()
        // Encrypt once and persist the exact Olm frame before any network send.
        // Re-encrypting on every retry advances the ratchet and can strand the
        // receiver behind skipped message keys while the sender is offline.
        val encodedFrame = record.encryptedFrameBase64 ?: run {
            val encrypted = olm.encryptMessage(sessionId, payload)
            MessageWireFrameCodec.encodeOlm(encrypted)
        }
        val prepared = if (record.encryptedFrameBase64 == null) {
            record.copy(encryptedFrameBase64 = encodedFrame)
        } else record
        if (prepared !== record) historyStore.save(prepared)

        // WebRTC send() only means the local data channel accepted the bytes.
        // It is not a recipient delivery acknowledgement. Keep the encrypted
        // outbox record pending and retry the same authenticated frame.
        val acceptedByP2P = transport.sendText(encodedFrame)
        val shouldUseFallback = !acceptedByP2P || (record.attemptCount >= FALLBACK_AFTER_ATTEMPTS && !record.fallbackQueued)
        val queued = if (shouldUseFallback) {
            try {
                activeFallbackRelayClient?.enqueue(record.messageId, remoteUserId, encodedFrame) == true
            } catch (error: Exception) {
                listener.onMessageRejected("Резервная доставка пока недоступна: " + (error.message ?: "ошибка сети"))
                false
            }
        } else false

        val now = System.currentTimeMillis()
        val attempt = prepared.attemptCount + 1
        historyStore.save(
            prepared.copy(
                deliveryState = if (acceptedByP2P || queued) MessageDeliveryState.SENT_TO_TRANSPORT else MessageDeliveryState.PENDING,
                attemptCount = attempt,
                nextAttemptAtEpochMillis = now + P2PRetryPolicy.delayMillis(attempt),
                fallbackQueued = record.fallbackQueued || queued
            )
        )
        return acceptedByP2P || queued
    }

    /**
     * Fetches temporary ciphertext while this chat is active. The relay copy is
     * acknowledged only after Olm decryption, local persistence, and replay-guard
     * registration have completed successfully.
     */
    @Synchronized
    fun pollFallbackMailbox(): Int {
        val relay = activeFallbackRelayClient ?: return 0
        var processed = 0
        relay.fetchMailbox().forEach { envelope ->
            try {
                val frameBytes = Base64.decode(envelope.ciphertextBase64, Base64.DEFAULT)
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest(frameBytes)
                    .joinToString("") { "%02x".format(it) }
                require(digest == envelope.sha256) { "Резервное сообщение не прошло проверку целостности." }
                val encoded = String(frameBytes, Charsets.UTF_8)
                val processedKind = when (val frame = MessageWireFrameCodec.decode(encoded)) {
                    is MessageWireFrame.Olm -> handleOlmMessage(frame.message)
                    else -> throw IllegalArgumentException("В резервной очереди найден неподдерживаемый тип кадра.")
                }
                when {
                    processedKind.startsWith("chat:") -> {
                        val messageId = processedKind.removePrefix("chat:")
                        require(envelope.id == messageId && replayGuard.contains(conversationId, messageId)) {
                            "Полученное сообщение не совпадает с ID резервной записи."
                        }
                    }
                    processedKind.startsWith("receipt:") -> {
                        require(envelope.id.startsWith("receipt_")) {
                            "ID резервной квитанции имеет неверный формат."
                        }
                    }
                    else -> throw IllegalArgumentException("Резервная очередь содержит неподдерживаемый тип сообщения.")
                }
                require(relay.acknowledgePersisted(envelope)) { "Сервер не подтвердил удаление резервной копии." }
                processed++
            } catch (error: Exception) {
                listener.onMessageRejected("Резервная доставка: " + (error.message ?: "ошибка обработки"))
            }
        }
        return processed
    }

    @Synchronized
    private fun handleOlmMessage(message: JSONObject): String {
        val sessionId = olmSessionId
        val plaintext = if (sessionId == null) {
            require(message.optInt("message_type", -1) == 0) {
                "First Olm frame must be a pre-key message."
            }
            val accepted = olm.acceptFirstMessage(remoteCurve25519IdentityKey, message)
            val newSessionId = accepted.getString("session_id")
            sessionStore.bindConversationSession(conversationId, newSessionId)
            sessionStore.clearPendingHandshake(conversationId)
            olmSessionId = newSessionId
            accepted.getString("plaintext_utf8")
        } else {
            require(message.optInt("message_type", -1) == 1) {
                "Unexpected second Olm pre-key message."
            }
            olm.decryptMessage(sessionId, message)
        }
        return handleOlmPayload(plaintext)
    }

    @Synchronized
    private fun handleOlmPayload(encoded: String): String {
        val payload = JSONObject(encoded)
        return when (payload.getString("kind")) {
            "session_init" -> {
                require(payload.getString("senderId") == remoteUserId)
                require(payload.getString("recipientId") == localUserId)
                require(payload.getString("conversationId") == conversationId)
                retryPending()
                "session_init"
            }
            "chat" -> {
                val messageId = payload.getString("messageId")
                val senderId = payload.getString("senderId")
                val recipientId = payload.getString("recipientId")
                val incomingConversation = payload.getString("conversationId")
                val createdAt = payload.getLong("createdAt")
                val body = payload.getString("plaintext")
                require(senderId == remoteUserId && recipientId == localUserId)
                require(incomingConversation == conversationId)
                require(messageId.isNotBlank() && createdAt > 0L && body.isNotBlank())
                if (replayGuard.contains(conversationId, messageId)) {
                    sendReceipt(messageId)
                    return "chat:$messageId"
                }
                val received = ReceivedMessage(
                    messageId = messageId,
                    senderId = senderId,
                    recipientId = recipientId,
                    conversationId = incomingConversation,
                    createdAtEpochMillis = createdAt,
                    plaintext = body
                )
                historyStore.save(
                    LocalMessageRecord(
                        messageId = messageId,
                        conversationId = conversationId,
                        senderId = senderId,
                        recipientId = recipientId,
                        createdAtEpochMillis = createdAt,
                        plaintext = body,
                        direction = MessageDirection.INCOMING,
                        deliveryState = MessageDeliveryState.RECEIVED
                    )
                )
                replayGuard.remember(conversationId, messageId)
                sendReceipt(messageId)
                listener.onMessageReceived(received)
                "chat:$messageId"
            }
            "file_transfer" -> {
                val frame = payload.getString("frame")
                require(frame.isNotBlank() && frame.length <= 160 * 1024)
                listener.onFileTransferPayload(frame)
                "file_transfer"
            }
            "call_control" -> {
                require(payload.getString("senderId") == remoteUserId)
                require(payload.getString("recipientId") == localUserId)
                require(payload.getString("conversationId") == conversationId)
                require(payload.getString("control") == "hangup")
                transport.endAudioCall()
                listener.onAudioCallEnded()
                "call_control"
            }
            "receipt" -> {
                val receipt = DeliveryReceipt(
                    version = payload.getInt("version"),
                    messageId = payload.getString("messageId"),
                    conversationId = payload.getString("conversationId"),
                    senderId = payload.getString("senderId"),
                    recipientId = payload.getString("recipientId"),
                    issuedAtEpochMillis = payload.getLong("issuedAtEpochMillis"),
                    signatureBase64 = payload.getString("signatureBase64")
                )
                require(handleDeliveryReceipt(receipt)) { "Квитанция не относится к сохранённому исходящему сообщению." }
                "receipt:${receipt.messageId}"
            }
            else -> throw IllegalArgumentException("Unknown Olm payload kind")
        }
    }

    @Synchronized
    private fun sendReceipt(messageId: String) {
        val sessionId = olmSessionId ?: return
        val receipt = DeliveryReceipt.create(
            messageId = messageId,
            conversationId = conversationId,
            senderId = localUserId,
            recipientId = remoteUserId,
            signingIdentity = localSigningIdentity
        )
        val payload = JSONObject()
            .put("kind", "receipt")
            .put("version", receipt.version)
            .put("messageId", receipt.messageId)
            .put("conversationId", receipt.conversationId)
            .put("senderId", receipt.senderId)
            .put("recipientId", receipt.recipientId)
            .put("issuedAtEpochMillis", receipt.issuedAtEpochMillis)
            .put("signatureBase64", receipt.signatureBase64)
            .toString()
        val encrypted = olm.encryptMessage(sessionId, payload)
        val frame = MessageWireFrameCodec.encodeOlm(encrypted)
        if (!transport.sendText(frame)) {
            try {
                // Receipts use a distinct relay envelope ID: the message ID already
                // identifies the original sender's queued chat envelope.
                activeFallbackRelayClient?.enqueue("receipt_${UUID.randomUUID()}", remoteUserId, frame)
            } catch (error: Exception) {
                listener.onMessageRejected("Не удалось отправить квитанцию доставки: " + (error.message ?: "ошибка сети"))
            }
        }
    }

    private fun handleDeliveryReceipt(receipt: DeliveryReceipt): Boolean {
        receipt.verify(
            trustedSenderSigningPublicKeyJson = trustedRemoteSigningPublicKeyJson,
            expectedSenderId = remoteUserId,
            expectedRecipientId = localUserId,
            expectedConversationId = conversationId
        )
        val marked = historyStore.markDelivered(
            messageId = receipt.messageId,
            expectedConversationId = conversationId,
            expectedSenderId = localUserId,
            expectedRecipientId = remoteUserId
        )
        if (marked) listener.onDeliveryConfirmed(receipt.messageId)
        return marked
    }

    fun close() = transport.close()

    private companion object {
        const val FALLBACK_AFTER_ATTEMPTS = 3
    }
}
