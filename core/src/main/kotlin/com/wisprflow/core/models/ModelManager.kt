package com.wisprflow.core.models

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import java.io.File
import java.util.concurrent.TimeUnit

sealed interface ModelState {
    data object NotInstalled : ModelState
    data object Queued : ModelState
    data class Downloading(val bytes: Long, val total: Long) : ModelState {
        val fraction: Float get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
    }
    data object Verifying : ModelState
    data object Extracting : ModelState
    data object Installed : ModelState
    data class Failed(val message: String) : ModelState
}

class ModelManager(private val context: Context, val catalog: ModelCatalog) {
    val root: File = File(context.filesDir, "models").apply { mkdirs() }
    internal val tmpDir: File = File(root, ".tmp").apply { mkdirs() }
    internal val stagingDir: File = File(root, ".staging").apply { mkdirs() }

    private val workManager get() = WorkManager.getInstance(context)
    private val diskVersion = MutableStateFlow(0)

    fun dir(spec: ModelSpec): File = File(root, spec.id)
    fun dir(id: String): File = File(root, id)
    private fun marker(id: String) = File(dir(id), ".installed")

    fun isInstalled(id: String): Boolean = marker(id).exists()

    fun installedOfKind(kind: ModelKind): List<ModelSpec> =
        catalog.ofKind(kind).filter { isInstalled(it.id) }

    /** The single file for ArchiveType.NONE models (VAD, LLM). */
    fun primaryFile(spec: ModelSpec): File = File(dir(spec), spec.fileName ?: spec.url.substringAfterLast('/'))

    fun vadFile(): File? = catalog.byId(VAD_ID)?.takeIf { isInstalled(it.id) }?.let { primaryFile(it) }

    /** Live install state of every catalog model. */
    val states: Flow<Map<String, ModelState>> =
        combine(workManager.getWorkInfosByTagFlow(TAG), diskVersion) { infos, _ ->
            val latest = infos.groupBy { it.tags.firstOrNull { t -> t.startsWith(TAG_PREFIX) }?.removePrefix(TAG_PREFIX) }
            catalog.models.associate { spec ->
                spec.id to stateFor(spec, latest[spec.id].orEmpty())
            }
        }

    private fun stateFor(spec: ModelSpec, infos: List<WorkInfo>): ModelState {
        val active = infos.firstOrNull { !it.state.isFinished }
        if (active != null) {
            return when (active.state) {
                WorkInfo.State.RUNNING -> {
                    val p = active.progress
                    when (p.getString(KEY_PHASE)) {
                        PHASE_VERIFY -> ModelState.Verifying
                        PHASE_EXTRACT -> ModelState.Extracting
                        PHASE_DOWNLOAD -> ModelState.Downloading(p.getLong(KEY_DONE, 0), p.getLong(KEY_TOTAL, spec.sizeBytes))
                        else -> ModelState.Queued
                    }
                }
                else -> ModelState.Queued
            }
        }
        if (isInstalled(spec.id)) return ModelState.Installed
        val failed = infos.filter { it.state == WorkInfo.State.FAILED }.maxByOrNull { it.outputData.getLong(KEY_AT, 0) }
        if (failed != null) return ModelState.Failed(failed.outputData.getString(KEY_ERROR) ?: "Download failed")
        return ModelState.NotInstalled
    }

    /** Queues a download of [id] plus anything it requires that isn't installed yet. */
    fun download(id: String) {
        val spec = catalog.byId(id) ?: return
        (spec.requires.mapNotNull { catalog.byId(it) } + spec)
            .filterNot { isInstalled(it.id) }
            .forEach { enqueue(it) }
    }

    private fun enqueue(spec: ModelSpec) {
        val req = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(KEY_ID to spec.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .addTag(TAG_PREFIX + spec.id)
            .build()
        workManager.enqueueUniqueWork("model-${spec.id}", ExistingWorkPolicy.KEEP, req)
    }

    fun cancel(id: String) {
        workManager.cancelUniqueWork("model-$id")
    }

    fun delete(id: String) {
        cancel(id)
        dir(id).deleteRecursively()
        File(tmpDir, "$id.part").delete()
        diskVersion.value++
    }

    internal fun markInstalled(spec: ModelSpec) {
        marker(spec.id).writeText(spec.sha256)
        diskVersion.value++
    }

    fun freeBytes(): Long = StatFs(root.path).availableBytes

    fun diskUsage(id: String): Long = dir(id).walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    fun totalRamMb(): Long {
        val am = context.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mi.totalMem / (1024 * 1024)
    }

    /** Whether the phone has enough RAM (and the right CPU) to run [spec]. */
    fun fitsDevice(spec: ModelSpec): Boolean {
        // Report "4 GB" phones (often ~3.6 GB usable) as meeting a 4096 MB requirement.
        val ramOk = totalRamMb() >= spec.minRamMb * 0.85
        val abiOk = spec.engine != "litertlm" || Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "x86_64" }
        return ramOk && abiOk
    }

    companion object {
        const val VAD_ID = "silero-vad"
        internal const val TAG = "model-download"
        internal const val TAG_PREFIX = "model-id:"
        internal const val KEY_ID = "id"
        internal const val KEY_PHASE = "phase"
        internal const val KEY_DONE = "done"
        internal const val KEY_TOTAL = "total"
        internal const val KEY_ERROR = "error"
        internal const val KEY_AT = "at"
        internal const val PHASE_DOWNLOAD = "download"
        internal const val PHASE_VERIFY = "verify"
        internal const val PHASE_EXTRACT = "extract"
    }
}
