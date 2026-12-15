package com.nexor.messenger

import android.content.Context
import java.security.MessageDigest

/**
 * Persists message IDs already accepted for a conversation.
 * Stores identifiers only, never message text, ciphertext or cryptographic keys.
 * Call on a background dispatcher because SharedPreferences disk writes may block.
 */
interface MessageReplayGuard {
    fun contains(conversationId: String, messageId: String): Boolean
    fun remember(conversationId: String, messageId: String)

    /**
     * Persists the local message copy and replay marker as one serialized acceptance step.
     * Implementations should override this to make the check/commit atomic across instances.
     */
    fun persistIfNew(conversationId: String, messageId: String, persist: () -> Unit): Boolean {
        if (contains(conversationId, messageId)) return false
        persist()
        remember(conversationId, messageId)
        return true
    }
}

class SharedPreferencesMessageReplayGuard(context: Context) : MessageReplayGuard {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME, Context.MODE_PRIVATE
    )

    override fun contains(conversationId: String, messageId: String): Boolean =
        synchronized(PROCESS_LOCK) {
            validateMessageId(messageId)
            preferences.getStringSet(key(conversationId), emptySet()).orEmpty().contains(messageId)
        }

    override fun remember(conversationId: String, messageId: String) {
        synchronized(PROCESS_LOCK) { commitMessageId(conversationId, messageId) }
    }

    /**
     * Serializes duplicate-check, durable local persistence and replay-marker commit
     * across every guard instance in this process. If persistence throws, no marker is
     * written and the sender may safely retry. If marker commit fails, fail closed.
     */
    override fun persistIfNew(
        conversationId: String,
        messageId: String,
        persist: () -> Unit
    ): Boolean = synchronized(PROCESS_LOCK) {
        validateMessageId(messageId)
        val storageKey = key(conversationId)
        val current = preferences.getStringSet(storageKey, emptySet()).orEmpty()
        if (messageId in current) return@synchronized false
        persist()
        commitMessageId(conversationId, messageId)
        true
    }

    private fun commitMessageId(conversationId: String, messageId: String) {
        validateMessageId(messageId)
        val storageKey = key(conversationId)
        val updated = preferences.getStringSet(storageKey, emptySet()).orEmpty().toMutableSet()
        if (messageId in updated) return
        // Fail closed rather than clearing old IDs and allowing an old envelope to replay.
        check(updated.size < MAX_IDS_PER_CONVERSATION) {
            "Replay-protection capacity reached; refusing additional messages"
        }
        updated.add(messageId)
        check(preferences.edit().putStringSet(storageKey, updated).commit()) {
            "Could not persist replay-protection state"
        }
    }

    private fun validateMessageId(messageId: String) {
        require(messageId.isNotBlank() && messageId.length <= MAX_MESSAGE_ID_LENGTH) {
            "Invalid message ID"
        }
    }

    private fun key(conversationId: String): String {
        require(conversationId.isNotBlank())
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(conversationId.toByteArray(Charsets.UTF_8))
        return "conversation_" + digest.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val PREFS_NAME = "nexor_message_replay_guard_v1"
        const val MAX_IDS_PER_CONVERSATION = 20_000
        const val MAX_MESSAGE_ID_LENGTH = 128
        val PROCESS_LOCK = Any()
    }
}
