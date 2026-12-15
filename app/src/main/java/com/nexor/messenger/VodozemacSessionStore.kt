package com.nexor.messenger

import android.content.Context
import java.security.MessageDigest
import org.json.JSONObject

/**
 * Persists only vodozemac-encrypted session pickles. The pickle key is separately
 * wrapped by Android Keystore in VodozemacKeyStore.
 */
class VodozemacSessionStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun save(sessionId: String, encryptedPickle: String) {
        require(sessionId.isNotBlank())
        require(encryptedPickle.isNotBlank())
        check(preferences.edit().putString(storageKey(sessionId), encryptedPickle).commit()) {
            "Unable to persist encrypted Olm session"
        }
    }

    @Synchronized
    fun load(sessionId: String): String? {
        require(sessionId.isNotBlank())
        return preferences.getString(storageKey(sessionId), null)
    }

    @Synchronized
    fun remove(sessionId: String): Boolean {
        require(sessionId.isNotBlank())
        return preferences.edit().remove(storageKey(sessionId)).commit()
    }



    data class PendingHandshake(val sessionId: String, val frame: String)

    @Synchronized
    fun savePendingHandshake(conversationId: String, sessionId: String, frame: String) {
        require(conversationId.isNotBlank() && conversationId.toByteArray(Charsets.UTF_8).size <= 256)
        require(sessionId.isNotBlank() && sessionId.toByteArray(Charsets.UTF_8).size <= 256)
        require(frame.isNotBlank() && frame.toByteArray(Charsets.UTF_8).size <= MAX_PENDING_FRAME_BYTES)
        val record = JSONObject().put("sessionId", sessionId).put("frame", frame).toString()
        check(preferences.edit()
            .putString(conversationKey(conversationId), sessionId)
            .putString(pendingHandshakeKey(conversationId), record)
            .commit()) { "Unable to persist pending Olm handshake" }
    }

    @Synchronized
    fun loadPendingHandshake(conversationId: String): PendingHandshake? {
        require(conversationId.isNotBlank() && conversationId.toByteArray(Charsets.UTF_8).size <= 256)
        val encoded = preferences.getString(pendingHandshakeKey(conversationId), null) ?: return null
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_PENDING_RECORD_BYTES) {
            "Saved Olm handshake record exceeds the safety limit; the record was preserved."
        }
        return try {
            val value = JSONObject(encoded)
            val sessionId = value.getString("sessionId")
            val frame = value.getString("frame")
            require(sessionId.isNotBlank() && sessionId.toByteArray(Charsets.UTF_8).size <= 256)
            require(frame.isNotBlank() && frame.toByteArray(Charsets.UTF_8).size <= MAX_PENDING_FRAME_BYTES)
            PendingHandshake(sessionId, frame)
        } catch (error: Exception) {
            throw IllegalStateException(
                "Saved Olm handshake record is damaged or invalid; it was not silently discarded.",
                error
            )
        }
    }

    @Synchronized
    fun clearPendingHandshake(conversationId: String) {
        preferences.edit().remove(pendingHandshakeKey(conversationId)).commit()
    }

    private fun pendingHandshakeKey(conversationId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(conversationId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "pending_handshake_$digest"
    }

    @Synchronized
    fun bindConversationSession(conversationId: String, sessionId: String) {
        require(conversationId.isNotBlank() && sessionId.isNotBlank())
        check(preferences.edit().putString(conversationKey(conversationId), sessionId).commit()) {
            "Unable to bind Olm session to conversation"
        }
    }

    @Synchronized
    fun loadConversationSession(conversationId: String): String? {
        require(conversationId.isNotBlank())
        return preferences.getString(conversationKey(conversationId), null)
    }

    @Synchronized
    fun loadConversationPeerIdentity(conversationId: String): String? {
        require(conversationId.isNotBlank())
        return preferences.getString(peerIdentityKey(conversationId), null)
    }

    @Synchronized
    fun bindConversationPeerIdentity(conversationId: String, fingerprint: String) {
        require(conversationId.isNotBlank())
        require(fingerprint.matches(Regex("[0-9a-f]{64}"))) { "Invalid peer identity fingerprint" }
        val key = peerIdentityKey(conversationId)
        val existing = preferences.getString(key, null)
        require(existing == null || PeerSessionIdentity.matches(existing, fingerprint)) {
            "The saved Olm session belongs to a different verified contact identity. Reset the session explicitly before reconnecting."
        }
        check(preferences.edit().putString(key, fingerprint).commit()) {
            "Unable to persist the Olm peer identity binding"
        }
    }

    /**
     * Explicitly discards only the conversation's ratchet pointers and old session
     * pickle after the user has independently re-verified a changed contact key.
     * Encrypted chat history is not touched.
     */
    @Synchronized
    fun resetConversationForVerifiedPeerChange(conversationId: String, newFingerprint: String) {
        require(conversationId.isNotBlank())
        require(newFingerprint.matches(Regex("[0-9a-f]{64}"))) { "Invalid peer identity fingerprint" }
        val oldSessionId = preferences.getString(conversationKey(conversationId), null)
        val pendingId = preferences.getString(pendingHandshakeKey(conversationId), null)?.let {
            runCatching { JSONObject(it).getString("sessionId") }.getOrNull()
        }
        val editor = preferences.edit()
            .remove(conversationKey(conversationId))
            .remove(pendingHandshakeKey(conversationId))
            .putString(peerIdentityKey(conversationId), newFingerprint)
        oldSessionId?.let { editor.remove(storageKey(it)) }
        pendingId?.let { editor.remove(storageKey(it)) }
        check(editor.commit()) { "Unable to reset the old Olm session" }
    }

    private fun conversationKey(conversationId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(conversationId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "conversation_$digest"
    }

    private fun peerIdentityKey(conversationId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(conversationId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "peer_identity_$digest"
    }

    private fun storageKey(sessionId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(sessionId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "session_$digest"
    }

    private companion object {
        const val PREFS_NAME = "nexor_vodozemac_sessions_v1"
        const val MAX_PENDING_FRAME_BYTES = 192 * 1024
        const val MAX_PENDING_RECORD_BYTES = 193 * 1024
    }
}
