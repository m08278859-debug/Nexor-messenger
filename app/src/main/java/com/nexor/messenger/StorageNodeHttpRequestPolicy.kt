package com.nexor.messenger

/**
 * Strict HTTP/1.1 subset for the local storage node.
 * Rejects ambiguous request targets, duplicate headers and request-body framing
 * that could be interpreted differently by intermediaries and the node.
 */
internal object StorageNodeHttpRequestPolicy {
    data class RequestLine(val method: String, val path: String)

    private val requestTarget = Regex("^/(health|v1/node|v1/chunks/[a-f0-9]{64})$")
    private val headerName = Regex("^[A-Za-z0-9-]{1,64}$")
    private val contentLengthPattern = Regex("^(0|[1-9][0-9]{0,9})$")

    fun parseRequestLine(line: String): RequestLine? {
        val parts = line.split(' ')
        if (parts.size != 3 || parts.any { it.isEmpty() }) return null
        val method = parts[0]
        if (method !in setOf("GET", "PUT", "DELETE")) return null
        if (parts[2] != "HTTP/1.1" || !requestTarget.matches(parts[1])) return null
        if ((method == "PUT" || method == "DELETE") && !parts[1].startsWith("/v1/chunks/")) return null
        return RequestLine(method, parts[1])
    }

    fun parseHeaders(lines: List<String>): Map<String, String>? {
        val parsed = LinkedHashMap<String, String>()
        for (line in lines) {
            if (line.isEmpty() || line.startsWith(' ') || line.startsWith('\t')) return null
            val separator = line.indexOf(':')
            if (separator <= 0) return null
            val name = line.substring(0, separator)
            if (!headerName.matches(name)) return null
            val key = name.lowercase(java.util.Locale.ROOT)
            if (key in parsed) return null
            val value = line.substring(separator + 1).trim()
            if (value.any { it.code < 0x20 && it != '\t' || it.code == 0x7f }) return null
            parsed[key] = value
        }
        if ("transfer-encoding" in parsed || "content-encoding" in parsed || "expect" in parsed) return null
        return parsed
    }

    /** Returns the exact body length, or null for unsupported/ambiguous framing. */
    fun contentLength(method: String, path: String, headers: Map<String, String>): Long? {
        // Keep this policy safe even when callers pass a map that did not come
        // through parseHeaders (for example, tests or future internal callers).
        if ("transfer-encoding" in headers || "content-encoding" in headers || "expect" in headers) return null
        if (method == "PUT") {
            if (!path.startsWith("/v1/chunks/")) return null
            val raw = headers["content-length"] ?: return null
            if (!contentLengthPattern.matches(raw)) return null
            val length = raw.toLongOrNull() ?: return null
            return length.takeIf { it in 1..MAX_CHUNK_BYTES }
        }
        val raw = headers["content-length"] ?: return 0L
        if (raw != "0") return null
        return 0L
    }

    private const val MAX_CHUNK_BYTES = 1024L * 1024L
}
