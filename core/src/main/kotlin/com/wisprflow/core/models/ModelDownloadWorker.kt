package com.wisprflow.core.models

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.wisprflow.core.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * Downloads one catalog model: resumable HTTP download -> SHA-256 check -> extract ->
 * atomic move into filesDir/models/<id>. Runs as a foreground (dataSync) job so large
 * models survive the 10-minute background limit.
 */
class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val graph = applicationContext.graph
        val mm = graph.models
        val id = inputData.getString(ModelManager.KEY_ID) ?: return@withContext Result.failure()
        val spec = mm.catalog.byId(id) ?: return@withContext fail("Unknown model $id")
        if (mm.isInstalled(id)) return@withContext Result.success()

        runCatching { setForeground(foregroundInfo(spec, 0f)) }

        val needed = spec.sizeBytes * if (spec.archive == ArchiveType.TAR_BZ2) 3 else 2
        if (mm.freeBytes() < needed) {
            return@withContext fail("Not enough storage: need ${needed / 1_000_000} MB free")
        }

        val part = File(mm.tmpDir, "$id.part")
        try {
            download(graph.http, spec, part)
        } catch (e: IOException) {
            return@withContext if (runAttemptCount < 4) Result.retry() else fail("Download failed: ${e.message}")
        }

        setProgress(workDataOf(ModelManager.KEY_PHASE to ModelManager.PHASE_VERIFY))
        val actual = sha256(part)
        if (!actual.equals(spec.sha256, ignoreCase = true)) {
            part.delete()
            return@withContext fail("Checksum mismatch (file corrupted or changed upstream)")
        }

        val staging = File(mm.stagingDir, id).apply { deleteRecursively(); mkdirs() }
        try {
            when (spec.archive) {
                ArchiveType.NONE -> {
                    val target = File(staging, spec.fileName ?: spec.url.substringAfterLast('/'))
                    if (!part.renameTo(target)) { part.copyTo(target, overwrite = true); part.delete() }
                }
                ArchiveType.TAR_BZ2 -> {
                    setProgress(workDataOf(ModelManager.KEY_PHASE to ModelManager.PHASE_EXTRACT))
                    Archive.extractTarBz2(part, staging)
                    part.delete()
                }
            }
            val finalDir = mm.dir(spec)
            finalDir.deleteRecursively()
            if (!staging.renameTo(finalDir)) {
                staging.copyRecursively(finalDir, overwrite = true)
                staging.deleteRecursively()
            }
            mm.markInstalled(spec)
        } catch (e: Exception) {
            staging.deleteRecursively()
            return@withContext fail("Install failed: ${e.message}")
        }
        Result.success()
    }

    private suspend fun download(http: okhttp3.OkHttpClient, spec: ModelSpec, part: File) {
        val existing = if (part.exists()) part.length() else 0L
        val req = Request.Builder().url(spec.url).apply {
            if (existing > 0) header("Range", "bytes=$existing-")
        }.build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val append = resp.code == 206 && existing > 0
            val body = resp.body
            val total = if (append) existing + body.contentLength() else body.contentLength().takeIf { it > 0 } ?: spec.sizeBytes
            var done = if (append) existing else 0L
            var lastReport = 0L
            FileOutputStream(part, append).buffered(1 shl 16).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - lastReport > 512 * 1024) {
                            lastReport = done
                            setProgress(
                                workDataOf(
                                    ModelManager.KEY_PHASE to ModelManager.PHASE_DOWNLOAD,
                                    ModelManager.KEY_DONE to done,
                                    ModelManager.KEY_TOTAL to total,
                                )
                            )
                            runCatching { setForeground(foregroundInfo(spec, done.toFloat() / total)) }
                        }
                    }
                }
            }
        }
    }

    private fun fail(msg: String): Result =
        Result.failure(workDataOf(ModelManager.KEY_ERROR to msg, ModelManager.KEY_AT to System.currentTimeMillis()))

    private fun foregroundInfo(spec: ModelSpec, fraction: Float): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Model downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading ${spec.name}")
            .setProgress(100, (fraction * 100).toInt(), fraction <= 0f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        val notifId = 1000 + (spec.id.hashCode() and 0xfff)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notifId, n)
        }
    }

    private companion object {
        const val CHANNEL = "model_downloads"

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().buffered(1 shl 16).use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
