package com.nexor.messenger

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Authenticated HTTP storage endpoint for opaque, already-encrypted chunks.
 * It does not perform peer discovery, NAT traversal, or internet-wide registration.
 */
internal class StorageNodeServer(
    context: Context,
    private val nodeId: String,
    private val quotaBytes: Long,
    private val bearerToken: String,
    private val port: Int = DEFAULT_PORT
) : Closeable {
    private val directory = File(context.applicationContext.filesDir, "nexor_storage_node/chunks")
    private val server = ServerSocket()
    private val workers = ThreadPoolExecutor(4, 4, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(32))
    private val seenNonces = ConcurrentHashMap<String, Long>()
    // Applied before a socket is queued, so request floods cannot fill the worker queue.
    private val clientRateLimiter = SecuritySlidingWindowRateLimiter(600, 60_000L, 256)
    @Volatile private var closed = false

    fun start() {
        require(nodeId.isNotBlank() && quotaBytes > 0)
        require(bearerToken.length >= 40)
        directory.mkdirs()
        server.reuseAddress = true
        server.bind(InetSocketAddress("0.0.0.0", port), 16)
        Thread({
            while (!closed) {
                try {
                    val socket = server.accept()
                    val addressKey = sha256(
                        socket.inetAddress.hostAddress.orEmpty().toByteArray(Charsets.UTF_8)
                    )
                    if (!clientRateLimiter.allow(addressKey, android.os.SystemClock.elapsedRealtime())) {
                        runCatching {
                            socket.soTimeout = 1_000
                            respond(socket, 429, "Too Many Requests", """{"error":"rate_limited"}""")
                        }
                        runCatching { socket.close() }
                        continue
                    }
                    try {
                        workers.execute { handle(socket) }
                    } catch (_: RejectedExecutionException) {
                        runCatching { socket.close() }
                    }
                } catch (_: Exception) {
                    if (!closed) close()
                }
            }
        }, "NexorStorageAccept").apply { isDaemon = true }.start()
    }

    private fun handle(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 8_000
                val input = BufferedInputStream(client.getInputStream())
                val lines = String(readHeaders(input), Charsets.US_ASCII).split("\r\n")
                val request = lines.firstOrNull().orEmpty().split(" ")
                if (request.size != 3 || request[2] != "HTTP/1.1") {
                    respond(client, 400, "Bad Request", "{}")
                    return
                }
                val headers = lines.drop(1).mapNotNull { line ->
                    val index = line.indexOf(':')
                    if (index <= 0) null
                    else line.substring(0, index).trim().lowercase() to line.substring(index + 1).trim()
                }.toMap()
                val path = request[1].substringBefore('?')
                if (request[0] == "GET" && path == "/health") {
                    respond(client, 200, "OK", JSONObject().put("status", "online").toString())
                    return
                }
                val body = if (request[0] == "PUT") {
                    val length = headers["content-length"]?.toLongOrNull()
                    if (length == null || length !in 1..MAX_CHUNK_BYTES) {
                        respond(client, 413, "Payload Too Large", """{"error":"invalid_chunk_size"}""")
                        return
                    }
                    readBody(input, length.toInt())
                } else ByteArray(0)
                val timestamp = headers["x-nexor-timestamp"].orEmpty()
                val nonce = headers["x-nexor-nonce"].orEmpty()
                val signature = headers["x-nexor-signature"].orEmpty()
                val authenticated = StorageNodeRequestAuth.verify(
                    bearerToken, timestamp, nonce, request[0], path, body, signature
                )
                val now = System.currentTimeMillis()
                val nonceAccepted = if (!authenticated) false else synchronized(seenNonces) {
                    seenNonces.entries.removeIf { now - it.value > NONCE_TTL_MS }
                    if (seenNonces.size >= MAX_SEEN_NONCES) false
                    else seenNonces.putIfAbsent(nonce, now) == null
                }
                if (!authenticated || !nonceAccepted) {
                    respond(client, 401, "Unauthorized", """{"error":"unauthorized"}""")
                    return
                }
                if (request[0] == "GET" && path == "/v1/node") {
                    respond(client, 200, "OK", JSONObject()
                        .put("nodeId", nodeId)
                        .put("quotaBytes", quotaBytes)
                        .put("usedBytes", usedBytes())
                        .put("protocol", "nexor-storage-v1")
                        .toString())
                    return
                }
                val prefix = "/v1/chunks/"
                val id = path.removePrefix(prefix)
                if (!path.startsWith(prefix) || !id.matches(CHUNK_ID)) {
                    respond(client, 404, "Not Found", """{"error":"not_found"}""")
                    return
                }
                val target = File(directory, id)
                when (request[0]) {
                    "PUT" -> {
                        val length = body.size.toLong()
                        val bytes = body
                        if (sha256(bytes) != id) {
                            respond(client, 400, "Bad Request", """{"error":"chunk_id_must_match_sha256"}""")
                            return
                        }
                        synchronized(directory) {
                            val oldSize = if (target.isFile) target.length() else 0L
                            if (usedBytes() - oldSize + length > quotaBytes ||
                                directory.usableSpace < (length - oldSize).coerceAtLeast(0L)) {
                                respond(client, 507, "Insufficient Storage", """{"error":"quota_exceeded"}""")
                                return
                            }
                            val temp = File(directory, "." + id + ".tmp")
                            FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
                            commitTempFile(temp, target)
                        }
                        respond(client, 201, "Created", JSONObject()
                            .put("id", id).put("bytes", length)
                            .put("sha256", sha256(bytes)).toString())
                    }
                    "GET" -> {
                        if (!target.isFile) {
                            respond(client, 404, "Not Found", """{"error":"chunk_not_found"}""")
                            return
                        }
                        val bytes = try {
                            readChunk(id) ?: run {
                                respond(client, 404, "Not Found", """{"error":"chunk_not_found"}""")
                                return
                            }
                        } catch (_: Exception) {
                            respond(client, 500, "Internal Server Error", """{"error":"stored_chunk_integrity_failure"}""")
                            return
                        }
                        respondBytes(client, 200, "OK", bytes, "application/octet-stream")
                    }
                    "DELETE" -> {
                        val deleted = synchronized(directory) { target.delete() }
                        respond(client, if (deleted) 200 else 404, if (deleted) "OK" else "Not Found",
                            JSONObject().put("deleted", deleted).toString())
                    }
                    else -> respond(client, 405, "Method Not Allowed", """{"error":"method_not_allowed"}""")
                }
            } catch (_: Exception) {
                runCatching { respond(client, 400, "Bad Request", """{"error":"bad_request"}""") }
            }
        }
    }

    /** Store a coordinator-assigned opaque ciphertext block inside app-private storage. */
    fun storeChunk(id: String, bytes: ByteArray) {
        require(id.matches(CHUNK_ID) && bytes.isNotEmpty() && bytes.size.toLong() <= MAX_CHUNK_BYTES)
        require(sha256(bytes) == id) { "Ciphertext block hash mismatch" }
        synchronized(directory) {
            val target = File(directory, id)
            val oldSize = if (target.isFile) target.length() else 0L
            if (usedBytes() - oldSize + bytes.size > quotaBytes ||
                directory.usableSpace < (bytes.size - oldSize).coerceAtLeast(0L)) {
                throw IllegalStateException("Storage node quota exceeded")
            }
            val temp = File(directory, ".$id.tmp")
            FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
            commitTempFile(temp, target)
        }
    }

    /** Return a verified block to the coordinator; the coordinator never receives plaintext. */
    fun readChunk(id: String): ByteArray? {
        require(id.matches(CHUNK_ID))
        val target = File(directory, id)
        if (!target.isFile) return null
        val size = target.length()
        if (size !in 1..MAX_CHUNK_BYTES) throw IllegalStateException("Stored ciphertext block has an invalid size")
        val bytes = target.readBytes()
        if (sha256(bytes) != id) throw IllegalStateException("Stored ciphertext block failed integrity check")
        return bytes
    }

    fun deleteChunk(id: String): Boolean {
        require(id.matches(CHUNK_ID))
        return synchronized(directory) { File(directory, id).delete() }
    }

    fun storageUsedBytes(): Long = usedBytes()

    private fun commitTempFile(temp: File, target: File) {
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun usedBytes(): Long = directory.listFiles()
        ?.filter { it.isFile && !it.name.endsWith(".tmp") }
        ?.sumOf { it.length() } ?: 0L

    private fun readHeaders(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        var matched = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val value = input.read()
            if (value < 0) break
            out.write(value)
            matched = when {
                matched == 0 && value == 13 -> 1
                matched == 1 && value == 10 -> 2
                matched == 2 && value == 13 -> 3
                matched == 3 && value == 10 -> 4
                value == 13 -> 1
                else -> 0
            }
            if (matched == 4) return out.toByteArray()
        }
        throw IllegalArgumentException("Invalid HTTP headers")
    }

    private fun readBody(input: BufferedInputStream, length: Int): ByteArray {
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val count = input.read(bytes, offset, length - offset)
            if (count < 0) throw IllegalArgumentException("Truncated body")
            offset += count
        }
        return bytes
    }

    private fun respond(client: Socket, status: Int, reason: String, body: String) =
        respondBytes(client, status, reason, body.toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")

    private fun respondBytes(client: Socket, status: Int, reason: String, body: ByteArray, type: String) {
        val header = "HTTP/1.1 " + status + " " + reason +
            "\r\nContent-Type: " + type +
            "\r\nContent-Length: " + body.size +
            "\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
        client.getOutputStream().apply {
            write(header.toByteArray(Charsets.US_ASCII))
            write(body)
            flush()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    override fun close() {
        if (!closed) {
            closed = true
            runCatching { server.close() }
            workers.shutdownNow()
        }
    }

    companion object {
        const val DEFAULT_PORT = 39147
        private const val MAX_HEADER_BYTES = 8 * 1024
        private const val MAX_CHUNK_BYTES = 1024L * 1024L
        private const val MAX_SEEN_NONCES = 10_000
        private const val NONCE_TTL_MS = 120_000L
        private val CHUNK_ID = Regex("[a-f0-9]{64}")
    }
}
