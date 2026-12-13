package com.nexor.messenger

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

/**
 * Exchanges WebRTC negotiation data only. Chat payloads never pass through signaling.
 * Room and peer identifiers are supplied in the WebSocket URL so the Cloudflare
 * Durable Object can route the connection without a preliminary join message.
 */
internal class P2PSignalingSocket(
    endpoint: String,
    private val roomToken: String,
    private val peerId: String,
    private val onSignal: (JSONObject) -> Unit,
    private val onState: (String) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val pending = ConcurrentLinkedQueue<String>()
    @Volatile private var opened = false
    @Volatile private var closed = false
    private var socket: WebSocket? = null

    init {
        require(endpoint.startsWith("wss://")) { "Signaling endpoint must use secure wss://" }
        require(roomToken.matches(Regex("[A-Fa-f0-9]{32,64}"))) {
            "Room token must be a random 128-bit or stronger hex token"
        }
        require(peerId.matches(Regex("[A-Za-z0-9_-]{6,64}"))) { "Invalid peer ID" }

        val url = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("room", roomToken)
            .addQueryParameter("peerId", peerId)
            .build()
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(this@P2PSignalingSocket) {
                    if (closed) {
                        webSocket.close(1000, "client closed")
                        return
                    }
                    opened = true
                    while (true) {
                        val queued = pending.poll() ?: break
                        if (!webSocket.send(queued)) {
                            pending.clear()
                            opened = false
                            onState("SIGNALING_SEND_FAILED")
                            break
                        }
                    }
                }
                onState(if (opened) "SIGNALING_CONNECTED" else "SIGNALING_SEND_FAILED")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try { onSignal(JSONObject(text)) }
                catch (_: Exception) { onState("SIGNALING_INVALID_MESSAGE") }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                synchronized(this@P2PSignalingSocket) {
                    opened = false
                    pending.clear()
                }
                onState("SIGNALING_ERROR")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(this@P2PSignalingSocket) { opened = false }
                onState("SIGNALING_CLOSED")
            }
        })
    }

    @Synchronized
    fun send(message: JSONObject): Boolean {
        if (closed) return false
        val encoded = message.toString()
        if (encoded.toByteArray(Charsets.UTF_8).size > MAX_QUEUED_SIGNAL_BYTES) return false
        if (opened) return socket?.send(encoded) ?: false
        if (pending.size >= MAX_PENDING_SIGNALS) return false
        pending.add(encoded)
        return true
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        opened = false
        pending.clear()
        socket?.close(1000, "peer closed")
        socket = null
        client.dispatcher.executorService.shutdown()
    }

    private companion object {
        const val MAX_PENDING_SIGNALS = 128
        const val MAX_QUEUED_SIGNAL_BYTES = 48 * 1024
    }
}
