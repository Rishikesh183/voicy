package com.wisprflow.core.models

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException

object Archive {
    /**
     * Extracts a .tar.bz2 into [dest], stripping the single top-level directory that
     * sherpa-onnx archives use (with or without a leading "./"). Rejects path traversal.
     */
    fun extractTarBz2(archive: File, dest: File, onProgress: (Long) -> Unit = {}) {
        dest.mkdirs()
        val root = dest.canonicalFile
        archive.inputStream().buffered(1 shl 16).use { raw ->
            TarArchiveInputStream(BZip2CompressorInputStream(raw)).use { tar ->
                var written = 0L
                while (true) {
                    val entry = tar.nextEntry ?: break
                    val rel = stripTop(entry.name) ?: continue
                    val out = File(root, rel).canonicalFile
                    if (!out.path.startsWith(root.path + File.separator)) {
                        throw IOException("Blocked path traversal in archive: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else if (entry.isFile) {
                        out.parentFile?.mkdirs()
                        out.outputStream().buffered(1 shl 16).use { tar.copyTo(it) }
                        written += entry.size
                        onProgress(written)
                    }
                }
            }
        }
    }

    internal fun stripTop(name: String): String? {
        val parts = name.removePrefix("./").split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.size <= 1) return null
        return parts.drop(1).joinToString(File.separator)
    }
}
