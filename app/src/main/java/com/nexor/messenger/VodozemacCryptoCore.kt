package com.nexor.messenger

import org.json.JSONObject

/**
 * Kotlin facade for the experimental vodozemac JNI module.
 *
 * Not yet connected to P2PMessageSession or the chat UI. The active message
 * transport remains on the existing HPKE prototype until contact-key exchange,
 * replay handling, and two-device migration are completed and tested.
 */
class VodozemacCryptoCore(context: android.content.Context) {
    private companion object {
        const val ACCOUNT_PREFS = "nexor_vodozemac_account_v1"
        const val ACCOUNT_RECORD = "encrypted_account_record"
    }

    private val appContext = context.applicationContext
    private val keyStore = VodozemacKeyStore(appContext)
    private val sessionStore = VodozemacSessionStore(appContext)
    private val contextPreferences = appContext.getSharedPreferences(
        ACCOUNT_PREFS,
        android.content.Context.MODE_PRIVATE
    )

    fun engineVersion(): JSONObject = JSONObject(VodozemacNative.nativeVersion())

    @Synchronized
    fun loadOrCreateAccount(): JSONObject {
        val stored = contextPreferences.getString(ACCOUNT_RECORD, null)
        if (stored != null) return JSONObject(stored)

        val created = invoke("create_account", JSONObject())
        check(contextPreferences.edit().putString(ACCOUNT_RECORD, created.toString()).commit()) {
            "Unable to persist the encrypted vodozemac account"
        }
        return created
    }

    fun localPublicBundle(): JSONObject =
        loadOrCreateAccount().getJSONObject("public_bundle")

    @Synchronized
    fun startOutboundSession(
        recipientBundle: JSONObject,
        firstMessage: String
    ): JSONObject {
        val account = loadOrCreateAccount()
        val request = JSONObject()
            .put("account_pickle", account.getString("encrypted_pickle"))
            .put("recipient_curve25519_identity_key", recipientBundle.getString("curve25519_identity_key"))
            .put("recipient_ed25519_signing_key", recipientBundle.getString("ed25519_signing_key"))
            .put("recipient_one_time_key_id", recipientBundle.getString("one_time_key_id"))
            .put("recipient_one_time_key", recipientBundle.getString("one_time_curve25519_key"))
            .put("recipient_one_time_key_signature", recipientBundle.getString("one_time_key_signature"))
            .put("plaintext", firstMessage)

        val result = invoke("start_outbound_session", request)
        sessionStore.save(
            result.getString("session_id"),
            result.getString("encrypted_session_pickle")
        )
        return result
    }

    @Synchronized
    fun acceptFirstMessage(
        senderIdentityKey: String,
        encodedMessage: JSONObject
    ): JSONObject {
        val account = loadOrCreateAccount()
        val request = JSONObject()
            .put("account_pickle", account.getString("encrypted_pickle"))
            .put("sender_curve25519_identity_key", senderIdentityKey)
            .put("message", encodedMessage)

        val result = invoke("accept_first_message", request)
        val plaintextArray = result.getJSONArray("plaintext")
        val plaintextBytes = ByteArray(plaintextArray.length()) { index ->
            plaintextArray.getInt(index).toByte()
        }
        result.put("plaintext_utf8", String(plaintextBytes, Charsets.UTF_8))
        account.put("encrypted_pickle", result.getString("encrypted_account_pickle"))
        check(contextPreferences.edit().putString(ACCOUNT_RECORD, account.toString()).commit()) {
            "Unable to persist updated encrypted Olm account"
        }
        sessionStore.save(
            result.getString("session_id"),
            result.getString("encrypted_session_pickle")
        )
        return result
    }

    @Synchronized
    fun encryptMessage(sessionId: String, plaintext: String): JSONObject {
        val session = requireNotNull(sessionStore.load(sessionId)) {
            "Olm session does not exist on this device"
        }
        val result = invoke(
            "encrypt_message",
            JSONObject().put("session_pickle", session).put("plaintext", plaintext)
        )
        sessionStore.save(sessionId, result.getString("encrypted_session_pickle"))
        return result.getJSONObject("message")
    }

    @Synchronized
    fun decryptMessage(sessionId: String, encodedMessage: JSONObject): String {
        val session = requireNotNull(sessionStore.load(sessionId)) {
            "Olm session does not exist on this device"
        }
        val result = invoke(
            "decrypt_message",
            JSONObject()
                .put("session_pickle", session)
                .put("message", encodedMessage)
        )
        sessionStore.save(sessionId, result.getString("encrypted_session_pickle"))
        return result.getString("plaintext_utf8")
    }

    private fun invoke(operation: String, request: JSONObject): JSONObject {
        val response = JSONObject(
            VodozemacNative.nativeInvoke(
                operation,
                request.toString(),
                keyStore.loadOrCreatePickleKey()
            )
        )
        check(response.optBoolean("ok")) {
            response.optString("error", "Vodozemac operation failed")
        }
        return response.getJSONObject("data")
    }
}
