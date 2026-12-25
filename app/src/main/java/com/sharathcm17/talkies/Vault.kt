package com.sharathcm17.talkies

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.File
import java.io.IOException

/** The private folder: files moved into the app's own storage, behind a PIN. */
object Vault {
    private lateinit var app: Application
    private lateinit var dir: File
    private val prefs get() = app.getSharedPreferences("vault", Context.MODE_PRIVATE)
    var unlocked by mutableStateOf(false); private set

    fun init(a: Application) { app = a; dir = File(a.filesDir, "private").apply { mkdirs() } }
    val hasPin get() = prefs.contains("hash")
    fun owns(m: MediaItem) = m.path.startsWith(dir.path + "/")
    fun lock() { unlocked = false }

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        prefs.edit(commit = true) { putString("salt", b64(salt)); putString("hash", b64(hashPin(pin, salt))); putInt("fails", 0) }
        unlocked = true
    }

    fun waitMs() = (prefs.getLong("until", 0) - System.currentTimeMillis()).coerceIn(0, 3_600_000)

    /** Counted before checking, so killing the app mid-check gains nothing. */
    fun tryPin(pin: String): Boolean {
        if (waitMs() > 0) return false
        val fails = prefs.getInt("fails", 0) + 1
        prefs.edit(commit = true) { putInt("fails", fails); putLong("until", System.currentTimeMillis() + pinDelayMs(fails)) }
        val ok = hashPin(pin, Base64.decode(prefs.getString("salt", ""), Base64.NO_WRAP))
            .contentEquals(Base64.decode(prefs.getString("hash", ""), Base64.NO_WRAP))
        if (ok) { prefs.edit(commit = true) { putInt("fails", 0); putLong("until", 0) }; unlocked = true }
        return ok
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun mime(f: File) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "video/*"

    fun items() = dir.listFiles().orEmpty().filter { it.extension != "part" }.map {
        MediaItem(-1, it.path, it.name, "Private", 0, it.length(), it.lastModified() / 1000, !mime(it).startsWith("audio"))
    }

    /** Step 1 of moving in: copy. The original goes only once the user confirms Android's delete prompt. */
    fun copyIn(m: MediaItem): File {
        val from = File(m.path)
        if (dir.usableSpace < from.length() + (100L shl 20)) throw IOException("Not enough free space to move this file.")
        val to = File(dir, uniqueName(m.name) { File(dir, it).exists() })
        val part = File(dir, "${to.name}.part")
        try {
            from.copyTo(part, overwrite = true)
            if (part.length() != from.length() || !part.renameTo(to)) throw IOException("The copy didn't finish. The original is untouched.")
        } catch (e: IOException) { part.delete(); throw e }
        return to
    }

    /** Move a file back to Movies/Talkies or Music/Talkies. */
    fun restore(m: MediaItem) {
        val from = File(m.path)
        val table = if (m.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val folder = if (m.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC
        val r = app.contentResolver
        val uri = r.insert(table, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, m.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime(from))
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Talkies")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException("Android refused to create the file.")
        try {
            val copied = r.openOutputStream(uri)!!.use { out -> from.inputStream().use { it.copyTo(out) } }
            if (copied != from.length()) throw IOException("The copy didn't finish.")
            r.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) { r.delete(uri, null, null); throw e }
        from.delete()
    }

    fun delete(m: MediaItem) { File(m.path).delete() }
}
