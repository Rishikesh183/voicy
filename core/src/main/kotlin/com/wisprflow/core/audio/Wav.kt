package com.wisprflow.core.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Wav {
    /** Encodes mono PCM16 samples as a RIFF/WAVE byte array. */
    fun encodePcm16(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataLen = samples.size * 2
        val bb = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + dataLen); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(sampleRate); bb.putInt(sampleRate * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(dataLen)
        for (s in samples) bb.putShort(s)
        return bb.array()
    }

    fun encodeFloat(samples: FloatArray, sampleRate: Int = SAMPLE_RATE): ByteArray =
        encodePcm16(ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }, sampleRate)

    data class Decoded(val samples: FloatArray, val sampleRate: Int) {
        val durationSec: Float get() = samples.size.toFloat() / sampleRate
    }

    /** Minimal PCM16 WAV reader (mono or multi-channel, which is down-mixed). */
    fun read(file: File): Decoded = read(file.readBytes())

    fun read(bytes: ByteArray): Decoded {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 12 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "Not a WAV file" }
        var pos = 12
        var channels = 1
        var rate = SAMPLE_RATE
        var bits = 16
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            val len = bb.getInt(pos + 4)
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    channels = bb.getShort(body + 2).toInt()
                    rate = bb.getInt(body + 4)
                    bits = bb.getShort(body + 14).toInt()
                }
                "data" -> {
                    require(bits == 16) { "Only 16-bit PCM WAV is supported" }
                    val frames = minOf(len, bytes.size - body) / (2 * channels)
                    val out = FloatArray(frames)
                    for (f in 0 until frames) {
                        var acc = 0f
                        for (c in 0 until channels) acc += bb.getShort(body + (f * channels + c) * 2) / 32768f
                        out[f] = acc / channels
                    }
                    return Decoded(out, rate)
                }
            }
            pos = body + len + (len and 1)
        }
        error("WAV has no data chunk")
    }
}
