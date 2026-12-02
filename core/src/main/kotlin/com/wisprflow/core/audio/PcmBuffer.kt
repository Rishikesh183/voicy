package com.wisprflow.core.audio

/** Growable float PCM buffer (mono, [SAMPLE_RATE]). Not thread-safe; guard externally. */
class PcmBuffer(initialCapacity: Int = SAMPLE_RATE * 10) {
    private var data = FloatArray(initialCapacity)
    var size: Int = 0
        private set

    val durationMs: Long get() = size * 1000L / SAMPLE_RATE

    fun append(samples: FloatArray) {
        ensure(size + samples.size)
        samples.copyInto(data, size)
        size += samples.size
    }

    fun slice(from: Int = 0, to: Int = size): FloatArray = data.copyOfRange(from, to)

    /** Drops the first [n] samples. */
    fun dropFirst(n: Int) {
        val k = n.coerceIn(0, size)
        data.copyInto(data, 0, k, size)
        size -= k
    }

    fun clear() { size = 0 }

    private fun ensure(cap: Int) {
        if (cap <= data.size) return
        var next = data.size * 2
        while (next < cap) next *= 2
        data = data.copyOf(next)
    }
}

/**
 * Picks a split point for long audio: the quietest 100 ms window between [minSec] and
 * [maxSec]. Splitting at a pause keeps words intact when we decode in pieces.
 */
fun quietestSplit(pcm: FloatArray, size: Int, minSec: Float, maxSec: Float, sampleRate: Int = SAMPLE_RATE): Int {
    val win = sampleRate / 10
    val start = (minSec * sampleRate).toInt().coerceIn(0, size)
    val end = (maxSec * sampleRate).toInt().coerceIn(start, size)
    var best = end
    var bestEnergy = Double.MAX_VALUE
    var i = start
    while (i + win <= end) {
        var e = 0.0
        for (j in i until i + win) e += pcm[j].toDouble() * pcm[j]
        if (e < bestEnergy) { bestEnergy = e; best = i + win / 2 }
        i += win / 2
    }
    return best
}
