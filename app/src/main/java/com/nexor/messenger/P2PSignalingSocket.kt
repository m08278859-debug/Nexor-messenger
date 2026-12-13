package com.nexor.messenger

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Exchanges WebRTC negotiation data only. Chat payloads never pass through signaling. */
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
    private var socket: WebSocket? = null

    init {
        require(endpoint.startsWith("wss://")) { "Signaling endpoint must use secure wss://" }
        require(roomToken.matches(Regex("[A-Fa-f0-9]{32,64}"))) { "Room token must be a random 128-bit or stronger hex token" }
        require(peerId.matches(Regex("[A-Za-z0-9_-]{6,64}"))) { "Invalid peer ID" }
        val request = Request.Builder().url(endpoint).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onState("SIGNALING_CONNECTED")
                webSocket.send(JSONObject().put("type", "join").put("room", roomToken).put("peerId", peerId).toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try { onSignal(JSONObject(text)) } catch (_: Exception) { onState("SIGNALING_INVALID_MESSAGE") }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { onState("SIGNALING_ERROR") }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { onState("SIGNALING_CLOSED") }
        })
    }

    fun send(message: JSONObject): Boolean = socket?.send(message.toString()) ?: false

    fun close() {
        socket?.close(1000, "peer closed")
        socket = null
        client.dispatcher.executorService.shutdown()
    }
}
