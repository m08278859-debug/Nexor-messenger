package com.nexor.messenger

import android.content.Context
import java.security.MessageDigest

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

    private fun conversationKey(conversationId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(conversationId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "conversation_$digest"
    }

    private fun storageKey(sessionId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(sessionId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "session_$digest"
    }

    private companion object {
        const val PREFS_NAME = "nexor_vodozemac_sessions_v1"
    }
}
