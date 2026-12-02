package com.wisprflow.core.stt

import com.wisprflow.core.audio.PcmBuffer
import com.wisprflow.core.audio.SAMPLE_RATE
import com.wisprflow.core.audio.quietestSplit
import com.wisprflow.core.audio.toFloats
import com.wisprflow.core.models.ModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * On-device recognition with sherpa-onnx offline models.
 *
 * Moonshine and Parakeet are offline (whole-utterance) models. For the live preview we
 * re-decode the buffered audio every [partialIntervalMs] — Moonshine is fast enough for
 * that. Audio longer than ~20 s is committed in chunks split at the quietest point so
 * each decode stays short and memory stays flat.
 */
class LocalStt(
    private val spec: ModelSpec,
    private val provider: RecognizerProvider,
    private val scope: CoroutineScope,
    private val partialIntervalMs: Long = 500,
) : SttEngine {
    override val name: String = spec.id
    override val supportsStreaming: Boolean = spec.streaming

    private val buffer = PcmBuffer()
    private val committed = StringBuilder()
    private var channel: Channel<SttEvent>? = null
    private var partialJob: Job? = null
    private var decodedUpTo = 0

    override suspend fun prepare() {
        provider.get(spec)
    }

    override fun start(language: String?): Flow<SttEvent> {
        synchronized(buffer) { buffer.clear() }
        committed.clear()
        decodedUpTo = 0
        val ch = Channel<SttEvent>(Channel.UNLIMITED)
        channel = ch
        partialJob = scope.launch(provider.dispatcher) {
            val rec = provider.get(spec)
            while (isActive) {
                delay(partialIntervalMs)
                commitLongAudio(rec, finalPass = false)
                if (!supportsStreaming) continue
                val (pending, size) = synchronized(buffer) { buffer.slice() to buffer.size }
                if (size == decodedUpTo || size < SAMPLE_RATE / 2) continue
                decodedUpTo = size
                val text = runCatching { provider.decode(rec, pending) }.getOrDefault("")
                ch.trySend(SttEvent.Partial(join(committed.toString(), text)))
            }
        }
        return ch.receiveAsFlow()
    }

    override fun acceptAudio(pcm: ShortArray) {
        val f = pcm.toFloats()
        synchronized(buffer) { buffer.append(f) }
    }

    override suspend fun stop() {
        val ch = channel ?: return
        partialJob?.cancelAndJoin()
        try {
            val text = withContext(provider.dispatcher) {
                val rec = provider.get(spec)
                commitLongAudio(rec, finalPass = true)
                val rest = synchronized(buffer) { buffer.slice() }
                join(committed.toString(), provider.decode(rec, rest))
            }
            ch.send(SttEvent.Final(text, spec.languages.singleOrNull()))
            ch.close()
        } catch (e: Exception) {
            ch.close(SttException("On-device transcription failed: ${e.message}", e))
        } finally {
            channel = null
            provider.touch()
        }
    }

    override fun cancel() {
        partialJob?.cancel()
        channel?.close()
        channel = null
        provider.touch()
    }

    /** Decodes and drops leading audio while the buffer is longer than the chunk limit. */
    private fun commitLongAudio(rec: com.k2fsa.sherpa.onnx.OfflineRecognizer, finalPass: Boolean) {
        while (true) {
            val (pcm, size) = synchronized(buffer) { buffer.slice() to buffer.size }
            val limit = if (finalPass) MAX_CHUNK_SEC else COMMIT_AFTER_SEC
            if (size < limit * SAMPLE_RATE) return
            val split = quietestSplit(pcm, size, MIN_CHUNK_SEC, MAX_CHUNK_SEC)
            val text = provider.decode(rec, pcm.copyOfRange(0, split))
            if (text.isNotBlank()) {
                if (committed.isNotEmpty()) committed.append(' ')
                committed.append(text)
            }
            synchronized(buffer) { buffer.dropFirst(split) }
            decodedUpTo = 0
        }
    }

    private fun join(a: String, b: String): String = when {
        a.isBlank() -> b
        b.isBlank() -> a
        else -> "$a $b"
    }

    private companion object {
        const val COMMIT_AFTER_SEC = 20f
        const val MIN_CHUNK_SEC = 12f
        const val MAX_CHUNK_SEC = 25f
    }
}
