package com.wisprflow.core.stt

import kotlinx.coroutines.flow.Flow

sealed interface SttEvent {
    data class Partial(val text: String) : SttEvent
    data class Final(val text: String, val language: String? = null) : SttEvent
}

/**
 * One dictation at a time. Call [start], feed audio with [acceptAudio], then [stop]:
 * the flow emits zero or more [SttEvent.Partial]s, then exactly one [SttEvent.Final]
 * and completes (or fails with the engine's exception).
 */
interface SttEngine {
    /** Short id stored in history, e.g. "moonshine-base-en" or "cloud". */
    val name: String
    val supportsStreaming: Boolean

    /** Loads heavy resources ahead of time. Safe to call repeatedly. */
    suspend fun prepare() {}

    fun start(language: String?): Flow<SttEvent>
    fun acceptAudio(pcm: ShortArray)
    suspend fun stop()

    /** Abandons the current dictation without producing a result. */
    fun cancel() {}
}

class SttException(message: String, cause: Throwable? = null) : Exception(message, cause)
