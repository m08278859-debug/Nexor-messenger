package com.nexor.messenger

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class DirectoryProfile(
    val nexterId: String,
    val nickname: String,
    val identityBundle: String,
    val createdAt: String,
    val updatedAt: String
)

class NexterDirectoryClient(
    private val baseUrl: String = BASE_URL
) {
    private val http = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun createChallenge(nexterId: String): Pair<String, String> {
        val response = post("/v1/directory/challenge", JSONObject().put("nexterId", nexterId))
        return response.getString("challengeId") to response.getString("challenge")
    }

    fun register(
        profile: UserProfile,
        bundle: ContactIdentityBundle,
        ownerPublicKey: String,
        challengeId: String,
        signature: String
    ): Boolean {
        require(bundle.nexorId == profile.userId)
        val response = post(
            "/v1/directory/register",
            JSONObject()
                .put("nexterId", profile.userId)
                .put("nickname", profile.nickname)
                .put("identityBundle", bundle.encode())
                .put("ownerPublicKey", ownerPublicKey)
                .put("challengeId", challengeId)
                .put("signature", signature)
        )
        return response.optBoolean("updated", false)
    }

    fun lookup(nexterId: String): DirectoryProfile? {
        val safeId = URLEncoder.encode(nexterId.trim(), Charsets.UTF_8.name())
        val request = Request.Builder()
            .url("$baseUrl/v1/directory/profile/$safeId")
            .get()
            .header("Accept", "application/json")
            .build()
        http.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException(errorMessage(body, response.code))
            val json = JSONObject(body)
            return DirectoryProfile(
                nexterId = json.getString("nexterId"),
                nickname = json.getString("nickname"),
                identityBundle = json.getString("identityBundle"),
                createdAt = json.optString("createdAt"),
                updatedAt = json.optString("updatedAt")
            )
        }
    }

    private fun post(path: String, payload: JSONObject): JSONObject {
        val request = Request.Builder()
            .url("$baseUrl$path")
            .post(payload.toString().toRequestBody(jsonType))
            .header("Accept", "application/json")
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException(errorMessage(body, response.code))
            return JSONObject(body)
        }
    }

    private fun errorMessage(body: String, status: Int): String {
        val parsed = runCatching { JSONObject(body) }.getOrNull()
        return when (parsed?.optString("error")) {
            "ID_ALREADY_CLAIMED" -> "Этот Nexter ID уже привязан к другому ключу устройства."
            "INVALID_PROOF" -> "Сервер не подтвердил владение профилем. Повтори регистрацию."
            "DIRECTORY_STORAGE_UNAVAILABLE", "DIRECTORY_STORAGE_NOT_CONFIGURED" -> "Каталог пока не имеет подключённого постоянного хранилища. Регистрация станет доступна после настройки хранилища."
            "RATE_LIMITED" -> "Слишком много запросов. Попробуй немного позже."
            else -> parsed?.optString("message")?.takeIf { it.isNotBlank() }
                ?: "Ошибка каталога (HTTP $status)."
        }
    }

    companion object {
        const val BASE_URL = "https://nexor-signaling-production-11ee73a2.up.railway.app"
    }
}
