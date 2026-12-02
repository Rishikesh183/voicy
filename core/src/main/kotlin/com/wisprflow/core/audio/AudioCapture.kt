package com.wisprflow.core.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlin.concurrent.thread
import kotlin.math.sqrt

const val SAMPLE_RATE = 16_000

class MicPermissionException : IllegalStateException("Microphone permission not granted")
class MicUnavailableException(msg: String) : IllegalStateException(msg)

/**
 * 16 kHz mono PCM16 capture. Emits ~100 ms chunks. Collecting starts the recorder;
 * cancelling the collector stops and releases it.
 */
class AudioCapture(private val context: Context) {

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun chunks(chunkMs: Int = 100): Flow<ShortArray> = callbackFlow {
        if (!hasPermission()) throw MicPermissionException()
        val chunkSamples = SAMPLE_RATE * chunkMs / 1000
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) throw MicUnavailableException("AudioRecord does not support 16 kHz mono")
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, chunkSamples * 2 * 4),
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw MicUnavailableException("Microphone is busy or unavailable")
        }
        val ns = if (NoiseSuppressor.isAvailable()) {
            runCatching { NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null

        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            ns?.release(); record.release()
            throw MicUnavailableException("Microphone is in use by another app")
        }
        val reader = thread(name = "wisprflow-audio", priority = Thread.MAX_PRIORITY) {
            val buf = ShortArray(chunkSamples)
            while (running.get()) {
                val n = record.read(buf, 0, buf.size)
                if (n > 0) {
                    trySend(buf.copyOf(n))
                } else if (n < 0) {
                    close(MicUnavailableException("AudioRecord read failed: $n"))
                    break
                }
            }
        }
        awaitClose {
            running.set(false)
            runCatching { record.stop() }
            reader.join(500)
            ns?.release()
            record.release()
        }
    }.flowOn(Dispatchers.IO)
}

/** Root-mean-square level of a PCM16 chunk mapped to 0..1 for the UI meter. */
fun ShortArray.level(): Float {
    if (isEmpty()) return 0f
    var sum = 0.0
    for (s in this) sum += s.toDouble() * s
    val rms = sqrt(sum / size) / Short.MAX_VALUE
    // ~-50 dBFS -> 0, ~-10 dBFS -> 1
    val db = 20 * kotlin.math.log10(rms.coerceAtLeast(1e-6))
    return ((db + 50) / 40).toFloat().coerceIn(0f, 1f)
}

fun ShortArray.toFloats(): FloatArray = FloatArray(size) { this[it] / 32768f }
