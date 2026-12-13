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
    private val keyStore = VodozemacKeyStore(context.applicationContext)

    fun engineVersion(): JSONObject = JSONObject(VodozemacNative.nativeVersion())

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
