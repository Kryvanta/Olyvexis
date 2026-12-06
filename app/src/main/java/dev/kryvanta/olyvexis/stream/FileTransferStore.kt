package dev.kryvanta.olyvexis.stream

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Sandboxed LAN file transfer directory (`externalFilesDir/transfer`) with strict filename sanitization
 * and best-effort mirroring into `Download/Olyvexis` via MediaStore.
 */
class FileTransferStore(context: Context) {
    private val appContext = context.applicationContext
    private val dir: File by lazy {
        File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "transfer").apply { mkdirs() }
    }

    companion object {
        private const val TAG = "Olyvexis/Files"
        const val MAX_UPLOAD_BYTES = 256L * 1024L * 1024L
        private const val MAX_LIST_ENTRIES = 100

        fun sanitizeFileName(raw: String): String? {
            val decoded = runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)
            val base = decoded.substringAfterLast('/').substringAfterLast('\\')
            val cleaned = buildString {
                for (ch in base) {
                    if (ch.code >= 32 && ch != '\u007f' && ch !in "<>:\"|?*") append(ch)
                }
            }.trim()
            if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return null
            if (cleaned.length <= 120) return cleaned
            val dot = cleaned.lastIndexOf('.')
            return if (dot in 1 until cleaned.length - 1) {
                val ext = cleaned.substring(dot)
                val stem = cleaned.substring(0, (120 - ext.length).coerceAtLeast(1))
                stem + ext
            } else {
                cleaned.take(120)
            }
        }
    }

    fun listFilesJson(): String {
        val files = dir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") }
            ?.sortedByDescending { it.lastModified() }
            ?.take(MAX_LIST_ENTRIES)
            .orEmpty()
        val arr = JSONArray()
        for (f in files) {
            arr.put(
                JSONObject()
                    .put("name", f.name)
                    .put("size", f.length())
                    .put("modified", f.lastModified()),
            )
        }
        return arr.toString()
    }

    fun resolveDownload(rawName: String): File? {
        val clean = sanitizeFileName(rawName) ?: return null
        val target = File(dir, clean)
        val rootPath = runCatching { dir.canonicalPath }.getOrNull() ?: return null
        val targetPath = runCatching { target.canonicalPath }.getOrNull() ?: return null
        if (!targetPath.startsWith(rootPath + File.separator)) return null
        return target.takeIf { it.isFile }
    }

    fun saveUpload(rawName: String, contentLength: Long, input: InputStream): Result<String> = runCatching {
        require(contentLength in 0..MAX_UPLOAD_BYTES) { "Upload exceeds 256 MB limit" }
        val clean = sanitizeFileName(rawName) ?: error("Invalid file name")
        val dest = uniqueFile(clean)
        val part = File(dir, "${dest.name}.part")
        var remaining = contentLength
        val buf = ByteArray(32 * 1024)
        try {
            part.outputStream().use { out ->
                while (remaining > 0) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n < 0) error("Unexpected end of upload stream")
                    out.write(buf, 0, n)
                    remaining -= n
                }
            }
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
        mirrorToDownloads(dest)
        dest.name
    }

    private fun uniqueFile(cleanName: String): File {
        var candidate = File(dir, cleanName)
        if (!candidate.exists()) return candidate
        val dot = cleanName.lastIndexOf('.')
        val stem = if (dot > 0) cleanName.substring(0, dot) else cleanName
        val ext = if (dot > 0) cleanName.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($index)$ext")
            index++
        }
        return candidate
    }

    private fun mirrorToDownloads(file: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Olyvexis")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = appContext.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Throwable) {
                resolver.delete(uri, null, null)
                throw e
            }
        }.onFailure { Log.d(TAG, "Could not mirror upload to Downloads", it) }
    }
}
