package com.wisprflow.core.models

import android.os.Debug
import android.util.Log
import com.wisprflow.core.audio.SAMPLE_RATE
import com.wisprflow.core.audio.Wav
import com.wisprflow.core.stt.RecognizerProvider
import kotlinx.coroutines.withContext
import java.io.File

data class BenchmarkResult(
    val modelId: String,
    val loadMs: Long,
    val audioSec: Float,
    val decodeMs: Long,
    val text: String,
    val nativeHeapMb: Long,
    val pssMb: Long,
) {
    /** Real-time factor: processing time / audio time (lower is better). */
    val rtf: Float get() = if (audioSec > 0) decodeMs / (audioSec * 1000f) else 0f
    /** Phase 0 exit criterion: a 10 s clip must transcribe in < 1.5 s. */
    val projected10sMs: Long get() = (rtf * 10_000).toLong()
    val passesPhase0: Boolean get() = projected10sMs < 1_500
}

/**
 * Phase 0 spike: load a model cold, transcribe the test WAV that ships inside its
 * archive (padded/looped to ~10 s), and report load time, RTF and memory.
 */
class SttBenchmark(private val models: ModelManager, private val recognizers: RecognizerProvider) {

    suspend fun run(spec: ModelSpec): BenchmarkResult {
        require(models.isInstalled(spec.id)) { "${spec.name} is not downloaded" }
        val wav = testWav(models.dir(spec)) ?: error("No test WAV in ${spec.name}")
        val decoded = Wav.read(wav)
        require(decoded.sampleRate == SAMPLE_RATE) { "Test WAV is ${decoded.sampleRate} Hz" }
        val clip = loopTo(decoded.samples, 10 * SAMPLE_RATE)

        recognizers.release()
        val t0 = System.nanoTime()
        val rec = recognizers.get(spec)
        val loadMs = (System.nanoTime() - t0) / 1_000_000

        return withContext(recognizers.dispatcher) {
            recognizers.decode(rec, clip.copyOfRange(0, SAMPLE_RATE)) // warm-up
            val runs = (1..3).map {
                val s = System.nanoTime()
                val text = recognizers.decode(rec, clip)
                ((System.nanoTime() - s) / 1_000_000) to text
            }.sortedBy { it.first }
            val (decodeMs, text) = runs[1] // median
            val mi = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            BenchmarkResult(
                modelId = spec.id,
                loadMs = loadMs,
                audioSec = clip.size.toFloat() / SAMPLE_RATE,
                decodeMs = decodeMs,
                text = text,
                nativeHeapMb = Debug.getNativeHeapAllocatedSize() / (1024 * 1024),
                pssMb = mi.totalPss / 1024L,
            ).also { Log.i("WisprBenchmark", it.toString() + " rtf=${it.rtf}") }
        }.also { recognizers.touch() }
    }

    private fun testWav(dir: File): File? =
        File(dir, "test_wavs").listFiles { f -> f.name.endsWith(".wav") }?.maxByOrNull { it.length() }

    private fun loopTo(x: FloatArray, n: Int): FloatArray {
        if (x.isEmpty()) return FloatArray(n)
        val gap = SAMPLE_RATE / 4
        val out = FloatArray(n)
        var o = 0
        while (o < n) {
            val k = minOf(x.size, n - o)
            x.copyInto(out, o, 0, k)
            o += k + gap
        }
        return out
    }
}
