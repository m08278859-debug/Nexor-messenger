package com.nexor.messenger

import android.content.Context
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * WebRTC reliable/ordered data-channel transport.
 * sendText accepts only an already encrypted and authenticated envelope.
 */
class WebRtcP2PTransport(
    context: Context,
    signalingUrl: String?,
    roomToken: String?,
    localPeerId: String,
    private val initiator: Boolean,
    private val listener: Listener,
    // Multiple STUN endpoints improve ICE candidate discovery across different NATs.
    // They do not provide TURN relaying and cannot guarantee connectivity on every carrier.
    stunUrls: List<String> = listOf(
        "stun:stun.l.google.com:19302",
        "stun:stun1.l.google.com:19302",
        "stun:stun2.l.google.com:19302",
        "stun:stun3.l.google.com:19302",
        "stun:stun4.l.google.com:19302"
    )
) {
    interface Listener {
        fun onStateChanged(state: String)
        fun onEncryptedPayload(payload: String)
        fun onLocalDescription(descriptionJson: String)
    }

    private val appContext = context.applicationContext
    private val pendingCandidates = ConcurrentLinkedQueue<IceCandidate>()
    private val pendingLocalSignals = ConcurrentLinkedQueue<JSONObject>()
    @Volatile private var remoteDescriptionSet = false
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    @Volatile private var closed = false
    @Volatile private var signaling: P2PSignalingSocket? = null
    @Volatile private var localDescriptionType: String? = null
    @Volatile private var localDescriptionPublished = false

    init {
        val factory = sharedFactory(appContext)
        val iceServers = stunUrls.map { url -> PeerConnection.IceServer.builder(url).createIceServer() }
        val configuration = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        peerConnection = factory.createPeerConnection(configuration, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) {
                listener.onStateChanged("SIGNALING_" + state.name)
            }
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                listener.onStateChanged("ICE_" + state.name)
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                listener.onStateChanged("ICE_GATHERING_" + state.name)
                if (state == PeerConnection.IceGatheringState.COMPLETE) publishManualDescriptionIfReady()
            }
            override fun onIceCandidate(candidate: IceCandidate) {
                val signal = JSONObject().put("type", "candidate").put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex).put("candidate", candidate.sdp)
                val activeSignaling = signaling
                if (activeSignaling == null) {
                    if (pendingLocalSignals.size < MAX_PENDING_LOCAL_SIGNALS) pendingLocalSignals.add(signal)
                    else listener.onStateChanged("LOCAL_CANDIDATE_QUEUE_FULL")
                } else {
                    activeSignaling.send(signal)
                }
            }
            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
            override fun onAddStream(stream: org.webrtc.MediaStream) = Unit
            override fun onRemoveStream(stream: org.webrtc.MediaStream) = Unit
            override fun onDataChannel(channel: DataChannel) { attachDataChannel(channel) }
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: org.webrtc.RtpReceiver, streams: Array<org.webrtc.MediaStream>) = Unit
        }) ?: throw IllegalStateException("Could not create WebRTC peer connection")

        if (!signalingUrl.isNullOrBlank()) {
            require(!roomToken.isNullOrBlank()) { "Room token is required for server signaling" }
            signaling = P2PSignalingSocket(
                signalingUrl, roomToken, localPeerId,
                onSignal = ::handleSignal,
                onState = listener::onStateChanged
            )
            while (true) {
                val queuedSignal = pendingLocalSignals.poll() ?: break
                signaling?.send(queuedSignal)
            }
        } else {
            listener.onStateChanged("MANUAL_SIGNALING_READY")
        }

        if (initiator) {
            val channel = peerConnection!!.createDataChannel("nexor-chat-v1", DataChannel.Init().apply { ordered = true })
                ?: throw IllegalStateException("Could not create WebRTC data channel")
            attachDataChannel(channel)
            if (signaling == null) createOffer()
        }
    }

    /** Apply an offer/answer JSON copied directly between the two devices. */
    fun applyRemoteDescription(descriptionJson: String): Boolean {
        if (closed || signaling != null) return false
        return try {
            val json = JSONObject(descriptionJson)
            val type = json.getString("type")
            val sdp = json.getString("sdp")
            val sessionType = when (type) {
                "offer" -> SessionDescription.Type.OFFER
                "answer" -> SessionDescription.Type.ANSWER
                else -> return false
            }
            setRemoteDescription(SessionDescription(sessionType, sdp)) {
                if (sessionType == SessionDescription.Type.OFFER) createAnswer()
                else listener.onStateChanged("MANUAL_ANSWER_APPLIED")
            }
            true
        } catch (_: Exception) {
            listener.onStateChanged("MANUAL_DESCRIPTION_INVALID")
            false
        }
    }

    fun sendEnvelope(message: SignedEncryptedMessage): Boolean = sendText(SignedEncryptedMessageCodec.encode(message))

    fun sendText(encryptedEnvelopeJson: String): Boolean {
        if (closed || encryptedEnvelopeJson.isBlank()) return false
        val channel = dataChannel ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        val bytes = encryptedEnvelopeJson.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_MESSAGE_BYTES) return false
        return channel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
    }

    fun close() {
        if (closed) return
        closed = true
        dataChannel?.unregisterObserver()
        dataChannel?.close()
        dataChannel?.dispose()
        peerConnection?.close()
        peerConnection?.dispose()
        signaling?.close()
        listener.onStateChanged("CLOSED")
    }

    private fun attachDataChannel(channel: DataChannel) {
        dataChannel?.unregisterObserver()
        dataChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit
            override fun onStateChange() { listener.onStateChanged("DATA_CHANNEL_" + channel.state().name) }
            override fun onMessage(buffer: DataChannel.Buffer) {
                if (buffer.binary) {
                    listener.onStateChanged("REJECTED_BINARY_PAYLOAD")
                    return
                }
                val data = buffer.data.slice()
                if (data.remaining() > MAX_MESSAGE_BYTES) {
                    listener.onStateChanged("REJECTED_OVERSIZED_PAYLOAD")
                    return
                }
                val bytes = ByteArray(data.remaining())
                data.get(bytes)
                listener.onEncryptedPayload(String(bytes, StandardCharsets.UTF_8))
            }
        })
    }

    private fun handleSignal(message: JSONObject) {
        when (message.optString("type")) {
            "peer-ready" -> if (initiator) createOffer()
            "offer" -> {
                val sdp = message.optString("sdp")
                if (sdp.isNotBlank()) setRemoteDescription(SessionDescription(SessionDescription.Type.OFFER, sdp)) { createAnswer() }
            }
            "answer" -> {
                val sdp = message.optString("sdp")
                if (sdp.isNotBlank()) setRemoteDescription(SessionDescription(SessionDescription.Type.ANSWER, sdp)) {}
            }
            "candidate" -> {
                val candidate = IceCandidate(message.optString("sdpMid"), message.optInt("sdpMLineIndex"), message.optString("candidate"))
                if (remoteDescriptionSet) peerConnection?.addIceCandidate(candidate) else pendingCandidates.add(candidate)
            }
            "peer-left" -> listener.onStateChanged("PEER_LEFT")
            "error" -> listener.onStateChanged("SIGNALING_" + message.optString("code", "ERROR"))
        }
    }

    private fun createOffer() {
        peerConnection?.createOffer(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) { setLocalDescription(description, "offer") }
            override fun onSetSuccess() = Unit
            override fun onCreateFailure(error: String) { listener.onStateChanged("OFFER_FAILED") }
            override fun onSetFailure(error: String) = Unit
        }, MediaConstraints())
    }

    private fun createAnswer() {
        peerConnection?.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) { setLocalDescription(description, "answer") }
            override fun onSetSuccess() = Unit
            override fun onCreateFailure(error: String) { listener.onStateChanged("ANSWER_FAILED") }
            override fun onSetFailure(error: String) = Unit
        }, MediaConstraints())
    }

    private fun setLocalDescription(description: SessionDescription, type: String) {
        localDescriptionType = type
        localDescriptionPublished = false
        peerConnection?.setLocalDescription(object : SdpObserver {
            override fun onSetSuccess() {
                if (signaling != null) signaling?.send(JSONObject().put("type", type).put("sdp", description.description))
                else if (peerConnection?.iceGatheringState() == PeerConnection.IceGatheringState.COMPLETE) publishManualDescriptionIfReady()
            }
            override fun onSetFailure(error: String) { listener.onStateChanged("LOCAL_SDP_FAILED") }
            override fun onCreateSuccess(description: SessionDescription) = Unit
            override fun onCreateFailure(error: String) = Unit
        }, description)
    }

    private fun publishManualDescriptionIfReady() {
        if (signaling != null || localDescriptionPublished || closed) return
        val type = localDescriptionType ?: return
        val sdp = peerConnection?.localDescription?.description ?: return
        localDescriptionPublished = true
        listener.onLocalDescription(JSONObject().put("type", type).put("sdp", sdp).toString())
        listener.onStateChanged("MANUAL_DESCRIPTION_READY")
    }

    private fun setRemoteDescription(description: SessionDescription, afterSet: () -> Unit) {
        peerConnection?.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                while (true) {
                    val candidate = pendingCandidates.poll() ?: break
                    peerConnection?.addIceCandidate(candidate)
                }
                afterSet()
            }
            override fun onSetFailure(error: String) { listener.onStateChanged("REMOTE_SDP_FAILED") }
            override fun onCreateSuccess(description: SessionDescription) = Unit
            override fun onCreateFailure(error: String) = Unit
        }, description)
    }

    companion object {
        private const val MAX_MESSAGE_BYTES = 256 * 1024
        private const val MAX_PENDING_LOCAL_SIGNALS = 128
        @Volatile private var factoryInstance: PeerConnectionFactory? = null

        private fun sharedFactory(context: Context): PeerConnectionFactory =
            factoryInstance ?: synchronized(this) {
                factoryInstance ?: run {
                    val options = PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                        .createInitializationOptions()
                    PeerConnectionFactory.initialize(options)
                    PeerConnectionFactory.builder().createPeerConnectionFactory().also {
                        factoryInstance = it
                    }
                }
            }
    }
}
