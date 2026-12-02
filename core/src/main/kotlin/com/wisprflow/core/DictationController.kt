package com.wisprflow.core

import android.util.Log
import com.wisprflow.core.audio.AudioCapture
import com.wisprflow.core.audio.MicPermissionException
import com.wisprflow.core.audio.SAMPLE_RATE
import com.wisprflow.core.audio.VoiceActivity
import com.wisprflow.core.audio.level
import com.wisprflow.core.audio.toFloats
import com.wisprflow.core.cleanup.CleanupMode
import com.wisprflow.core.cleanup.CleanupPipeline
import com.wisprflow.core.cleanup.LocalLlm
import com.wisprflow.core.data.Dictation
import com.wisprflow.core.data.HistoryRepository
import com.wisprflow.core.data.SettingsRepository
import com.wisprflow.core.models.ModelManager
import com.wisprflow.core.stt.FixAction
import com.wisprflow.core.stt.LocalStt
import com.wisprflow.core.stt.Route
import com.wisprflow.core.stt.SttEngine
import com.wisprflow.core.stt.SttEvent
import com.wisprflow.core.stt.SttRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch

data class DictationResult(
    val raw: String,
    val cleaned: String,
    val mode: CleanupMode,
    val sttEngine: String,
    val cleanupEngine: String,
    val language: String,
    val audioMs: Long,
    val sttMs: Long,
    val cleanupMs: Long,
    val note: String? = null,
)

sealed interface DictationState {
    data object Idle : DictationState
    data class Preparing(val message: String) : DictationState
    data class Listening(
        val partial: String,
        val level: Float,
        val elapsedMs: Long,
        val engine: String,
        val streaming: Boolean,
    ) : DictationState
    data class Transcribing(val engine: String) : DictationState
    data class Cleaning(val raw: String) : DictationState
    data class Done(val result: DictationResult) : DictationState
    data class Error(val message: String, val action: FixAction? = null) : DictationState
}

/**
 * Runs one dictation end to end: mic -> STT (with live partials) -> VAD auto-stop ->
 * fallback engine on failure -> cleanup -> history. The keyboard observes [state] for UI
 * and [results] for text to insert.
 */
class DictationController(
    private val scope: CoroutineScope,
    private val audio: AudioCapture,
    private val settings: SettingsRepository,
    private val router: SttRouter,
    private val models: ModelManager,
    private val cleanup: CleanupPipeline,
    private val localLlm: LocalLlm,
    private val history: HistoryRepository,
) {
    private val _state = MutableStateFlow<DictationState>(DictationState.Idle)
    val state: StateFlow<DictationState> = _state.asStateFlow()

    private val _results = MutableSharedFlow<DictationResult>(extraBufferCapacity = 4)
    val results: SharedFlow<DictationResult> = _results.asSharedFlow()

    private var job: Job? = null
    private var stopSignal: CompletableDeferred<Unit>? = null
    private var activeEngine: SttEngine? = null

    val isActive: Boolean get() = job?.isActive == true

    /** Preloads the selected models (called when the keyboard appears). */
    fun warmUp() {
        scope.launch {
            val s = settings.current()
            localLlm.warm(s)
            (router.route(s) as? Route.Use)?.engine?.takeIf { it is LocalStt }?.let { e ->
                runCatching { e.prepare() }
            }
        }
    }

    fun toggle() = if (isActive) stop() else start()

    fun start() {
        if (isActive) return
        job = scope.launch { runSession() }
    }

    /** Ends recording; the result arrives through [state] / [results]. */
    fun stop() {
        stopSignal?.complete(Unit)
    }

    fun cancel() {
        activeEngine?.cancel()
        job?.cancel()
        _state.value = DictationState.Idle
    }

    /** Clears a Done/Error state once the UI has shown it. */
    fun acknowledge() {
        if (!isActive) _state.value = DictationState.Idle
    }

    private suspend fun runSession() {
        val s = settings.current()
        if (!audio.hasPermission()) {
            _state.value = DictationState.Error("Allow microphone access to dictate", FixAction.GRANT_MIC)
            return
        }
        val route = router.route(s)
        if (route is Route.Unavailable) {
            _state.value = DictationState.Error(route.reason, route.action)
            return
        }
        route as Route.Use
        val engine = route.engine
        activeEngine = engine
        localLlm.warm(s)

        val captured = ArrayList<ShortArray>()
        val vad = VoiceActivity(models.vadFile(), s.autoStopSilenceMs)
        val stop = CompletableDeferred<Unit>().also { stopSignal = it }
        val language = s.language

        try {
            if (engine is LocalStt) {
                _state.value = DictationState.Preparing("Loading speech model…")
                engine.prepare()
            }
            var partial = ""
            var finalEvent: SttEvent.Final? = null
            val t0 = System.currentTimeMillis()
            var sttStart = 0L

            val outcome = runCatching {
                coroutineScope {
                    val events = engine.start(language)
                    val collector = async {
                        events.collect { e ->
                            when (e) {
                                is SttEvent.Partial -> partial = e.text
                                is SttEvent.Final -> finalEvent = e
                            }
                        }
                    }
                    _state.value = DictationState.Listening("", 0f, 0, engine.name, engine.supportsStreaming)
                    val capture = launch {
                        audio.chunks().collect { chunk ->
                            captured.add(chunk)
                            engine.acceptAudio(chunk)
                            val elapsed = System.currentTimeMillis() - t0
                            _state.value = DictationState.Listening(partial, chunk.level(), elapsed, engine.name, engine.supportsStreaming)
                            if (vad.accept(chunk.toFloats()) || elapsed >= MAX_DICTATION_MS) stop.complete(Unit)
                        }
                    }
                    // A mic failure ends the capture job early; treat it like a stop.
                    capture.invokeOnCompletion { stop.complete(Unit) }
                    stop.await()
                    capture.cancelAndJoin()
                    _state.value = DictationState.Transcribing(engine.name)
                    sttStart = System.currentTimeMillis()
                    engine.stop()
                    collector.await()
                }
            }
            val audioMs = captured.sumOf { it.size } * 1000L / SAMPLE_RATE

            var sttEngineName = engine.name
            var final = finalEvent
            val err = outcome.exceptionOrNull()
            if (err is CancellationException) throw err
            if (err is MicPermissionException) {
                _state.value = DictationState.Error("Allow microphone access to dictate", FixAction.GRANT_MIC)
                return
            }
            if ((err != null || final == null) && route.fallback != null && captured.isNotEmpty()) {
                Log.w(TAG, "Primary STT failed, trying fallback", err)
                val fb = route.fallback.invoke()
                _state.value = DictationState.Transcribing(fb.name)
                sttStart = System.currentTimeMillis()
                final = replay(fb, captured, language)
                sttEngineName = fb.name
            } else if (err != null) {
                throw err
            }
            val sttMs = System.currentTimeMillis() - sttStart

            val raw = final?.text.orEmpty().trim()
            if (raw.isEmpty()) {
                _state.value = DictationState.Error(
                    if (vad.heardSpeech) "Couldn't make that out — try again" else "No speech detected"
                )
                return
            }

            _state.value = DictationState.Cleaning(raw)
            val c0 = System.currentTimeMillis()
            val cleaned = cleanup.clean(raw, s)
            val result = DictationResult(
                raw = raw,
                cleaned = cleaned.text,
                mode = s.cleanupMode,
                sttEngine = sttEngineName,
                cleanupEngine = cleaned.engine,
                language = final?.language ?: language,
                audioMs = audioMs,
                sttMs = sttMs,
                cleanupMs = System.currentTimeMillis() - c0,
                note = cleaned.note,
            )
            _state.value = DictationState.Done(result)
            _results.emit(result)
            if (s.saveHistory) save(result, s.historyRetentionDays)
        } catch (e: CancellationException) {
            engine.cancel()
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Dictation failed", e)
            _state.value = DictationState.Error(e.message ?: "Something went wrong")
        } finally {
            vad.release()
            activeEngine = null
            stopSignal = null
        }
    }

    /** Re-runs captured audio through another engine (phone <-> cloud fallback). */
    private suspend fun replay(engine: SttEngine, audio: List<ShortArray>, language: String): SttEvent.Final? {
        engine.prepare()
        return coroutineScope {
            val events = async { engine.start(language).toList() }
            audio.forEach { engine.acceptAudio(it) }
            engine.stop()
            events.await().filterIsInstance<SttEvent.Final>().lastOrNull()
        }
    }

    private fun save(r: DictationResult, retentionDays: Int) {
        scope.launch {
            runCatching {
                history.add(
                    Dictation(
                        createdAt = System.currentTimeMillis(),
                        rawText = r.raw,
                        cleanedText = r.cleaned,
                        mode = r.mode.name,
                        sttEngine = r.sttEngine,
                        cleanupEngine = r.cleanupEngine,
                        language = r.language,
                        audioMs = r.audioMs,
                        sttMs = r.sttMs,
                        cleanupMs = r.cleanupMs,
                    )
                )
                history.prune(retentionDays)
            }.onFailure { Log.w(TAG, "History save failed", it) }
        }
    }

    private companion object {
        const val TAG = "DictationController"
        const val MAX_DICTATION_MS = 5 * 60_000L
    }
}
