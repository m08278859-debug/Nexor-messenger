package com.nexor.messenger

import java.nio.charset.StandardCharsets
import java.util.ArrayDeque

/**
 * Shared fail-closed limits for untrusted values crossing app/network boundaries.
 * Call sites must use these policies explicitly; defining a limit does not enforce it.
 */
object SecurityInputPolicy {
    const val MAX_ID_UTF8_BYTES = 128
    const val MAX_DISPLAY_TEXT_UTF8_BYTES = 4 * 1024
    const val MAX_CONTROL_FRAME_BYTES = 64 * 1024
    const val MAX_FILE_NAME_UTF8_BYTES = 255

    private val safeIdPattern = Regex("^[A-Za-z0-9._:@-]{1,128}$")

    fun isSafeIdentifier(value: String): Boolean =
        value.toByteArray(StandardCharsets.UTF_8).size <= MAX_ID_UTF8_BYTES &&
            safeIdPattern.matches(value)

    fun isBoundedUtf8(value: String, maxBytes: Int): Boolean {
        if (maxBytes < 0) return false
        return value.toByteArray(StandardCharsets.UTF_8).size <= maxBytes
    }

    fun isSafeFileName(value: String): Boolean {
        if (!isBoundedUtf8(value, MAX_FILE_NAME_UTF8_BYTES)) return false
        if (value.isBlank() || value == "." || value == "..") return false
        if (value.any { it == '/' || it == '\\' || it.code < 0x20 || it.code == 0x7f }) return false
        return value.none { it in "<>:\"|?*" }
    }

    fun isBoundedFrame(bytes: ByteArray): Boolean =
        bytes.isNotEmpty() && bytes.size <= MAX_CONTROL_FRAME_BYTES
}

/**
 * In-memory sliding-window limiter.
 *
 * - Per-subject request count is bounded.
 * - The number of tracked subjects is bounded to prevent memory exhaustion.
 * - New subjects are denied while the table is full; callers should not silently bypass it.
 * - Use a monotonic clock (SystemClock.elapsedRealtime on Android), not wall-clock time.
 *
 * This limiter is process-local and resets on process death. It is not a replacement for
 * server-side limits or persistent abuse controls.
 */
class SecuritySlidingWindowRateLimiter(
    private val maxRequests: Int,
    private val windowMillis: Long,
    private val maxTrackedSubjects: Int
) {
    private data class Window(
        val timestamps: ArrayDeque<Long> = ArrayDeque(),
        var lastObservedTime: Long = Long.MIN_VALUE
    )

    private val windows = LinkedHashMap<String, Window>()

    init {
        require(maxRequests > 0)
        require(windowMillis > 0)
        require(maxTrackedSubjects > 0)
    }

    @Synchronized
    fun allow(subject: String, nowMillis: Long): Boolean {
        if (!SecurityInputPolicy.isSafeIdentifier(subject) || nowMillis < 0) return false

        val existing = windows[subject]
        if (existing == null) {
            pruneExpired(nowMillis)
            if (windows.size >= maxTrackedSubjects) return false
        }

        val state = existing ?: Window().also { windows[subject] = it }
        if (nowMillis < state.lastObservedTime) return false
        state.lastObservedTime = nowMillis

        val cutoff = if (nowMillis >= windowMillis) nowMillis - windowMillis else 0L
        while (state.timestamps.isNotEmpty() && state.timestamps.first() <= cutoff) {
            state.timestamps.removeFirst()
        }
        if (state.timestamps.size >= maxRequests) return false
        state.timestamps.addLast(nowMillis)
        return true
    }

    @Synchronized
    fun trackedSubjectCount(): Int = windows.size

    @Synchronized
    private fun pruneExpired(nowMillis: Long) {
        val cutoff = if (nowMillis >= windowMillis) nowMillis - windowMillis else 0L
        val iterator = windows.entries.iterator()
        while (iterator.hasNext()) {
            val state = iterator.next().value
            while (state.timestamps.isNotEmpty() && state.timestamps.first() <= cutoff) {
                state.timestamps.removeFirst()
            }
            if (state.timestamps.isEmpty()) iterator.remove()
        }
    }
}
