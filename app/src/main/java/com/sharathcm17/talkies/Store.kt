package com.sharathcm17.talkies

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

enum class Decoder(val label: String, val about: String) {
    HW("HW", "The phone's video chip only. Best for battery."),
    HW_PLUS("HW+", "Video chip, with a software fallback for formats it can't handle."),
    SW("SW", "Software only. Plays the most files, uses more battery."),
}
enum class OnLeave(val label: String) { PIP("Picture-in-picture"), SOUND("Keep the sound playing"), PAUSE("Pause") }

data class SubStyle(val size: Int = 16, val color: Int = 0xFFFFFF, val background: Boolean = false, val bold: Boolean = false)

/** Everything the app remembers, on the phone only. */
object Store {
    private lateinit var prefs: SharedPreferences
    private lateinit var seen: SharedPreferences

    /** Bumped when a watch position changes, so lists redraw. */
    var revision by mutableIntStateOf(0)
        private set
    var playlists by mutableStateOf(emptyMap<String, List<String>>())
        private set
    var sort by mutableStateOf(Sort.DATE)
        private set
    var decoder by mutableStateOf(Decoder.HW_PLUS)
        private set
    var onLeave by mutableStateOf(OnLeave.PIP)
        private set
    var subStyle by mutableStateOf(SubStyle())
        private set

    fun init(c: Context) {
        prefs = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
        seen = c.getSharedPreferences("positions", Context.MODE_PRIVATE)
        playlists = playlistsFrom(prefs.getString("playlists", "{}")!!)
        sort = Sort.entries[prefs.getInt("sort", 0)]
        decoder = Decoder.entries[prefs.getInt("decoder", 1)]
        onLeave = OnLeave.entries[prefs.getInt("leave", 0)]
        subStyle = SubStyle(prefs.getInt("subSize", 16), prefs.getInt("subColor", 0xFFFFFF), prefs.getBoolean("subBg", false), prefs.getBoolean("subBold", false))
    }

    fun position(path: String): Long? = if (seen.contains(path)) seen.getLong(path, 0) else null
    fun savePosition(path: String, ms: Long) { seen.edit { putLong(path, ms) }; revision++ }

    fun saveSort(s: Sort) { sort = s; prefs.edit { putInt("sort", s.ordinal) } }
    fun saveDecoder(d: Decoder) { decoder = d; prefs.edit { putInt("decoder", d.ordinal) } }
    fun saveOnLeave(l: OnLeave) { onLeave = l; prefs.edit { putInt("leave", l.ordinal) } }
    fun saveSubStyle(s: SubStyle) {
        subStyle = s
        prefs.edit { putInt("subSize", s.size); putInt("subColor", s.color); putBoolean("subBg", s.background); putBoolean("subBold", s.bold) }
    }
    fun savePlaylists(p: Map<String, List<String>>) { playlists = p; prefs.edit { putString("playlists", playlistsToJson(p)) } }
    fun addToPlaylist(name: String, path: String) =
        savePlaylists(playlists + (name to (playlists[name].orEmpty() - path + path)))
}
