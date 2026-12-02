package com.wisprflow.core.net

import com.wisprflow.core.cleanup.CleanupMode
import com.wisprflow.core.data.SecretStore
import com.wisprflow.core.data.Settings
import com.wisprflow.core.data.SettingsRepository
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Client for the Modal backend in /backend (`/transcribe`, `/cleanup`, `/health`). */
class CloudApi(
    http: OkHttpClient,
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
) {
    private val http = http.newBuilder()
        .callTimeout(60, TimeUnit.SECONDS) // covers a cold start on Modal
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class Transcript(val text: String, val language: String? = null, val duration: Double? = null)

    @Serializable
    private data class CleanupRequest(
        val text: String,
        val mode: String,
        @SerialName("target_language") val targetLanguage: String? = null,
    )

    @Serializable
    private data class CleanupResponse(val text: String)

    fun isConfigured(s: Settings): Boolean =
        s.cloudEnabled && s.cloudBaseUrl.isNotBlank() && secrets.has(SecretStore.Key.CLOUD_TOKEN)

    suspend fun transcribe(wav: ByteArray, language: String?): Transcript {
        val s = settings.current()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "audio.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .apply { if (!language.isNullOrBlank() && language != "auto") addFormDataPart("language", language) }
            .build()
        val req = request(s, "/transcribe").post(body).build()
        return json.decodeFromString(Transcript.serializer(), call(req))
    }

    suspend fun cleanup(text: String, mode: CleanupMode, target: String): String {
        val s = settings.current()
        val payload = json.encodeToString(
            CleanupRequest.serializer(),
            CleanupRequest(text, mode.name.lowercase(), target.takeIf { mode == CleanupMode.TRANSLATE }),
        )
        val req = request(s, "/cleanup").post(payload.toRequestBody(JSON)).build()
        return json.decodeFromString(CleanupResponse.serializer(), call(req)).text
    }

    /** Returns the server's health string; throws on failure. Used by the settings "Test" button. */
    suspend fun health(baseUrl: String, token: String): String {
        val req = Request.Builder().url(baseUrl.trimEnd('/') + "/health")
            .header("Authorization", "Bearer $token").get().build()
        return call(req)
    }

    private fun request(s: Settings, path: String): Request.Builder {
        val token = secrets.get(SecretStore.Key.CLOUD_TOKEN)
            ?: throw IllegalStateException("Cloud token not set")
        require(s.cloudBaseUrl.startsWith("https://")) { "Cloud URL must start with https://" }
        return Request.Builder().url(s.cloudBaseUrl.trimEnd('/') + path)
            .header("Authorization", "Bearer $token")
    }

    private suspend fun call(req: Request): String =
        http.newCall(req).await().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) throw HttpException(resp.code, "Cloud error ${resp.code}: ${text.take(200)}")
            text
        }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
