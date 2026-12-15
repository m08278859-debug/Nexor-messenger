package com.nexor.messenger

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class StorageCoordinatorRegistration(val nodeToken: String)
data class StorageCoordinatorTask(
    val taskId: String,
    val objectId: String,
    val chunkIndex: Int,
    val operation: String,
    val chunkId: String,
    val dataBase64: String?
)
data class StorageCoordinatorStats(
    val totalNodes: Long,
    val onlineNodes: Long,
    val offlineNodes: Long,
    val totalQuotaBytes: Long,
    val usedBytes: Long,
    val reservedBytes: Long
)
data class StorageCoordinatorNode(
    val nodeId: String,
    val role: String,
    val quotaBytes: Long,
    val usedBytes: Long,
    val online: Boolean
)

data class StorageServerMetrics(
    val sampledAt: String,
    val uptimeSeconds: Long,
    val processCpuPercent: Double,
    val processRssBytes: Long,
    val heapUsedBytes: Long,
    val heapTotalBytes: Long,
    val hostCpuCores: Int,
    val hostLoadAverage: List<Double>,
    val hostTotalMemoryBytes: Long,
    val hostFreeMemoryBytes: Long,
    val databaseTotalConnections: Long?,
    val databaseIdleConnections: Long?,
    val databaseWaitingRequests: Long?,
    val requests: Long,
    val requestBytes: Long,
    val responseBytes: Long,
    val serverErrors5xx: Long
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
            StorageCoordinatorRegistration(JSONObject(readBodyLimited(it, 16 * 1024)).getString("nodeToken"))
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

    fun claimTask(nodeId: String, nodeToken: String): StorageCoordinatorTask? {
        val response = execute(
            Request.Builder().url("$root/v1/storage/nodes/tasks/claim")
                .header("Authorization", "Node $nodeToken")
                .post(JSONObject().put("nodeId", nodeId).toString().toRequestBody(JSON))
                .build()
        )
        return response.use {
            if (!it.isSuccessful) throw IllegalStateException("Не удалось получить задачу узла (HTTP ${it.code}).")
            val task = JSONObject(readBodyLimited(it, MAX_TASK_RESPONSE_BYTES)).optJSONObject("task") ?: return@use null
            StorageCoordinatorTask(
                taskId = task.getString("taskId"),
                objectId = task.getString("objectId"),
                chunkIndex = task.getInt("chunkIndex"),
                operation = task.getString("operation"),
                chunkId = task.getString("chunkId"),
                dataBase64 = task.optString("dataBase64").takeIf { value -> value.isNotBlank() }
            )
        }
    }

    fun completeTask(nodeId: String, nodeToken: String, task: StorageCoordinatorTask, success: Boolean, bytes: ByteArray? = null) {
        val body = JSONObject()
            .put("nodeId", nodeId)
            .put("success", success)
        if (success && task.operation == "put") body.put("sha256", task.chunkId)
        if (success && task.operation == "get" && bytes != null) {
            body.put("dataBase64", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
        }
        val response = execute(
            Request.Builder().url("$root/v1/storage/nodes/tasks/${task.taskId}/complete")
                .header("Authorization", "Node $nodeToken")
                .post(body.toString().toRequestBody(JSON))
                .build()
        )
        response.use {
            if (!it.isSuccessful) throw IllegalStateException("Координатор не принял результат задачи (HTTP ${it.code}).")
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
            val json = JSONObject(readBodyLimited(it, 64 * 1024))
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

    fun fetchNodes(): List<StorageCoordinatorNode> {
        val response = execute(
            Request.Builder().url("$root/v1/storage/nodes")
                .header("Authorization", "Bearer $userToken")
                .get().build()
        )
        return response.use {
            if (!it.isSuccessful) throw IllegalStateException("Нет доступа к списку узлов (HTTP ${it.code}).")
            val array = JSONObject(readBodyLimited(it, 256 * 1024)).optJSONArray("nodes") ?: return@use emptyList()
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("nodeId")
                if (id.isBlank()) null else StorageCoordinatorNode(
                    nodeId = id,
                    role = item.optString("role", "USER"),
                    quotaBytes = item.optLong("quotaBytes"),
                    usedBytes = item.optLong("usedBytes"),
                    online = item.optBoolean("online")
                )
            }
        }
    }

    fun fetchServerMetrics(): StorageServerMetrics {
        val response = execute(
            Request.Builder().url("$root/v1/admin/metrics")
                .header("Authorization", "Bearer $userToken")
                .get().build()
        )
        return response.use {
            if (!it.isSuccessful) throw IllegalStateException("Нет доступа к мониторингу сервера (HTTP ${it.code}).")
            val json = JSONObject(readBodyLimited(it, 64 * 1024))
            val process = json.getJSONObject("process")
            val host = json.getJSONObject("host")
            val database = json.getJSONObject("database")
            val traffic = json.getJSONObject("traffic")
            val load = host.optJSONArray("loadAverage")
            StorageServerMetrics(
                sampledAt = json.optString("sampledAt"),
                uptimeSeconds = json.optLong("uptimeSeconds"),
                processCpuPercent = process.optDouble("cpuPercent"),
                processRssBytes = process.optLong("rssBytes"),
                heapUsedBytes = process.optLong("heapUsedBytes"),
                heapTotalBytes = process.optLong("heapTotalBytes"),
                hostCpuCores = host.optInt("cpuCores"),
                hostLoadAverage = if (load == null) emptyList() else (0 until load.length()).map { index -> load.optDouble(index) },
                hostTotalMemoryBytes = host.optLong("totalMemoryBytes"),
                hostFreeMemoryBytes = host.optLong("freeMemoryBytes"),
                databaseTotalConnections = if (database.isNull("totalConnections")) null else database.optLong("totalConnections"),
                databaseIdleConnections = if (database.isNull("idleConnections")) null else database.optLong("idleConnections"),
                databaseWaitingRequests = if (database.isNull("waitingRequests")) null else database.optLong("waitingRequests"),
                requests = traffic.optLong("requests"),
                requestBytes = traffic.optLong("requestBytesFromContentLength"),
                responseBytes = traffic.optLong("responseBytes"),
                serverErrors5xx = traffic.optLong("serverErrors5xx")
            )
        }
    }

    private fun readBodyLimited(response: okhttp3.Response, maxBytes: Int): String {
        val body = response.body ?: return ""
        val declared = body.contentLength()
        require(declared == -1L || declared <= maxBytes.toLong()) {
            "Ответ координатора превышает допустимый размер."
        }
        val output = ByteArrayOutputStream(minOf(maxBytes, 8 * 1024))
        body.byteStream().use { input ->
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "Ответ координатора превышает допустимый размер." }
                output.write(buffer, 0, count)
            }
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    private fun execute(request: Request) = http.newCall(request).execute()

    private companion object {
        const val MAX_TASK_RESPONSE_BYTES = 1_500_000
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
