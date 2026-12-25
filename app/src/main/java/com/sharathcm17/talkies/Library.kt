package com.sharathcm17.talkies

import android.content.Context
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Reads the phone's own media index. */
object Library {
    fun uri(m: MediaItem): Uri = Uri.withAppendedPath(
        if (m.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, m.id.toString())

    suspend fun load(c: Context): List<MediaItem> = withContext(Dispatchers.IO) { query(c, true) + query(c, false) }

    @Suppress("DEPRECATION") // DATA is still the only way to get a path, which the player needs.
    private fun query(c: Context, video: Boolean): List<MediaItem> {
        val cols = arrayOf("_id", MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.ARTIST)
        val table = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        return c.contentResolver.query(table, cols, null, null, null)?.use { q ->
            buildList {
                while (q.moveToNext()) {
                    val path = q.getString(1) ?: continue
                    val artist = q.getString(6).orEmpty().takeIf { it != MediaStore.UNKNOWN_STRING }.orEmpty()
                    add(MediaItem(q.getLong(0), path, q.getString(2) ?: File(path).name, File(path).parentFile?.name.orEmpty(),
                        q.getLong(3), q.getLong(4), q.getLong(5), video, if (video) "" else artist))
                }
            }
        }.orEmpty()
    }

    private val thumbs = object : LruCache<String, ImageBitmap>(48 shl 20) {
        override fun sizeOf(k: String, v: ImageBitmap) = v.width * v.height * 4
    }
    private val io = Dispatchers.IO.limitedParallelism(3)

    fun cachedThumb(m: MediaItem): ImageBitmap? = thumbs.get(m.path)
    suspend fun thumb(c: Context, m: MediaItem): ImageBitmap? = withContext(io) {
        thumbs.get(m.path) ?: try {
            val size = Size(320, 180)
            val b: Bitmap = if (m.id >= 0) c.contentResolver.loadThumbnail(uri(m), size, null) else ThumbnailUtils.createVideoThumbnail(File(m.path), size, null)
            b.asImageBitmap().also { thumbs.put(m.path, it) }
        } catch (_: IOException) { null }
    }
}
