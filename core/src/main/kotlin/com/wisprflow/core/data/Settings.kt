package com.wisprflow.core.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.wisprflow.core.cleanup.CleanupMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How speech-to-text picks between the phone and the Modal backend. */
enum class RoutingPolicy {
    /** Never send audio off the phone. */
    LOCAL_ONLY,
    /** Phone model when it supports the language; cloud otherwise or when the phone fails. */
    LOCAL_FIRST,
    /** Cloud when reachable; phone model as the fallback. */
    CLOUD_FIRST,
}

/** Bring-your-own-key cleanup providers. */
enum class ByokProvider(val label: String, val defaultModel: String, val baseUrl: String?) {
    NONE("Off", "", null),
    GROQ("Groq", "llama-3.1-8b-instant", "https://api.groq.com/openai/v1"),
    OPENAI("OpenAI", "gpt-4o-mini", "https://api.openai.com/v1"),
    GEMINI("Gemini", "gemini-2.5-flash", "https://generativelanguage.googleapis.com/v1beta/openai"),
    ANTHROPIC("Claude", "claude-opus-5-5", null),
}

@Serializable
data class Replacement(val from: String, val to: String)

data class Settings(
    val sttModelId: String = "moonshine-base-en",
    /** BCP-47-ish language code, e.g. "en", "hi", "te". */
    val language: String = "en",
    val cleanupMode: CleanupMode = CleanupMode.CLEAN,
    val translateTarget: String = "English",
    val localLlmEnabled: Boolean = false,
    val llmModelId: String = "qwen3-0.6b",
    val cloudEnabled: Boolean = false,
    val cloudBaseUrl: String = "",
    val routingPolicy: RoutingPolicy = RoutingPolicy.LOCAL_FIRST,
    val cloudCleanupEnabled: Boolean = true,
    val byokProvider: ByokProvider = ByokProvider.NONE,
    val byokModel: String = "",
    /** Auto-stop after this much trailing silence (ms). 0 disables auto-stop. */
    val autoStopSilenceMs: Int = 1500,
    val saveHistory: Boolean = true,
    /** Delete history older than this many days. 0 keeps everything. */
    val historyRetentionDays: Int = 30,
    val haptics: Boolean = true,
    val spokenCommands: Boolean = true,
    val replacements: List<Replacement> = emptyList(),
    val onboardingDone: Boolean = false,
) {
    val effectiveByokModel: String get() = byokModel.ifBlank { byokProvider.defaultModel }
}

private val Context.settingsStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val sttModelId = stringPreferencesKey("stt_model_id")
        val language = stringPreferencesKey("language")
        val cleanupMode = stringPreferencesKey("cleanup_mode")
        val translateTarget = stringPreferencesKey("translate_target")
        val localLlmEnabled = booleanPreferencesKey("local_llm_enabled")
        val llmModelId = stringPreferencesKey("llm_model_id")
        val cloudEnabled = booleanPreferencesKey("cloud_enabled")
        val cloudBaseUrl = stringPreferencesKey("cloud_base_url")
        val routingPolicy = stringPreferencesKey("routing_policy")
        val cloudCleanupEnabled = booleanPreferencesKey("cloud_cleanup_enabled")
        val byokProvider = stringPreferencesKey("byok_provider")
        val byokModel = stringPreferencesKey("byok_model")
        val autoStopSilenceMs = intPreferencesKey("auto_stop_silence_ms")
        val saveHistory = booleanPreferencesKey("save_history")
        val historyRetentionDays = intPreferencesKey("history_retention_days")
        val haptics = booleanPreferencesKey("haptics")
        val spokenCommands = booleanPreferencesKey("spoken_commands")
        val replacements = stringPreferencesKey("replacements_json")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
    }

    private val json = Json { ignoreUnknownKeys = true }

    val settings: Flow<Settings> = context.settingsStore.data.map { it.toSettings() }

    suspend fun current(): Settings = settings.first()

    suspend fun update(transform: (Settings) -> Settings) {
        context.settingsStore.edit { prefs ->
            val next = transform(prefs.toSettings())
            prefs[Keys.sttModelId] = next.sttModelId
            prefs[Keys.language] = next.language
            prefs[Keys.cleanupMode] = next.cleanupMode.name
            prefs[Keys.translateTarget] = next.translateTarget
            prefs[Keys.localLlmEnabled] = next.localLlmEnabled
            prefs[Keys.llmModelId] = next.llmModelId
            prefs[Keys.cloudEnabled] = next.cloudEnabled
            prefs[Keys.cloudBaseUrl] = next.cloudBaseUrl.trim().trimEnd('/')
            prefs[Keys.routingPolicy] = next.routingPolicy.name
            prefs[Keys.cloudCleanupEnabled] = next.cloudCleanupEnabled
            prefs[Keys.byokProvider] = next.byokProvider.name
            prefs[Keys.byokModel] = next.byokModel
            prefs[Keys.autoStopSilenceMs] = next.autoStopSilenceMs
            prefs[Keys.saveHistory] = next.saveHistory
            prefs[Keys.historyRetentionDays] = next.historyRetentionDays
            prefs[Keys.haptics] = next.haptics
            prefs[Keys.spokenCommands] = next.spokenCommands
            prefs[Keys.replacements] = json.encodeToString(next.replacements)
            prefs[Keys.onboardingDone] = next.onboardingDone
        }
    }

    private fun Preferences.toSettings(): Settings {
        val d = Settings()
        return Settings(
            sttModelId = this[Keys.sttModelId] ?: d.sttModelId,
            language = this[Keys.language] ?: d.language,
            cleanupMode = enumOr(this[Keys.cleanupMode], d.cleanupMode),
            translateTarget = this[Keys.translateTarget] ?: d.translateTarget,
            localLlmEnabled = this[Keys.localLlmEnabled] ?: d.localLlmEnabled,
            llmModelId = this[Keys.llmModelId] ?: d.llmModelId,
            cloudEnabled = this[Keys.cloudEnabled] ?: d.cloudEnabled,
            cloudBaseUrl = this[Keys.cloudBaseUrl] ?: d.cloudBaseUrl,
            routingPolicy = enumOr(this[Keys.routingPolicy], d.routingPolicy),
            cloudCleanupEnabled = this[Keys.cloudCleanupEnabled] ?: d.cloudCleanupEnabled,
            byokProvider = enumOr(this[Keys.byokProvider], d.byokProvider),
            byokModel = this[Keys.byokModel] ?: d.byokModel,
            autoStopSilenceMs = this[Keys.autoStopSilenceMs] ?: d.autoStopSilenceMs,
            saveHistory = this[Keys.saveHistory] ?: d.saveHistory,
            historyRetentionDays = this[Keys.historyRetentionDays] ?: d.historyRetentionDays,
            haptics = this[Keys.haptics] ?: d.haptics,
            spokenCommands = this[Keys.spokenCommands] ?: d.spokenCommands,
            replacements = this[Keys.replacements]?.let {
                runCatching { json.decodeFromString<List<Replacement>>(it) }.getOrNull()
            } ?: d.replacements,
            onboardingDone = this[Keys.onboardingDone] ?: d.onboardingDone,
        )
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
}
