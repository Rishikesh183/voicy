package com.wisprflow.core.stt

import com.wisprflow.core.data.RoutingPolicy
import com.wisprflow.core.data.Settings
import com.wisprflow.core.models.ModelKind
import com.wisprflow.core.models.ModelManager
import com.wisprflow.core.models.ModelSpec
import com.wisprflow.core.net.CloudApi
import com.wisprflow.core.net.NetworkMonitor
import kotlinx.coroutines.CoroutineScope

enum class FixAction { GRANT_MIC, DOWNLOAD_MODEL, OPEN_SETTINGS }

sealed interface Route {
    /** Use [engine]; if it fails, [fallback] (if any) re-transcribes the same audio. */
    data class Use(val engine: SttEngine, val fallback: (() -> SttEngine)?) : Route
    data class Unavailable(val reason: String, val action: FixAction) : Route
}

/**
 * Chooses phone vs. cloud speech-to-text for one dictation:
 * - LOCAL_ONLY: phone model only; audio never leaves the device.
 * - LOCAL_FIRST: phone if a downloaded model supports the language, else cloud; cloud
 *   also re-tries audio the phone failed on.
 * - CLOUD_FIRST: cloud when online, phone otherwise (and as fallback).
 */
class SttRouter(
    private val models: ModelManager,
    private val recognizers: RecognizerProvider,
    private val cloud: CloudApi,
    private val network: NetworkMonitor,
    private val scope: CoroutineScope,
) {
    fun localSpec(s: Settings): ModelSpec? {
        val installed = models.installedOfKind(ModelKind.STT).filter { it.supports(s.language) }
        return installed.firstOrNull { it.id == s.sttModelId } ?: installed.firstOrNull { it.recommended } ?: installed.firstOrNull()
    }

    fun route(s: Settings): Route {
        val local = localSpec(s)
        val cloudAllowed = s.routingPolicy != RoutingPolicy.LOCAL_ONLY && cloud.isConfigured(s)
        val cloudOk = cloudAllowed && network.isOnline()
        val localEngine = local?.let { { LocalStt(it, recognizers, scope) } }
        val cloudEngine = if (cloudOk) ({ CloudStt(cloud) }) else null

        val (primary, fallback) = when (s.routingPolicy) {
            RoutingPolicy.LOCAL_ONLY -> localEngine to null
            RoutingPolicy.LOCAL_FIRST -> if (localEngine != null) localEngine to cloudEngine else cloudEngine to null
            RoutingPolicy.CLOUD_FIRST -> if (cloudEngine != null) cloudEngine to localEngine else localEngine to null
        }
        if (primary != null) return Route.Use(primary(), fallback)

        val anyLocal = models.installedOfKind(ModelKind.STT).isNotEmpty()
        return when {
            !anyLocal && !cloudAllowed ->
                Route.Unavailable("Download a speech model to start dictating", FixAction.DOWNLOAD_MODEL)
            cloudAllowed && !network.isOnline() ->
                Route.Unavailable("Offline — ${languageName(s.language)} needs the cloud model", FixAction.OPEN_SETTINGS)
            else ->
                Route.Unavailable(
                    "${languageName(s.language)} isn't supported on the phone. Turn on cloud or pick another language.",
                    FixAction.OPEN_SETTINGS,
                )
        }
    }

    companion object {
        fun languageName(code: String): String =
            java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH).ifBlank { code }
    }
}
