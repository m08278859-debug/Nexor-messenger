package com.nexor.messenger

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class StorageCoordinatorRegistration(val nodeToken: String)
data class StorageCoordinatorStats(
    val totalNodes: Long,
    val onlineNodes: Long,
    val offlineNodes: Long,
    val totalQuotaBytes: Long,
    val usedBytes: Long,
    val reservedBytes: Long
)

/** HTTPS-only client for registering this phone in the shared storage pool. */
internal class StorageCoordinatorClient(config: FallbackRelayConfig) {
    private val root = config.baseUrl.trimEnd('/')
    private val userToken = config.bearerToken
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    init {
        require(root.startsWith("https://", ignoreCase = true))
        require(userToken.length in 32..512)
    }

    fun register(nodeId: String, quotaBytes: Long): StorageCoordinatorRegistration {
        val response = execute(
            Request.Builder().url("$root/v1/storage/nodes/register")
                .header("Authorization", "Bearer $userToken")
                .post(JSONObject().put("nodeId", nodeId).put("quotaBytes", quotaBytes).toString().toRequestBody(JSON))
                .build()
        )
        return response.use {
            if (it.code != 201) throw IllegalStateException("Координатор не зарегистрировал узел (HTTP ${it.code}).")
            StorageCoordinatorRegistration(JSONObject(it.body?.string().orEmpty()).getString("nodeToken"))
        }
    }

    fun heartbeat(nodeId: String, nodeToken: String, usedBytes: Long, enabled: Boolean = true) {
        val response = execute(
            Request.Builder().url("$root/v1/storage/nodes/heartbeat")
                .header("Authorization", "Node $nodeToken")
                .post(JSONObject().put("nodeId", nodeId).put("usedBytes", usedBytes).put("enabled", enabled).toString().toRequestBody(JSON))
                .build()
        )
        response.use {
            if (!it.isSuccessful) throw IllegalStateException("Координатор отклонил сигнал узла (HTTP ${it.code}).")
        }
    }

    fun fetchStats(): StorageCoordinatorStats {
        val response = execute(
            Request.Builder().url("$root/v1/storage/stats")
                .header("Authorization", "Bearer $userToken")
                .get().build()
        )
        return response.use {
            if (!it.isSuccessful) throw IllegalStateException("Нет доступа к статистике пула (HTTP ${it.code}).")
            val json = JSONObject(it.body?.string().orEmpty())
            StorageCoordinatorStats(
                totalNodes = json.optLong("totalNodes"),
                onlineNodes = json.optLong("onlineNodes"),
                offlineNodes = json.optLong("offlineNodes"),
                totalQuotaBytes = json.optLong("totalQuotaBytes"),
                usedBytes = json.optLong("usedBytes"),
                reservedBytes = json.optLong("reservedBytes")
            )
        }
    }

    private fun execute(request: Request) = http.newCall(request).execute()

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
