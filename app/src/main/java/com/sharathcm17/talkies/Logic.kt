package com.sharathcm17.talkies

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** One playable file. [id] is the MediaStore id, or -1 for private and externally opened files. */
data class MediaItem(
    val id: Long, val path: String, val name: String, val folder: String,
    val durationMs: Long, val size: Long, val addedSec: Long, val isVideo: Boolean,
    val artist: String = "",
)

enum class Sort(val label: String) { DATE("Newest first"), NAME("Name"), SIZE("Largest first"), DURATION("Longest first") }

fun formatTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun formatSize(b: Long) = if (b >= 1L shl 30) "%.1f GB".format(b / (1 shl 30).toDouble()) else "%d MB".format(maxOf(1, b shr 20))

private val chunk = Regex("\\d+|\\D+")

/** "Ep 2" sorts before "Ep 10". */
val naturalOrder = Comparator<String> { a, b ->
    val x = chunk.findAll(a.lowercase()).map { it.value }.toList()
    val y = chunk.findAll(b.lowercase()).map { it.value }.toList()
    x.zip(y).firstNotNullOfOrNull { (p, q) ->
        val c = if (p[0].isDigit() && q[0].isDigit()) p.toBigInteger().compareTo(q.toBigInteger()) else p.compareTo(q)
        c.takeIf { it != 0 }
    } ?: x.size.compareTo(y.size)
}

fun List<MediaItem>.sortedFor(s: Sort) = when (s) {
    Sort.NAME -> sortedWith(compareBy(naturalOrder) { it.name })
    Sort.DATE -> sortedByDescending { it.addedSec }
    Sort.SIZE -> sortedByDescending { it.size }
    Sort.DURATION -> sortedByDescending { it.durationMs }
}

fun List<MediaItem>.search(q: String): List<MediaItem> {
    val words = q.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return filter { m -> words.all { "${m.name} ${m.folder} ${m.artist}".contains(it, ignoreCase = true) } }
}

fun isNew(addedSec: Long, watchedMs: Long?, nowSec: Long) = watchedMs == null && nowSec - addedSec < 7 * 86_400

/** Start over within the first 5 s, or in the last 5% (at least 5 s) where only credits remain. */
fun resumeAt(savedMs: Long, durationMs: Long) =
    if (savedMs < 5_000 || durationMs > 0 && savedMs > durationMs - maxOf(5_000, durationMs / 20)) 0 else savedMs

/** A full-width swipe moves 90 seconds. */
fun seekTarget(fromMs: Long, fraction: Float, durationMs: Long) =
    (fromMs + Math.round(fraction * 90_000.0)).coerceIn(0, maxOf(0, durationMs))

fun level(start: Float, delta: Float) = (start + delta).coerceIn(0f, 1f)

val subtitleTypes = setOf("srt", "ass", "ssa", "vtt", "sub", "smi", "ttml", "sup")

fun sidecars(video: String, siblings: List<String>): List<String> {
    val base = video.substringBeforeLast('.')
    return siblings.filter { it.substringAfterLast('.', "").lowercase() in subtitleTypes && it.startsWith("$base.", ignoreCase = true) }
}

fun uniqueName(name: String, taken: (String) -> Boolean): String {
    if (!taken(name)) return name
    val dot = name.lastIndexOf('.').let { if (it <= 0) name.length else it }
    return generateSequence(1) { it + 1 }.map { "${name.take(dot)} ($it)${name.drop(dot)}" }.first { !taken(it) }
}

fun pinDelayMs(failures: Int) = if (failures < 5) 0L else (30_000L shl (failures - 5).coerceAtMost(10)).coerceAtMost(3_600_000)

fun hashPin(pin: String, salt: ByteArray): ByteArray =
    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)).encoded

/** Kids lock opens after tapping the corners clockwise from the top left. Returns corners done so far. */
fun cornerProgress(done: Int, x: Float, y: Float, w: Float, h: Float): Int {
    val left = x < w * 0.2f; val right = x > w * 0.8f; val top = y < h * 0.3f; val bottom = y > h * 0.7f
    val corner = when { left && top -> 0; right && top -> 1; right && bottom -> 2; left && bottom -> 3; else -> -1 }
    return if (corner == done) done + 1 else if (corner == 0) 1 else 0
}

fun playlistsToJson(p: Map<String, List<String>>) =
    JSONObject().apply { p.forEach { (k, v) -> put(k, JSONArray(v)) } }.toString()

fun playlistsFrom(s: String): Map<String, List<String>> = try {
    val o = JSONObject(s)
    o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> List(a.length()) { a.getString(it) } } }
} catch (_: JSONException) { emptyMap() }
