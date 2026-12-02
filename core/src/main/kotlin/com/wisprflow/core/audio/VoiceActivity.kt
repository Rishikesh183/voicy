package com.wisprflow.core.audio

import android.util.Log
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * Silero VAD (via sherpa-onnx) used for auto-stop: once speech has been heard, a run of
 * trailing silence longer than the configured threshold ends the dictation.
 *
 * If the VAD model is missing or fails to load, falls back to a simple energy gate so
 * auto-stop still works (less robust in noisy rooms).
 */
class VoiceActivity(modelFile: File?, private val silenceMs: Int) {
    private val vad: Vad? = modelFile?.takeIf { it.exists() }?.let { f ->
        runCatching {
            Vad(
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = f.absolutePath,
                        threshold = 0.5f,
                        minSilenceDuration = 0.25f,
                        minSpeechDuration = 0.25f,
                        windowSize = WINDOW,
                        maxSpeechDuration = 30f,
                    ),
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                    provider = "cpu",
                )
            )
        }.onFailure { Log.w(TAG, "Silero VAD unavailable, using energy gate", it) }.getOrNull()
    }

    private var pending = FloatArray(0)
    var heardSpeech = false
        private set
    private var silentSamples = 0L

    /** Feeds audio; returns true when the user has stopped talking. */
    fun accept(chunk: FloatArray): Boolean {
        val speechNow = if (vad != null) {
            pending += chunk
            var any = false
            var off = 0
            while (off + WINDOW <= pending.size) {
                vad.acceptWaveform(pending.copyOfRange(off, off + WINDOW))
                any = any || vad.isSpeechDetected()
                off += WINDOW
            }
            pending = pending.copyOfRange(off, pending.size)
            while (!vad.empty()) vad.pop() // we keep our own buffer; drop segments
            any
        } else {
            energy(chunk) > ENERGY_GATE
        }
        if (speechNow) {
            heardSpeech = true
            silentSamples = 0
        } else if (heardSpeech) {
            silentSamples += chunk.size
        }
        return silenceMs > 0 && heardSpeech && silentSamples * 1000 / SAMPLE_RATE >= silenceMs
    }

    fun release() { runCatching { vad?.release() } }

    private fun energy(x: FloatArray): Float {
        var s = 0f
        for (v in x) s += v * v
        return if (x.isEmpty()) 0f else s / x.size
    }

    private companion object {
        const val TAG = "VoiceActivity"
        const val WINDOW = 512
        const val ENERGY_GATE = 0.0004f // ~-34 dBFS
    }
}
