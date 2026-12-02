package com.wisprflow.core.cleanup

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.models.beta.messages.BetaFallbacksParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import com.wisprflow.core.data.ByokProvider
import com.wisprflow.core.net.CloudApi
import com.wisprflow.core.net.HttpException
import com.wisprflow.core.net.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Tier 2: the Modal `/cleanup` endpoint (prompts live on the server). */
class ModalCleaner(private val api: CloudApi) : LlmBackend {
    override val name: String = "cloud"
    override suspend fun rewrite(text: String, mode: CleanupMode, targetLanguage: String): String =
        api.cleanup(text, mode, targetLanguage)
}

/** Tier 3: the user's own key for an OpenAI-compatible API (Groq, OpenAI, Gemini). */
class OpenAiCompatibleCleaner(
    private val http: OkHttpClient,
    private val provider: ByokProvider,
    private val model: String,
    private val apiKey: String,
) : LlmBackend {
    override val name: String = "byok-${provider.name.lowercase()}"
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun rewrite(text: String, mode: CleanupMode, targetLanguage: String): String {
        val body = buildJsonObject {
            put("model", model)
            put("temperature", 0)
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", Prompts.system(mode, targetLanguage)) }
                addJsonObject { put("role", "user"); put("content", text) }
            }
        }.toString()
        val req = Request.Builder()
            .url(provider.baseUrl!!.trimEnd('/') + "/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        return http.newCall(req).await().use { resp ->
            val raw = resp.body.string()
            if (!resp.isSuccessful) throw HttpException(resp.code, "${provider.label} error ${resp.code}: ${raw.take(200)}")
            json.parseToJsonElement(raw).jsonObject["choices"]!!.jsonArray[0]
                .jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        }
    }
}

/** Tier 3: the user's own Anthropic key, via the official Anthropic Java SDK. */
class AnthropicCleaner(private val model: String, apiKey: String) : LlmBackend {
    override val name: String = "byok-anthropic"

    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .maxRetries(1)
        .build()

    override suspend fun rewrite(text: String, mode: CleanupMode, targetLanguage: String): String {
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(16000L)
            .system(Prompts.system(mode, targetLanguage))
            .addUserMessage(text)
            .apply {
                // Cleanup is a light task: low effort keeps it fast and cheap.
                if (model in EFFORT_MODELS || model.startsWith("claude-fable-")) {
                    outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
                }
                // Server-side refusal fallbacks: a declined request is retried on a fallback model.
                if (model in FALLBACK_MODELS) {
                    addBeta("server-side-fallback-2026-07-01")
                    fallbacks(BetaFallbacksParam.ofDefault())
                }
            }
            .build()
        val msg = runInterruptible(Dispatchers.IO) { client.beta().messages().create(params) }
        if (msg.stopReason().orElse(null) == BetaStopReason.REFUSAL) {
            throw IllegalStateException("Claude declined to rewrite this text")
        }
        return msg.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
    }

    fun close() = client.close()

    private companion object {
        val EFFORT_MODELS = setOf("claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5", "claude-sonnet-5", "claude-haiku-5-5")
        val FALLBACK_MODELS = setOf("claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5", "claude-fable-5-2", "claude-fable-5-1")
    }
}
