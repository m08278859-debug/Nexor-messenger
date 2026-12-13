package com.nexor.messenger

import org.json.JSONObject

/**
 * Kotlin facade for the experimental vodozemac JNI module.
 *
 * This facade is intentionally not wired into P2PMessageSession yet. Chat
 * migration must first extend trusted-contact bundles and implement a safe
 * session lifecycle; the existing HPKE path remains active until then.
 */
class VodozemacCryptoCore(context: android.content.Context) {
    private companion object {
        const val ACCOUNT_PREFS = "nexor_vodozemac_account_v1"
        const val ACCOUNT_RECORD = "encrypted_account_record"
    }
    private val keyStore = VodozemacKeyStore(context.applicationContext)

    fun engineVersion(): JSONObject = JSONObject(VodozemacNative.nativeVersion())

    @Synchronized
    fun loadOrCreateAccount(): JSONObject {
        val preferences = contextPreferences
        val stored = preferences.getString(ACCOUNT_RECORD, null)
        if (stored != null) return JSONObject(stored)

        val created = invoke("create_account", JSONObject())
        check(preferences.edit().putString(ACCOUNT_RECORD, created.toString()).commit()) {
            "Unable to persist the encrypted vodozemac account"
        }
        return created
    }

    private val contextPreferences = context.applicationContext.getSharedPreferences(
        ACCOUNT_PREFS,
        android.content.Context.MODE_PRIVATE
    )

    fun createAccount(): JSONObject = invoke("create_account", JSONObject())

    fun invoke(operation: String, request: JSONObject): JSONObject {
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
