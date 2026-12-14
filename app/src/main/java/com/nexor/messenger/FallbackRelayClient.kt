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
            Request.Builder().url("$root/v1/storage/objects")
                .post(body.toRequestBody(JSON)).build()
        )
        return response.use {
            if (it.code == 200 || it.code == 202) true
            else throw IllegalStateException("Резервный сервис отклонил очередь (HTTP ${it.code}).")
        }
    }

    fun fetchMailbox(): List<FallbackRelayEnvelope> {
        val mailboxResponse = execute(Request.Builder().url("$root/v1/storage/mailbox").get().build())
        val objects = mailboxResponse.use {
            if (!it.isSuccessful) throw IllegalStateException("Не удалось получить очередь общего хранилища (HTTP ${it.code}).")
            val array = JSONObject(it.body?.string().orEmpty()).optJSONArray("objects")
            if (array == null) emptyList()
            else (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                item.optString("id").takeIf { id -> id.isNotBlank() }
            }
        }
        return objects.mapNotNull { id ->
            // This starts retrieval tasks on the community nodes. The next mailbox poll
            // returns the complete ciphertext after the nodes have uploaded all blocks.
            val startResponse = execute(Request.Builder().url("$root/v1/storage/objects/$id").get().build())
            startResponse.use {
                if (!it.isSuccessful && it.code != 202) {
                    throw IllegalStateException("Не удалось запросить сообщение из общего хранилища (HTTP ${it.code}).")
                }
            }
            val downloadResponse = execute(Request.Builder().url("$root/v1/storage/objects/$id/download").get().build())
            downloadResponse.use {
                if (it.code == 202) return@mapNotNull null
                if (!it.isSuccessful) throw IllegalStateException("Не удалось собрать сообщение из блоков (HTTP ${it.code}).")
                val item = JSONObject(it.body?.string().orEmpty())
                val ciphertext = item.optString("ciphertextBase64")
                val digest = item.optString("sha256")
                if (ciphertext.isBlank() || digest.isBlank()) null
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
            Request.Builder().url("$root/v1/storage/objects/${envelope.id}/ack")
                .post(body.toRequestBody(JSON)).build()
        )
        return response.use { it.code == 200 || it.code == 202 || it.code == 404 }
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
