package com.nexor.messenger

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class FallbackRelayEnvelope(
    val id: String,
    val ciphertextBase64: String,
    val sha256: String
)

/** Optional HTTPS store-and-forward client, called when direct P2P cannot accept a frame. */
class FallbackRelayClient(baseUrl: String, private val bearerToken: String) {
    private val root = baseUrl.trimEnd('/')
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    init {
        require(root.startsWith("https://", ignoreCase = true)) { "Fallback relay requires HTTPS" }
        require(bearerToken.length in 32..512)
    }

    fun enqueue(
        messageId: String,
        recipientId: String,
        encryptedFrame: String,
        scheduledAtEpochMillis: Long? = null
    ): Boolean {
        require(messageId.isNotBlank() && recipientId.isNotBlank())
        val bytes = encryptedFrame.toByteArray(Charsets.UTF_8)
        val body = JSONObject()
            .put("id", messageId)
            .put("recipientId", recipientId)
            .put("ciphertextBase64", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
            .put("expiresAt", System.currentTimeMillis() + 7L * 24L * 60L * 60L * 1000L)
            .apply { if (scheduledAtEpochMillis != null) put("scheduledAt", scheduledAtEpochMillis) }
            .toString()
        val response = execute(
            Request.Builder().url("$root/v1/envelopes")
                .post(body.toRequestBody(JSON)).build()
        )
        return response.use {
            if (it.code == 200 || it.code == 202) true
            else throw IllegalStateException("Резервный сервис отклонил очередь (HTTP ${it.code}).")
        }
    }

    fun fetchMailbox(): List<FallbackRelayEnvelope> {
        val response = execute(Request.Builder().url("$root/v1/mailbox").get().build())
        return response.use {
            if (!it.isSuccessful) throw IllegalStateException("Не удалось получить резервную очередь (HTTP ${it.code}).")
            val json = JSONObject(it.body?.string().orEmpty())
            val array = json.optJSONArray("envelopes")
            if (array == null) emptyList()
            else (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                val ciphertext = item.optString("ciphertextBase64")
                val digest = item.optString("sha256")
                if (id.isBlank() || ciphertext.isBlank() || digest.isBlank()) null
                else FallbackRelayEnvelope(id, ciphertext, digest)
            }
        }
    }

    fun acknowledgePersisted(envelope: FallbackRelayEnvelope): Boolean {
        val body = JSONObject()
            .put("messageId", envelope.id)
            .put("persisted", true)
            .put("sha256", envelope.sha256)
            .toString()
        val response = execute(
            Request.Builder().url("$root/v1/envelopes/${envelope.id}/ack")
                .post(body.toRequestBody(JSON)).build()
        )
        return response.use { it.code == 200 || it.code == 404 }
    }

    private fun execute(request: Request): okhttp3.Response {
        val authenticated = request.newBuilder()
            .header("Authorization", "Bearer $bearerToken")
            .header("Accept", "application/json")
            .build()
        return http.newCall(authenticated).execute()
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
