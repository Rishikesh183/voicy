package com.wisprflow.core.stt

import com.wisprflow.core.audio.Wav
import com.wisprflow.core.net.CloudApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** Buffers the dictation and sends it to the Modal `/transcribe` endpoint on stop. */
class CloudStt(private val api: CloudApi) : SttEngine {
    override val name: String = "cloud"
    override val supportsStreaming: Boolean = false

    private val chunks = ArrayList<ShortArray>()
    private var channel: Channel<SttEvent>? = null
    private var language: String? = null

    override fun start(language: String?): Flow<SttEvent> {
        synchronized(chunks) { chunks.clear() }
        this.language = language
        return Channel<SttEvent>(Channel.UNLIMITED).also { channel = it }.receiveAsFlow()
    }

    override fun acceptAudio(pcm: ShortArray) {
        synchronized(chunks) { chunks.add(pcm) }
    }

    override suspend fun stop() {
        val ch = channel ?: return
        val all = synchronized(chunks) {
            val out = ShortArray(chunks.sumOf { it.size })
            var off = 0
            for (c in chunks) { c.copyInto(out, off); off += c.size }
            chunks.clear()
            out
        }
        try {
            val t = api.transcribe(Wav.encodePcm16(all), language)
            ch.send(SttEvent.Final(t.text.trim(), t.language))
            ch.close()
        } catch (e: Exception) {
            ch.close(SttException("Cloud transcription failed: ${e.message}", e))
        } finally {
            channel = null
        }
    }

    override fun cancel() {
        channel?.close()
        channel = null
        synchronized(chunks) { chunks.clear() }
    }
}
