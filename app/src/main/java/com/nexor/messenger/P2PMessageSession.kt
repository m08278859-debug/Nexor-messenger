package com.nexor.messenger

import android.content.Context
import org.webrtc.SurfaceViewRenderer
import org.json.JSONObject
import java.util.UUID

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

    private val activeTurnServerConfig = if (strictServerless) null else turnServerConfig
    private val olm = VodozemacCryptoCore(context)
    private val sessionStore = VodozemacSessionStore(context)
    private val remoteOlmBundle = JSONObject(remoteOlmPublicBundleJson)
    private val remoteCurve25519IdentityKey =
        remoteOlmBundle.getString("curve25519_identity_key")
    private val remoteEd25519SigningKey =
        remoteOlmBundle.getString("ed25519_signing_key")
    private val peerIdentityFingerprint = PeerSessionIdentity.fingerprint(
        remoteUserId,
        remoteCurve25519IdentityKey,
        remoteEd25519SigningKey,
        trustedRemoteSigningPublicKeyJson
    )
    private val restoredHandshake = sessionStore.loadPendingHandshake(conversationId)
    @Volatile private var olmSessionId: String? =
        restoredHandshake?.sessionId ?: sessionStore.loadConversationSession(conversationId)
    @Volatile private var pendingFirstFrame: String? = restoredHandshake?.frame

    init {
        val savedPeerIdentity = sessionStore.loadConversationPeerIdentity(conversationId)
        val hasPersistedSession = olmSessionId != null || restoredHandshake != null
        require(savedPeerIdentity != null || !hasPersistedSession) {
            "Старая Olm-сессия не имеет сохранённой привязки к ключу контакта. Сбрось криптосессию после повторной сверки отпечатка."
        }
        require(savedPeerIdentity == null || PeerSessionIdentity.matches(savedPeerIdentity, peerIdentityFingerprint)) {
            "Ключ контакта отличается от ключа, к которому привязана сохранённая Olm-сессия. Сверь отпечаток и явно сбрось криптосессию."
        }
    }
    private var pendingFileTransferPlainFrame: String? = null
    private var pendingFileTransferEncryptedFrame: String? = null
    // Separate limits keep chat/control abuse bounded without throttling normal file chunks.
    private val inboundChatLimiter = SecuritySlidingWindowRateLimiter(120, 60_000L, 1)
    private val outboundChatLimiter = SecuritySlidingWindowRateLimiter(60, 60_000L, 1)
    private val inboundFileFrameLimiter = SecuritySlidingWindowRateLimiter(40, 1_000L, 1)
    private val outboundFileFrameLimiter = SecuritySlidingWindowRateLimiter(40, 1_000L, 1)
    private val inboundControlLimiter = SecuritySlidingWindowRateLimiter(60, 60_000L, 1)
    private val monotonicClock: () -> Long = { android.os.SystemClock.elapsedRealtime() }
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
                    require(SecurityInputPolicy.isBoundedUtf8(payload, MAX_ENCRYPTED_FRAME_UTF8_BYTES)) {
                        "Сетевой кадр превышает допустимый размер."
                    }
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
        require(SecurityInputPolicy.isBoundedUtf8(plaintext, SecurityInputPolicy.MAX_DISPLAY_TEXT_UTF8_BYTES)) {
            "Сообщение превышает допустимый размер."
        }
        if (!outboundChatLimiter.allow(localUserId, monotonicClock())) {
            listener.onMessageRejected("Слишком много сообщений. Подождите немного.")
            return false
        }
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
        require(SecurityInputPolicy.isBoundedUtf8(frame, MAX_FILE_FRAME_UTF8_BYTES)) {
            "Кадр передачи файла превышает допустимый размер."
        }
        val sessionId = olmSessionId ?: return false
        if (!outboundFileFrameLimiter.allow(localUserId, monotonicClock())) {
            listener.onMessageRejected("Слишком высокая скорость отправки частей файла.")
            return false
        }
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
        sessionStore.bindConversationPeerIdentity(conversationId, peerIdentityFingerprint)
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
        // Offline messages never leave this device for server-side mailbox storage.
        // A successful local data-channel write is only a transport attempt, not delivery.
        val acceptedByP2P = transport.sendText(encodedFrame)
        val now = System.currentTimeMillis()
        val attempt = prepared.attemptCount + 1
        historyStore.save(
            prepared.copy(
                deliveryState = if (acceptedByP2P) MessageDeliveryState.SENT_TO_TRANSPORT else MessageDeliveryState.PENDING,
                attemptCount = attempt,
                nextAttemptAtEpochMillis = now + P2PRetryPolicy.delayMillis(attempt),
                fallbackQueued = false
            )
        )
        return acceptedByP2P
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
            sessionStore.bindConversationPeerIdentity(conversationId, peerIdentityFingerprint)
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
                check(inboundControlLimiter.allow(remoteUserId, monotonicClock())) {
                    "Слишком много управляющих сообщений от контакта."
                }
                require(payload.getString("senderId") == remoteUserId)
                require(payload.getString("recipientId") == localUserId)
                require(payload.getString("conversationId") == conversationId)
                retryPending()
                "session_init"
            }
            "chat" -> {
                check(inboundChatLimiter.allow(remoteUserId, monotonicClock())) {
                    "Слишком много сообщений от контакта."
                }
                val messageId = payload.getString("messageId")
                val senderId = payload.getString("senderId")
                val recipientId = payload.getString("recipientId")
                val incomingConversation = payload.getString("conversationId")
                val createdAt = payload.getLong("createdAt")
                val body = payload.getString("plaintext")
                require(senderId == remoteUserId && recipientId == localUserId)
                require(incomingConversation == conversationId)
                require(messageId.isNotBlank() && createdAt > 0L && body.isNotBlank())
                require(SecurityInputPolicy.isBoundedUtf8(body, SecurityInputPolicy.MAX_DISPLAY_TEXT_UTF8_BYTES)) {
                    "Полученное сообщение превышает допустимый размер."
                }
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
                require(frame.isNotBlank() &&
                    SecurityInputPolicy.isBoundedUtf8(frame, MAX_FILE_FRAME_UTF8_BYTES)) {
                    "Кадр передачи файла превышает допустимый размер."
                }
                check(inboundFileFrameLimiter.allow(remoteUserId, monotonicClock())) {
                    "Слишком высокая скорость получения частей файла."
                }
                listener.onFileTransferPayload(frame)
                "file_transfer"
            }
            "call_control" -> {
                check(inboundControlLimiter.allow(remoteUserId, monotonicClock())) {
                    "Слишком много управляющих сообщений от контакта."
                }
                require(payload.getString("senderId") == remoteUserId)
                require(payload.getString("recipientId") == localUserId)
                require(payload.getString("conversationId") == conversationId)
                require(payload.getString("control") == "hangup")
                transport.endAudioCall()
                listener.onAudioCallEnded()
                "call_control"
            }
            "receipt" -> {
                check(inboundControlLimiter.allow(remoteUserId, monotonicClock())) {
                    "Слишком много квитанций от контакта."
                }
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
            // The sender retries its locally stored message; duplicate detection
            // causes this receipt to be regenerated on the next direct P2P attempt.
            listener.onMessageRejected("Квитанция будет повторно отправлена при следующей P2P-попытке.")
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
        const val MAX_ENCRYPTED_FRAME_UTF8_BYTES = 192 * 1024
        const val MAX_FILE_FRAME_UTF8_BYTES = 96 * 1024
    }
}
