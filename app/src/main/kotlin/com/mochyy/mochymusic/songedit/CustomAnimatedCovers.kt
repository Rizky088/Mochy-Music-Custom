package com.mochyy.mochymusic.songedit

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.mochyy.mochymusic.canvas.CanvasArtwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

@Serializable
data class CustomAnimatedCover(
    val squareUri: String? = null,
    val tallUri: String? = null,
) {
    val isEmpty: Boolean get() = squareUri.isNullOrBlank() && tallUri.isNullOrBlank()

    fun toCanvasArtwork(): CanvasArtwork? =
        if (isEmpty) null else CanvasArtwork(animated = squareUri ?: tallUri, tallAnimated = tallUri)
}

object CustomAnimatedCovers {
    private const val FolderName = "custom_animated_covers"
    private const val IndexName = "index.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), CustomAnimatedCover.serializer())
    private val lock = Any()

    @Volatile
    private var loaded = false
    private val _all = MutableStateFlow<Map<String, CustomAnimatedCover>>(emptyMap())
    val all: StateFlow<Map<String, CustomAnimatedCover>> = _all.asStateFlow()

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val indexFile = File(folder(context), IndexName)
            val parsed = runCatching {
                if (indexFile.isFile) json.decodeFromString(serializer, indexFile.readText()) else emptyMap()
            }.getOrDefault(emptyMap())
            val cleaned = parsed.mapValues { (_, entry) ->
                entry.copy(
                    squareUri = entry.squareUri?.takeIf { fileExists(it) },
                    tallUri = entry.tallUri?.takeIf { fileExists(it) },
                )
            }.filterValues { !it.isEmpty }
            _all.value = cleaned
            loaded = true
        }
    }

    fun get(context: Context, songId: String): CustomAnimatedCover? {
        ensureLoaded(context)
        return _all.value[songId]
    }

    suspend fun set(context: Context, songId: String, tall: Boolean, picked: Uri): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        ensureLoaded(app)
        val ext = detectExtension(app, picked)
        val slot = if (tall) "3x4" else "1x1"
        val outFile = File(folder(app), "${safe(songId)}_${slot}_${System.currentTimeMillis()}$ext")
        val copied = runCatching {
            app.contentResolver.openInputStream(picked)?.use { input ->
                outFile.outputStream().buffered().use { output -> input.copyTo(output) }
                outFile.length() > 0L
            } == true
        }.getOrDefault(false)

        if (!copied) {
            runCatching { outFile.delete() }
            return@withContext false
        }

        val uriStr = Uri.fromFile(outFile).toString()
        synchronized(lock) {
            val prev = _all.value[songId]
            val oldUri = if (tall) prev?.tallUri else prev?.squareUri
            val next = if (tall) {
                (prev ?: CustomAnimatedCover()).copy(tallUri = uriStr)
            } else {
                (prev ?: CustomAnimatedCover()).copy(squareUri = uriStr)
            }
            val updated = _all.value.toMutableMap().apply { put(songId, next) }
            _all.value = updated
            persistLocked(app, updated)
            deleteUriFile(oldUri)
        }
        true
    }

    suspend fun clear(context: Context, songId: String, tall: Boolean) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        ensureLoaded(app)
        synchronized(lock) {
            val prev = _all.value[songId] ?: return@synchronized
            val oldUri = if (tall) prev.tallUri else prev.squareUri
            val next = if (tall) prev.copy(tallUri = null) else prev.copy(squareUri = null)
            val updated = _all.value.toMutableMap()
            if (next.isEmpty) updated.remove(songId) else updated[songId] = next
            _all.value = updated
            persistLocked(app, updated)
            deleteUriFile(oldUri)
        }
    }

    private fun persistLocked(context: Context, map: Map<String, CustomAnimatedCover>) {
        runCatching {
            val target = File(folder(context), IndexName)
            val tmp = File(target.parentFile, "$IndexName.tmp")
            tmp.writeText(json.encodeToString(serializer, map))
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun folder(context: Context): File = File(context.applicationContext.filesDir, FolderName).apply { mkdirs() }

    private fun safe(songId: String): String = songId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun fileExists(uriStr: String): Boolean {
        val path = runCatching { Uri.parse(uriStr).path }.getOrNull() ?: return false
        return File(path).isFile
    }

    private fun deleteUriFile(uriStr: String?) {
        if (uriStr.isNullOrBlank()) return
        runCatching { Uri.parse(uriStr).path?.let { File(it).delete() } }
    }

    private fun detectExtension(context: Context, uri: Uri): String {
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull().orEmpty().lowercase(Locale.ROOT)
        return when {
            "gif" in mime || name.endsWith(".gif") -> ".gif"
            "webp" in mime || name.endsWith(".webp") -> ".webp"
            "webm" in mime || name.endsWith(".webm") -> ".webm"
            "matroska" in mime || name.endsWith(".mkv") -> ".mkv"
            "quicktime" in mime || name.endsWith(".mov") -> ".mov"
            else -> ".mp4"
        }
    }
}
