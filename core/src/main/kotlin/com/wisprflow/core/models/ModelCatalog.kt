package com.wisprflow.core.models

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class ModelKind { STT, LLM, VAD }
enum class ArchiveType { NONE, TAR_BZ2 }

@Serializable
data class ModelSpec(
    val id: String,
    val kind: ModelKind,
    val name: String,
    val description: String = "",
    /** moonshine | nemo_transducer | litertlm | silero */
    val engine: String,
    val languages: List<String> = emptyList(),
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val archive: ArchiveType = ArchiveType.NONE,
    /** For ArchiveType.NONE: the name the file is stored under. */
    val fileName: String? = null,
    val streaming: Boolean = false,
    val recommended: Boolean = false,
    val minRamMb: Int = 0,
    val requires: List<String> = emptyList(),
    val hidden: Boolean = false,
) {
    fun supports(language: String): Boolean = languages.any { it.equals(language, ignoreCase = true) }
}

@Serializable
data class ModelCatalog(val version: Int, val models: List<ModelSpec>) {
    fun byId(id: String): ModelSpec? = models.firstOrNull { it.id == id }
    fun ofKind(kind: ModelKind): List<ModelSpec> = models.filter { it.kind == kind }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): ModelCatalog = json.decodeFromString(serializer(), text)

        fun load(context: Context): ModelCatalog =
            context.assets.open("model_catalog.json").bufferedReader().use { parse(it.readText()) }
    }
}
