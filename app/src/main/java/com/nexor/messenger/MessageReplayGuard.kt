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
}

class SharedPreferencesMessageReplayGuard(context: Context) : MessageReplayGuard {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME, Context.MODE_PRIVATE
    )

    @Synchronized
    override fun contains(conversationId: String, messageId: String): Boolean =
        preferences.getStringSet(key(conversationId), emptySet()).orEmpty().contains(messageId)

    @Synchronized
    override fun remember(conversationId: String, messageId: String) {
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

    private fun key(conversationId: String): String {
        require(conversationId.isNotBlank())
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(conversationId.toByteArray(Charsets.UTF_8))
        return "conversation_" + digest.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val PREFS_NAME = "nexor_message_replay_guard_v1"
        const val MAX_IDS_PER_CONVERSATION = 20_000
    }
}
