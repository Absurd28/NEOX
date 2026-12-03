package org.neox.browser

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.InputStream
import java.net.URLDecoder

/**
 * Files the user downloads. Android 10 and later: the phone's Downloads folder (MediaStore, no
 * permission needed). Android 8 and 9: NEOX's own Downloads folder, so NEOX never asks for storage.
 */
class Downloads(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Start saving [response]; [done] gets a short note for the user when it has finished. */
    fun save(response: WebResponse, done: (String) -> Unit): String {
        val name = fileName(response.headers["Content-Disposition"] ?: response.headers["content-disposition"],
            response.uri, response.headers["Content-Type"] ?: response.headers["content-type"])
        val body = response.body ?: return "Nothing to download from this link."
        scope.launch {
            val note = withContext(Dispatchers.IO) {
                try { write(name, body); "Saved $name to Downloads." }
                catch (e: Exception) { "Couldn't save $name: ${e.message ?: e.javaClass.simpleName}" }
                finally { try { body.close() } catch (_: Exception) {} }
            }
            done(note)
        }
        return "Downloading $name…"
    }

    private fun write(name: String, body: InputStream) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Android didn't give NEOX a place in Downloads")
            try {
                resolver.openOutputStream(uri)!!.use { body.copyTo(it) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "Downloads")
            dir.mkdirs()
            File(dir, unique(dir, name)).outputStream().use { body.copyTo(it) }
        }
    }

    private fun unique(dir: File, name: String): String {
        if (!File(dir, name).exists()) return name
        val base = name.substringBeforeLast('.', name)
        val ext = if ('.' in name) "." + name.substringAfterLast('.') else ""
        return generateSequence(1) { it + 1 }.map { "$base ($it)$ext" }.first { !File(dir, it).exists() }
    }

    companion object {
        /** The file name a download gets: from Content-Disposition, else the address, else "download". */
        fun fileName(disposition: String?, uri: String, mime: String?): String {
            var name: String? = null
            if (disposition != null) {
                val star = Regex("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;]+)").find(disposition)?.groupValues?.get(1)
                val plain = Regex("filename\\s*=\\s*\"?([^\";]+)\"?").find(disposition)?.groupValues?.get(1)
                name = star?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() } ?: plain
            }
            if (name.isNullOrBlank()) {
                // the last part of the address's path (decoded); a bare site address gives none
                name = runCatching { java.net.URI(uri).path }.getOrNull()?.trimEnd('/')?.substringAfterLast('/')
            }
            // no folders, no hidden files, nothing Android can't store
            var clean = name.orEmpty().substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[\\x00-\\x1f<>:\"|?*]"), "_").trim().trimStart('.')
            if (clean.isEmpty()) clean = "download"
            if ('.' !in clean && mime != null) {
                val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime.substringBefore(';').trim())
                if (ext != null) clean += ".$ext"
            }
            return clean.take(120)
        }
    }
}
