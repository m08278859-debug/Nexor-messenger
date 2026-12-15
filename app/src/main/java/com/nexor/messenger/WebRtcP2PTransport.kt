package com.nexor.messenger

import android.content.Context
import android.content.Context.AUDIO_SERVICE
import android.media.AudioManager
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.Manifest
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.EglBase
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.AudioTrack
import org.webrtc.RtpSender
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * WebRTC reliable/ordered data-channel transport.
 * sendText accepts only an already encrypted and authenticated envelope.
 */
class WebRtcP2PTransport(
    context: Context,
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
    ),
    // Optional operator-provided TURN credentials. No public credentials are bundled.
    turnServer: TurnServerConfig? = null,
    private val serverlessOnly: Boolean = false
) {
    interface Listener {
        fun onStateChanged(state: String)
        fun onEncryptedPayload(payload: String)
        fun onLocalDescription(descriptionJson: String)
    }

    private val appContext = context.applicationContext
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    @Volatile private var closed = false
    @Volatile private var localDescriptionType: String? = null
    @Volatile private var localDescriptionPublished = false
    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var audioSender: RtpSender? = null
    private var videoCapturer: VideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var videoSender: RtpSender? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var remoteAudioTrack: AudioTrack? = null
    @Volatile private var audioCallActive = false
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var activeCameraCapturer: CameraVideoCapturer? = null
    private val audioManager = appContext.getSystemService(AUDIO_SERVICE) as AudioManager
    private var previousAudioMode: Int? = null
    private var previousSpeakerphone: Boolean? = null

    init {
        val factory = sharedFactory(appContext)
        val iceServers = buildList {
            if (!serverlessOnly) {
                stunUrls.forEach { url -> add(PeerConnection.IceServer.builder(url).createIceServer()) }
            }
            (if (serverlessOnly) null else turnServer)?.let { turn ->
                add(
                    PeerConnection.IceServer.builder(turn.url)
                        .setUsername(turn.username)
                        .setPassword(turn.credential)
                        .createIceServer()
                )
            }
        }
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
            override fun onIceCandidate(candidate: org.webrtc.IceCandidate) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
            override fun onAddStream(stream: org.webrtc.MediaStream) = Unit
            override fun onRemoveStream(stream: org.webrtc.MediaStream) = Unit
            override fun onDataChannel(channel: DataChannel) { attachDataChannel(channel) }
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: org.webrtc.RtpReceiver, streams: Array<org.webrtc.MediaStream>) {
                (receiver.track() as? AudioTrack)?.let { track ->
                    remoteAudioTrack = track
                    track.setEnabled(audioCallActive)
                }
                (receiver.track() as? VideoTrack)?.let { track ->
                    remoteVideoTrack = track
                    remoteRenderer?.let(track::addSink)
                    listener.onStateChanged("REMOTE_VIDEO_TRACK_READY")
                }
                listener.onStateChanged("REMOTE_AUDIO_TRACK_READY")
            }
        }) ?: throw IllegalStateException("Could not create WebRTC peer connection")

        listener.onStateChanged("DECENTRALIZED_SIGNALING_REQUIRED")

        if (initiator) {
            val channel = peerConnection!!.createDataChannel("nexor-chat-v1", DataChannel.Init().apply { ordered = true })
                ?: throw IllegalStateException("Could not create WebRTC data channel")
            attachDataChannel(channel)
            createOffer()
        }
    }

    /** Prepare microphone capture after runtime permission has been granted. */
    fun prepareAudioCall(): Boolean {
        if (closed) return false
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        if (localAudioTrack != null) {
            localAudioTrack?.setEnabled(true)
            return true
        }
        return try {
            val source = sharedFactory(appContext).createAudioSource(MediaConstraints())
            val track = sharedFactory(appContext).createAudioTrack("nexor-audio-" + System.currentTimeMillis(), source)
            track.setEnabled(true)
            val sender = peerConnection?.addTrack(track, listOf("nexor-audio"))
                ?: throw IllegalStateException("Не удалось добавить аудиодорожку WebRTC.")
            audioSource = source
            localAudioTrack = track
            audioSender = sender
            listener.onStateChanged("AUDIO_READY")
            true
        } catch (error: Exception) {
            listener.onStateChanged("AUDIO_PREPARE_FAILED: " + (error.message ?: "ошибка"))
            false
        }
    }

    /** Create a fresh SDP offer containing the microphone track. */
    fun startAudioCall(): Boolean {
        if (closed || localAudioTrack == null) return false
        return try {
            if (!audioCallActive) {
                previousAudioMode = audioManager.mode
                previousSpeakerphone = audioManager.isSpeakerphoneOn
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                audioManager.isSpeakerphoneOn = true
            }
            audioCallActive = true
            localAudioTrack?.setEnabled(true)
            remoteAudioTrack?.setEnabled(true)
            createOffer()
            listener.onStateChanged("AUDIO_OFFER_CREATED")
            true
        } catch (error: Exception) {
            endAudioCall()
            listener.onStateChanged("AUDIO_START_FAILED: " + (error.message ?: "ошибка"))
            false
        }
    }

    /** Stop both local capture and remote playback, then restore the user's audio route. */
    fun endAudioCall() {
        audioCallActive = false
        runCatching { localAudioTrack?.setEnabled(false) }
        runCatching { remoteAudioTrack?.setEnabled(false) }
        runCatching { audioManager.mode = previousAudioMode ?: AudioManager.MODE_NORMAL }
        runCatching { audioManager.isSpeakerphoneOn = previousSpeakerphone ?: false }
        previousAudioMode = null
        previousSpeakerphone = null
        listener.onStateChanged("AUDIO_STOPPED")
    }

    /** Create and initialize a renderer for local or remote video. */
    fun createVideoRenderer(context: Context, local: Boolean): SurfaceViewRenderer {
        val renderer = SurfaceViewRenderer(context).apply {
            init(sharedEglContext(), null)
            setEnableHardwareScaler(true)
            setMirror(local)
        }
        if (local) {
            localRenderer?.release()
            localRenderer = renderer
            localVideoTrack?.addSink(renderer)
        } else {
            remoteRenderer?.release()
            remoteRenderer = renderer
            remoteVideoTrack?.addSink(renderer)
        }
        return renderer
    }

    /** Start camera capture and add a video sender to the existing peer connection. */
    fun prepareVideoCall(): Boolean {
        if (closed) return false
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return false
        if (localVideoTrack != null) {
            localVideoTrack?.setEnabled(true)
            return true
        }
        return try {
            val enumerator = Camera2Enumerator(appContext)
            val cameraName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
                ?: enumerator.deviceNames.firstOrNull()
                ?: throw IllegalStateException("Камера не найдена.")
            val capturer = enumerator.createCapturer(cameraName, null)
                ?: throw IllegalStateException("Не удалось открыть камеру.")
            videoCapturer = capturer
            activeCameraCapturer = capturer as? CameraVideoCapturer
            val helper = SurfaceTextureHelper.create("NexorCameraCapture", sharedEglContext())
                ?: throw IllegalStateException("Не удалось подготовить видеопоток.")
            surfaceTextureHelper = helper
            val source = sharedFactory(appContext).createVideoSource(capturer.isScreencast)
            videoSource = source
            capturer.initialize(helper, appContext, source.capturerObserver)
            capturer.startCapture(1280, 720, 30)
            val track = sharedFactory(appContext).createVideoTrack("nexor-video-" + System.currentTimeMillis(), source)
            localVideoTrack = track
            track.setEnabled(true)
            val sender = peerConnection?.addTrack(track, listOf("nexor-video"))
                ?: throw IllegalStateException("Не удалось добавить видеодорожку WebRTC.")
            videoSender = sender
            localRenderer?.let(track::addSink)
            listener.onStateChanged("VIDEO_READY")
            true
        } catch (error: Exception) {
            listener.onStateChanged("VIDEO_PREPARE_FAILED: " + (error.message ?: "ошибка"))
            stopVideoCapture()
            false
        }
    }

    fun startVideoCall(): Boolean {
        if (closed || localVideoTrack == null) return false
        createOffer()
        listener.onStateChanged("VIDEO_OFFER_CREATED")
        return true
    }

    fun setCameraEnabled(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
        listener.onStateChanged(if (enabled) "CAMERA_ON" else "CAMERA_OFF")
    }

    fun switchCamera(): Boolean {
        val capturer = activeCameraCapturer ?: return false
        return try {
            capturer.switchCamera(null)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stopVideoCall() {
        localVideoTrack?.setEnabled(false)
        stopVideoCapture()
        listener.onStateChanged("VIDEO_STOPPED")
    }

    private fun stopVideoCapture() {
        try { videoCapturer?.stopCapture() } catch (_: Exception) { }
        try { videoSender?.setTrack(null, false) } catch (_: Exception) { }
        localVideoTrack?.let { track ->
            localRenderer?.let(track::removeSink)
            track.dispose()
        }
        videoSource?.dispose()
        videoCapturer?.dispose()
        surfaceTextureHelper?.dispose()
        localVideoTrack = null
        videoSource = null
        videoCapturer = null
        activeCameraCapturer = null
        videoSender = null
        surfaceTextureHelper = null
    }

    /** Apply an offer/answer JSON copied directly between the two devices. */
    fun applyRemoteDescription(descriptionJson: String): Boolean {
        if (closed) return false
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
        if (bytes.size > MAX_MESSAGE_BYTES || channel.bufferedAmount() > MAX_BUFFERED_AMOUNT) return false
        return channel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
    }

    fun close() {
        if (closed) return
        closed = true
        dataChannel?.unregisterObserver()
        dataChannel?.close()
        dataChannel?.dispose()
        endAudioCall()
        localAudioTrack?.dispose()
        audioSource?.dispose()
        stopVideoCapture()
        remoteVideoTrack?.let { track -> remoteRenderer?.let(track::removeSink) }
        localRenderer?.release()
        remoteRenderer?.release()
        localRenderer = null
        remoteRenderer = null
        audioManager.mode = previousAudioMode ?: AudioManager.MODE_NORMAL
        audioManager.isSpeakerphoneOn = previousSpeakerphone ?: false
        peerConnection?.close()
        peerConnection?.dispose()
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
                if (peerConnection?.iceGatheringState() == PeerConnection.IceGatheringState.COMPLETE) publishManualDescriptionIfReady()
            }
            override fun onSetFailure(error: String) { listener.onStateChanged("LOCAL_SDP_FAILED") }
            override fun onCreateSuccess(description: SessionDescription) = Unit
            override fun onCreateFailure(error: String) = Unit
        }, description)
    }

    private fun publishManualDescriptionIfReady() {
        if (localDescriptionPublished || closed) return
        val type = localDescriptionType ?: return
        val sdp = peerConnection?.localDescription?.description ?: return
        localDescriptionPublished = true
        listener.onLocalDescription(JSONObject().put("type", type).put("sdp", sdp).toString())
        listener.onStateChanged("MANUAL_DESCRIPTION_READY")
    }

    private fun setRemoteDescription(description: SessionDescription, afterSet: () -> Unit) {
        peerConnection?.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                afterSet()
            }
            override fun onSetFailure(error: String) { listener.onStateChanged("REMOTE_SDP_FAILED") }
            override fun onCreateSuccess(description: SessionDescription) = Unit
            override fun onCreateFailure(error: String) = Unit
        }, description)
    }

    companion object {
        private const val MAX_MESSAGE_BYTES = 256 * 1024
        private const val MAX_BUFFERED_AMOUNT = 512L * 1024L
        @Volatile private var factoryInstance: PeerConnectionFactory? = null
        @Volatile private var eglInstance: EglBase? = null
        private fun sharedEglContext(): EglBase.Context =
            eglInstance?.eglBaseContext ?: synchronized(this) {
                eglInstance?.eglBaseContext ?: EglBase.create().also { eglInstance = it }.eglBaseContext
            }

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
