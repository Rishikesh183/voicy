package com.wisprflow.core.cleanup

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.wisprflow.core.data.Settings
import com.wisprflow.core.models.ModelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * On-device cleanup with LiteRT-LM (`.litertlm` models, e.g. Qwen3-0.6B).
 * The engine loads on first use (or [warm]) and is released after idling.
 */
class LocalLlm(
    private val context: Context,
    private val models: ModelManager,
    private val scope: CoroutineScope,
    private val idleReleaseMs: Long = 2 * 60_000L,
) {
    private val mutex = Mutex()
    private var engine: Engine? = null
    private var loadedId: String? = null
    private var idleJob: Job? = null

    fun isUsable(s: Settings): Boolean {
        if (!s.localLlmEnabled) return false
        val spec = models.catalog.byId(s.llmModelId) ?: return false
        return models.isInstalled(spec.id) && models.fitsDevice(spec)
    }

    /** Starts loading the model so it's ready by the time the dictation ends. */
    fun warm(s: Settings) {
        if (!isUsable(s)) return
        scope.launch {
            runCatching { mutex.withLock { ensure(s.llmModelId) } }
                .onFailure { Log.w(TAG, "Warm-up failed", it) }
        }
    }

    fun backend(modelId: String): LlmBackend = object : LlmBackend {
        override val name: String = modelId
        override suspend fun rewrite(text: String, mode: CleanupMode, targetLanguage: String): String =
            complete(modelId, Prompts.system(mode, targetLanguage), text)
    }

    suspend fun complete(modelId: String, system: String, text: String): String {
        val out = mutex.withLock {
            val e = ensure(modelId)
            withContext(Dispatchers.Default) {
                // Qwen3 is a hybrid reasoning model; "/no_think" skips its thinking phase.
                e.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of("$system /no_think"),
                        samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0, seed = 0),
                    )
                ).use { conv ->
                    val reply = conv.sendMessage(text)
                    reply.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                }
            }
        }
        scheduleRelease()
        return out
    }

    /** Must hold [mutex]. */
    private suspend fun ensure(modelId: String): Engine {
        idleJob?.cancel()
        engine?.takeIf { loadedId == modelId }?.let { return it }
        val spec = models.catalog.byId(modelId) ?: error("Unknown LLM $modelId")
        val e = withContext(Dispatchers.IO) {
            engine?.close()
            engine = null
            loadedId = null
            val t0 = System.nanoTime()
            Engine(
                EngineConfig(
                    modelPath = models.primaryFile(spec).absolutePath,
                    backend = Backend.CPU(),
                    maxNumTokens = 2048,
                    cacheDir = context.cacheDir.absolutePath,
                )
            ).also {
                it.initialize()
                Log.i(TAG, "Loaded ${spec.id} in ${(System.nanoTime() - t0) / 1_000_000} ms")
            }
        }
        engine = e
        loadedId = modelId
        scheduleRelease()
        return e
    }

    private fun scheduleRelease() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(idleReleaseMs)
            release()
        }
    }

    suspend fun release() = mutex.withLock {
        withContext(Dispatchers.IO) { engine?.close() }
        engine = null
        loadedId = null
    }

    private companion object {
        const val TAG = "LocalLlm"
    }
}
