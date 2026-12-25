package com.sharathcm17.talkies

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.RendererDiscoverer
import org.videolan.libvlc.RendererItem
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.util.concurrent.Executors

/** The player: one queue, one libVLC instance, and the TV it may be casting to. Main thread only. */
object Engine {
    private lateinit var app: Application
    private var vlc: LibVLC? = null
    private var player: MediaPlayer? = null
    private var layout: VLCVideoLayout? = null
    private var openFile: ParcelFileDescriptor? = null
    /** A video was opened but its screen isn't up yet. */
    private var waiting = false
    private val main = Handler(Looper.getMainLooper())
    /** Stopping can block on a slow TV, so it never runs on the main thread. */
    private val worker = Executors.newSingleThreadExecutor()

    var queue by mutableStateOf(emptyList<MediaItem>()); private set
    var index by mutableIntStateOf(0); private set
    val current get() = queue.getOrNull(index)
    var playing by mutableStateOf(false); private set
    var buffering by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var ended by mutableStateOf(false); private set
    var position by mutableLongStateOf(0); private set
    var duration by mutableLongStateOf(0); private set
    var videoSize by mutableStateOf<Size?>(null); private set
    var speed by mutableFloatStateOf(1f); private set
    var subDelayMs by mutableLongStateOf(0); private set
    var scale by mutableStateOf(MediaPlayer.ScaleType.SURFACE_BEST_FIT); private set
    var tvs by mutableStateOf(emptyList<RendererItem>()); private set
    var tv by mutableStateOf<RendererItem?>(null); private set

    /** The notification follows playback through this. */
    var onChange: () -> Unit = {}

    fun init(a: Application) {
        app = a
        a.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { if (tv == null) pause() }
        }, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    private fun player(): MediaPlayer = player ?: run {
        val s = Store.subStyle
        val v = LibVLC(app, arrayListOf(
            "--no-sub-autodetect-file", "--no-metadata-network-access",
            "--freetype-rel-fontsize=${s.size}", "--freetype-color=${s.color}",
            "--freetype-background-opacity=${if (s.background) 160 else 0}",
            if (s.bold) "--freetype-bold" else "--no-freetype-bold",
        ))
        MediaPlayer(v).also {
            vlc = v; player = it
            it.setEventListener(::onEvent)
            layout?.let { l -> it.attachViews(l, null, true, false) }
        }
    }

    private fun onEvent(e: MediaPlayer.Event) {
        if (waiting) return // late news about the previous file
        when (e.type) {
            MediaPlayer.Event.Playing -> { playing = true; failed = false; buffering = false; player?.rate = speed; onChange() }
            MediaPlayer.Event.Paused -> { playing = false; remember(); onChange() }
            MediaPlayer.Event.Buffering -> buffering = e.buffering < 100f
            MediaPlayer.Event.LengthChanged -> { duration = e.lengthChanged; onChange() }
            MediaPlayer.Event.TimeChanged -> {
                if (e.timeChanged / 5_000 != position / 5_000) remember()
                position = e.timeChanged
            }
            MediaPlayer.Event.Vout -> player?.currentVideoTrack?.let {
                val turned = it.orientation >= IMedia.VideoTrack.Orientation.LeftTop
                if (it.width > 0) videoSize = if (turned) Size(it.height, it.width) else Size(it.width, it.height)
            }
            MediaPlayer.Event.EncounteredError -> { failed = true; playing = false; buffering = false; onChange() }
            MediaPlayer.Event.EndReached -> {
                playing = false
                current?.let { Store.savePosition(it.path, 0) }
                if (index < queue.lastIndex) skip(1) else { ended = true; onChange() }
            }
        }
    }

    private fun remember() { current?.let { if (position > 0) Store.savePosition(it.path, position) } }

    fun open(items: List<MediaItem>, at: Int) {
        remember()
        queue = items
        index = at
        waiting = items[at].isVideo && layout == null
        pausedByLeaving = false
        if (!waiting) load(at)
        app.startForegroundService(Intent(app, PlaybackService::class.java))
    }

    private fun load(i: Int, from: Long? = null) {
        index = i
        val item = queue[i]
        val start = from ?: resumeAt(Store.position(item.path) ?: 0, item.durationMs)
        position = start; duration = item.durationMs; failed = false; ended = false; buffering = true
        if (from == null) { videoSize = null; subDelayMs = 0 }
        if (Store.position(item.path) == null) Store.savePosition(item.path, 0)
        val p = player()
        val media = try { media(item) } catch (_: Exception) { failed = true; buffering = false; return }
        val d = Store.decoder
        media.setHWDecoderEnabled(d != Decoder.SW, d == Decoder.HW)
        if (d == Decoder.HW_PLUS) { media.addOption(":no-mediacodec-dr"); media.addOption(":no-omxil-dr") }
        if (start > 0) media.addOption(":start-time=${start / 1000.0}")
        val f = File(item.path)
        media.addOption(":sub-track=0") // show the first subtitle track without being asked
        sidecars(f.name, f.parentFile?.list()?.toList().orEmpty()).forEach {
            media.addSlave(IMedia.Slave(IMedia.Slave.Type.Subtitle, 4, Uri.fromFile(File(f.parentFile, it)).toString()))
        }
        p.media = media
        media.release()
        requestFocus()
        p.play()
        onChange()
    }

    private fun media(item: MediaItem): Media {
        openFile?.close(); openFile = null
        if (!item.path.startsWith("content:")) return Media(vlc, item.path)
        openFile = app.contentResolver.openFileDescriptor(Uri.parse(item.path), "r")
        return Media(vlc, openFile!!.fileDescriptor)
    }

    fun toggle() = when {
        playing -> pause()
        ended -> load(index, 0)
        failed -> load(index)
        else -> { requestFocus(); player?.play(); Unit }
    }
    fun pause() { if (playing) player?.pause() }
    fun seek(ms: Long) {
        if (ended) return load(index, ms)
        position = ms; player?.time = ms; onChange()
    }
    fun skip(by: Int) { if (index + by in queue.indices) { if (!ended && duration > 0 && position < duration - 1000) remember(); load(index + by) } }

    fun changeSpeed(r: Float) { speed = r; player?.rate = r; onChange() }
    fun changeScale(s: MediaPlayer.ScaleType) { scale = s; player?.videoScale = s }
    fun setDecoder(d: Decoder) { Store.saveDecoder(d); if (current != null) restart() }
    fun setSubStyle(s: SubStyle) { Store.saveSubStyle(s); if (current != null && tv == null) { drop(); load(index, position) } }

    /** Reload the same file at the same place. */
    private fun restart() { val at = position; player?.stop(); load(index, at) }

    fun audioTracks() = player?.audioTracks.orEmpty().toList()
    fun audioTrack() = player?.audioTrack ?: -1
    fun setAudioTrack(id: Int) { player?.audioTrack = id }
    fun subTracks() = player?.spuTracks.orEmpty().toList()
    fun subTrack() = player?.spuTrack ?: -1
    fun setSubTrack(id: Int) { player?.spuTrack = id }
    fun setSubDelay(ms: Long) { subDelayMs = ms; player?.setSpuDelay(ms * 1000) }
    fun addSubtitle(f: File) { player?.addSlave(IMedia.Slave.Type.Subtitle, Uri.fromFile(f), true) }

    fun attach(l: VLCVideoLayout) {
        layout = l
        player?.let { it.attachViews(l, null, true, false); it.setVideoTrackEnabled(true); it.videoScale = scale }
        if (waiting) { waiting = false; load(index) }
        else if (pausedByLeaving) { requestFocus(); player?.play() }
        // Redraw a picture the user had paused, once the new surface exists.
        else if (current != null && !playing) main.postDelayed({ if (layout === l && !playing && !ended && tv == null) player?.time = position }, 500)
        pausedByLeaving = false
    }
    private var pausedByLeaving = false
    fun pauseForLeaving() { pausedByLeaving = playing; pause() }

    fun detach() {
        if (layout == null) return
        layout = null
        player?.let { if (playing) it.setVideoTrackEnabled(false); it.detachViews() }
    }

    fun stop() {
        remember()
        waiting = false; pausedByLeaving = false
        queue = emptyList(); index = 0; playing = false; buffering = false; position = 0; duration = 0; videoSize = null
        drop()
        stopSearch()
        focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null
        onChange()
    }

    private fun drop() {
        val p = player; val v = vlc; val f = openFile
        player = null; vlc = null; openFile = null; tv = null; tvs = emptyList()
        if (p == null) return
        p.setEventListener(null)
        p.detachViews()
        worker.execute { p.stop(); p.release(); v?.release(); f?.close() }
    }

    // --- Casting -----------------------------------------------------------------------------

    private var searches = emptyList<RendererDiscoverer>()
    private var multicast: WifiManager.MulticastLock? = null

    fun startSearch() {
        if (searches.isNotEmpty()) return
        player()
        multicast = app.getSystemService(WifiManager::class.java).createMulticastLock("cast").apply { acquire() }
        searches = RendererDiscoverer.list(vlc).orEmpty().map { d ->
            RendererDiscoverer(vlc, d.name).apply {
                setEventListener { e ->
                    when (e.type) {
                        RendererDiscoverer.Event.ItemAdded -> { e.item.retain(); tvs = tvs + e.item }
                        RendererDiscoverer.Event.ItemDeleted -> tvs = tvs.filter { it != e.item }
                    }
                }
                start()
            }
        }
    }

    /** Kept running while casting, because the TV handle belongs to the search. */
    fun stopSearch() {
        if (tv != null) return
        searches.forEach { it.setEventListener(null); it.stop(); it.release() }
        searches = emptyList(); tvs = emptyList()
        multicast?.release(); multicast = null
    }

    /** Move playback to [target], or back to the phone when null, from the same position. */
    fun castTo(target: RendererItem?) {
        val p = player ?: return
        val at = position
        tv = target; buffering = true
        worker.execute {
            p.stop()
            p.setRenderer(target)
            main.post { if (player === p && current != null) load(index, at) }
        }
    }

    // --- Sharing the speaker with other apps ---------------------------------------------------

    private val audio get() = app.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null
    private fun requestFocus() {
        if (tv != null) return
        val r = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener { if (it < 0 && it != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK && tv == null) pause() }
            .build().also { focus = it }
        audio.requestAudioFocus(r)
    }
}
