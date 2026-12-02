package com.wisprflow.core.cleanup

import android.util.Log
import com.wisprflow.core.data.ByokProvider
import com.wisprflow.core.data.RoutingPolicy
import com.wisprflow.core.data.SecretStore
import com.wisprflow.core.data.Settings
import com.wisprflow.core.net.CloudApi
import com.wisprflow.core.net.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient

data class CleanupResult(
    /** Text to insert. */
    val text: String,
    /** Rules-only version (what "Undo cleanup" falls back to before raw). */
    val ruleText: String,
    /** Which tier produced [text]: "rules", "local-llm id", "cloud", "byok-…". */
    val engine: String,
    /** Set when the requested mode couldn't be honoured, e.g. no LLM available. */
    val note: String? = null,
)

/**
 * rules -> local LLM (if enabled and the phone can run it) -> Modal -> BYOK.
 * Every LLM answer passes a guardrail (length budget, no preambles); a timeout, error or
 * rejected answer moves on to the next tier, ending at the rule-cleaned text.
 */
class CleanupPipeline(
    private val rules: RuleCleaner,
    private val localLlm: LocalLlm,
    private val cloud: CloudApi,
    private val secrets: SecretStore,
    private val http: OkHttpClient,
    private val network: NetworkMonitor,
) {
    private var anthropic: Pair<String, AnthropicCleaner>? = null

    suspend fun clean(raw: String, s: Settings): CleanupResult {
        val vocab = Vocabulary.apply(raw, s.replacements)
        val ruleText = rules.clean(vocab, s.spokenCommands)
        val mode = s.cleanupMode
        if (ruleText.isBlank()) return CleanupResult(ruleText, ruleText, "rules")

        // Very short clean-mode dictations ("ok thanks") don't benefit from an LLM.
        val wordCount = ruleText.split(Regex("\\s+")).size
        if (mode == CleanupMode.CLEAN && wordCount <= 3) return CleanupResult(ruleText, ruleText, "rules")

        for ((backend, timeoutMs) in backends(s)) {
            try {
                val out = withTimeout(timeoutMs) { backend.rewrite(ruleText, mode, s.translateTarget) }
                val cleaned = Guardrail.sanitize(out)
                if (Guardrail.accept(ruleText, cleaned, mode)) {
                    return CleanupResult(Vocabulary.apply(cleaned, s.replacements), ruleText, backend.name)
                }
                Log.w(TAG, "${backend.name} output rejected by guardrail")
            } catch (e: CancellationException) {
                if (e is kotlinx.coroutines.TimeoutCancellationException) {
                    Log.w(TAG, "${backend.name} timed out after $timeoutMs ms")
                } else throw e
            } catch (e: Exception) {
                Log.w(TAG, "${backend.name} failed: ${e.message}")
            }
        }

        return when (mode) {
            CleanupMode.CLEAN -> CleanupResult(ruleText, ruleText, "rules")
            CleanupMode.BULLETS -> CleanupResult(rules.bullets(ruleText), ruleText, "rules")
            else -> CleanupResult(ruleText, ruleText, "rules", note = "${mode.label} needs AI cleanup — inserted clean text")
        }
    }

    private fun backends(s: Settings): List<Pair<LlmBackend, Long>> = buildList {
        if (localLlm.isUsable(s)) add(localLlm.backend(s.llmModelId) to LOCAL_TIMEOUT_MS)
        val online = network.isOnline()
        if (online && s.cloudCleanupEnabled && s.routingPolicy != RoutingPolicy.LOCAL_ONLY && cloud.isConfigured(s)) {
            add(ModalCleaner(cloud) to CLOUD_TIMEOUT_MS)
        }
        if (online && s.byokProvider != ByokProvider.NONE && s.routingPolicy != RoutingPolicy.LOCAL_ONLY) {
            secrets.get(SecretStore.Key.BYOK_KEY)?.takeIf { it.isNotBlank() }?.let { key ->
                val b = when (s.byokProvider) {
                    ByokProvider.ANTHROPIC -> anthropicFor(key, s.effectiveByokModel)
                    else -> OpenAiCompatibleCleaner(http, s.byokProvider, s.effectiveByokModel, key)
                }
                add(b to BYOK_TIMEOUT_MS)
            }
        }
    }

    @Synchronized
    private fun anthropicFor(key: String, model: String): AnthropicCleaner {
        val id = "$model:${key.hashCode()}"
        anthropic?.takeIf { it.first == id }?.let { return it.second }
        anthropic?.second?.close()
        return AnthropicCleaner(model, key).also { anthropic = id to it }
    }

    private companion object {
        const val TAG = "CleanupPipeline"
        const val LOCAL_TIMEOUT_MS = 8_000L
        const val CLOUD_TIMEOUT_MS = 10_000L
        const val BYOK_TIMEOUT_MS = 15_000L
    }
}

object Guardrail {
    private val PREAMBLE = Regex(
        "^(?:sure[,!.]?\\s*)?(?:here(?:'s| is) (?:the |your )?(?:cleaned[- ]up|cleaned|corrected|rewritten|translated|formatted)[^:\\n]*:)\\s*",
        RegexOption.IGNORE_CASE,
    )

    /** Strips reasoning tags, "Here is the cleaned text:" preambles and wrapping quotes. */
    fun sanitize(out: String): String {
        var s = out.replace(Regex("(?s)<think>.*?</think>"), "").replace("<think>", "").replace("</think>", "")
        s = s.trim().replace(PREAMBLE, "").trim()
        if (s.length >= 2 && ((s.first() == '"' && s.last() == '"') || (s.first() == '“' && s.last() == '”'))) {
            s = s.substring(1, s.length - 1).trim()
        }
        return s
    }

    /** Rejects empty answers and answers much longer than the input (likely hallucination). */
    fun accept(input: String, output: String, mode: CleanupMode): Boolean {
        if (output.isBlank()) return false
        val (ratio, slack) = Prompts.lengthBudget(mode)
        return output.length <= input.length * ratio + slack
    }
}
