package com.wisprflow.core.stt

import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.wisprflow.core.audio.SAMPLE_RATE
import com.wisprflow.core.models.ModelManager
import com.wisprflow.core.models.ModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Owns the (expensive) sherpa-onnx recognizer. Keeps one model loaded and releases it
 * after [idleReleaseMs] without use, so the keyboard doesn't pin ~100-600 MB forever.
 */
class RecognizerProvider(
    private val models: ModelManager,
    private val scope: CoroutineScope,
    private val idleReleaseMs: Long = 3 * 60_000L,
) {
    /** All sherpa calls run on one thread: recognizers are not safe for concurrent decode. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val dispatcher = Dispatchers.Default.limitedParallelism(1)

    private val mutex = Mutex()
    private var loadedId: String? = null
    private var recognizer: OfflineRecognizer? = null
    private var idleJob: Job? = null

    fun isLoaded(id: String): Boolean = loadedId == id && recognizer != null

    suspend fun get(spec: ModelSpec): OfflineRecognizer = mutex.withLock {
        idleJob?.cancel()
        recognizer?.takeIf { loadedId == spec.id }?.let { return it }
        withContext(dispatcher) {
            recognizer?.release()
            recognizer = null
            loadedId = null
            val t0 = System.nanoTime()
            val rec = OfflineRecognizer(config = buildConfig(spec, models.dir(spec)))
            Log.i(TAG, "Loaded ${spec.id} in ${(System.nanoTime() - t0) / 1_000_000} ms")
            recognizer = rec
            loadedId = spec.id
            rec
        }
    }

    /** Marks the recognizer idle; it's released if nothing uses it for a while. */
    fun touch() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(idleReleaseMs)
            release()
        }
    }

    suspend fun release() = mutex.withLock {
        withContext(dispatcher) {
            recognizer?.release()
            recognizer = null
            loadedId = null
        }
    }

    /** Runs one offline decode. Must be called from [dispatcher]. */
    fun decode(rec: OfflineRecognizer, samples: FloatArray): String {
        if (samples.size < SAMPLE_RATE / 4) return ""
        val stream = rec.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            rec.decode(stream)
            return rec.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    companion object {
        private const val TAG = "RecognizerProvider"

        fun threadsFor(spec: ModelSpec): Int {
            val cores = Runtime.getRuntime().availableProcessors()
            val want = if (spec.engine == "moonshine") 2 else 4
            return want.coerceAtMost((cores / 2).coerceAtLeast(1))
        }

        fun buildConfig(spec: ModelSpec, dir: File): OfflineRecognizerConfig {
            val tokens = File(dir, "tokens.txt").takeIf { it.exists() }?.absolutePath
                ?: throw SttException("Model ${spec.id} is missing tokens.txt — re-download it")
            val threads = threadsFor(spec)
            val model = when (spec.engine) {
                "moonshine" -> {
                    val encoder = find(dir, "encoder_model")
                    val merged = find(dir, "decoder_model_merged")
                    val moonshine = if (encoder != null && merged != null) {
                        OfflineMoonshineModelConfig(encoder = encoder, mergedDecoder = merged)
                    } else {
                        // Moonshine v1 layout (preprocess / encode / uncached + cached decoders).
                        OfflineMoonshineModelConfig(
                            preprocessor = require(dir, "preprocess"),
                            encoder = require(dir, "encode"),
                            uncachedDecoder = require(dir, "uncached_decode"),
                            cachedDecoder = require(dir, "cached_decode"),
                        )
                    }
                    OfflineModelConfig(moonshine = moonshine, tokens = tokens, numThreads = threads, provider = "cpu")
                }
                "nemo_transducer" -> OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = require(dir, "encoder"),
                        decoder = require(dir, "decoder"),
                        joiner = require(dir, "joiner"),
                    ),
                    tokens = tokens,
                    numThreads = threads,
                    provider = "cpu",
                    modelType = "nemo_transducer",
                )
                else -> throw SttException("Unsupported engine ${spec.engine}")
            }
            return OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80, dither = 0f),
                modelConfig = model,
                decodingMethod = "greedy_search",
            )
        }

        /**
         * Finds `<stem>.onnx`, `<stem>.int8.onnx` or `<stem>.ort` (exact stem, so "encode"
         * never matches "encoder"), preferring int8 files.
         */
        internal fun find(dir: File, stem: String): String? =
            matchStem(dir.listFiles().orEmpty().filter { it.isFile }.map { it.name }, stem)
                ?.let { File(dir, it).absolutePath }

        internal fun matchStem(names: List<String>, stem: String): String? =
            names.filter { n -> n.substringBefore('.') == stem && (n.endsWith(".onnx") || n.endsWith(".ort")) }
                .sortedByDescending { it.contains("int8") }
                .firstOrNull()

        private fun require(dir: File, prefix: String): String =
            find(dir, prefix) ?: throw SttException("Model file '$prefix' not found in ${dir.name} — re-download it")
    }
}
