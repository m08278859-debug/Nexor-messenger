package com.nexor.messenger

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Server-verified owner sign-in. No password or verifier is embedded in the APK.
 * The short-lived token is held only in memory for this app process.
 */
class AdminCredentialStore {
    private val http = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
    @Volatile private var sessionToken: String? = null

    fun login(password: CharArray): Boolean {
        require(password.size >= 12) { "Password must contain at least 12 characters." }
        val value = String(password)
        password.fill(0.toChar())
        val payload = JSONObject().put("password", value).toString()
        val request = Request.Builder()
            .url("${BASE_URL}/v1/admin/auth/login")
            .post(payload.toRequestBody(JSON_TYPE))
            .header("Accept", "application/json")
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (!response.isSuccessful || json?.optBoolean("authenticated") != true) {
                val reason = when (json?.optString("error")) {
                    "ADMIN_AUTH_NOT_CONFIGURED" -> "Серверная авторизация владельца ещё не настроена."
                    "ADMIN_LOGIN_RATE_LIMITED" -> "Слишком много попыток. Попробуй позже."
                    else -> "Неверный пароль администратора."
                }
                throw IllegalStateException(reason)
            }
            sessionToken = json.getString("token")
            return true
        }
    }

    fun clearSession() { sessionToken = null }

    companion object {
        private const val BASE_URL = NexterDirectoryClient.BASE_URL
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
