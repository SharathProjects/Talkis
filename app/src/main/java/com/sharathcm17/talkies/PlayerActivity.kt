package com.sharathcm17.talkies

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Rational
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import org.videolan.libvlc.MediaPlayer.ScaleType
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.io.IOException
import kotlin.math.abs

private enum class Panel(val title: String) { SUBS("Subtitles"), AUDIO("Audio"), SPEED("Speed"), DECODER("Decoder"), CAST("Play on TV") }

private val shapes = linkedMapOf(
    ScaleType.SURFACE_BEST_FIT to "Fit", ScaleType.SURFACE_FIT_SCREEN to "Crop", ScaleType.SURFACE_FILL to "Stretch",
    ScaleType.SURFACE_16_9 to "16:9", ScaleType.SURFACE_4_3 to "4:3", ScaleType.SURFACE_ORIGINAL to "100%",
)

class PlayerActivity : ComponentActivity() {
    private lateinit var video: VLCVideoLayout
    private var pip by mutableStateOf(false)
    private var kidsLock by mutableStateOf(false)
    private var controls by mutableStateOf(true)
    private var turned = false

    private val pickSubtitle = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::loadSubtitle) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        video = VLCVideoLayout(this)
        if (b == null) openFrom(intent)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Engine.current?.let(Vault::owns) == true) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent { TalkiesTheme(darkTheme = true) { Player() } }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i); openFrom(i)
        if (Engine.current?.let(Vault::owns) == true) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun openFrom(i: Intent) {
        val uri = i.data
        if (i.action == Intent.ACTION_VIEW && uri?.scheme == "content") {
            Engine.open(listOf(MediaItem(-1, uri.toString(), nameOf(uri), "", 0, 0, 0, i.type?.startsWith("audio") != true)), 0)
        } else if (Engine.current == null) finish()
    }

    private fun nameOf(u: Uri) = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Video"

    private fun loadSubtitle(u: Uri) {
        val name = File(nameOf(u)).name
        if (name.substringAfterLast('.', "").lowercase() !in subtitleTypes) return toast("That isn't a subtitle file. Pick an .srt, .ass, .ssa, .vtt or .sub file.")
        try {
            val f = File(File(cacheDir, "subs").apply { mkdirs() }, name)
            contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
            Engine.addSubtitle(f)
        } catch (_: IOException) { toast("Couldn't read that file.") }
    }

    override fun onStart() {
        super.onStart(); Engine.attach(video); controls = true
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onStop() {
        val keep = Engine.tv != null || Engine.current?.isVideo == false || Store.onLeave == OnLeave.SOUND
        if (!keep) Engine.pauseForLeaving()
        Engine.detach()
        super.onStop()
    }

    private fun leave() {
        if (Engine.tv == null && Engine.current?.isVideo != false) Engine.stop()
        finish()
    }

    // --- Picture-in-picture -------------------------------------------------------------------

    private fun enterPip() {
        val s = Engine.videoSize ?: return
        val ratio = (s.width.toFloat() / s.height).coerceIn(0.42f, 2.39f)
        enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational((ratio * 1000).toInt(), 1000)).build())
    }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Store.onLeave == OnLeave.PIP && Engine.playing && Engine.tv == null && !kidsLock) enterPip()
    }
    override fun onPictureInPictureModeChanged(on: Boolean, c: Configuration) { super.onPictureInPictureModeChanged(on, c); pip = on }

    // --- Brightness, volume, kids lock ----------------------------------------------------------

    private val audio get() = getSystemService(AudioManager::class.java)
    private var volume: Float
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        set(v) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(v * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0)
    private var brightness: Float
        get() = window.attributes.screenBrightness.takeIf { it >= 0 } ?: (Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)
        set(v) { window.attributes = window.attributes.apply { screenBrightness = v.coerceAtLeast(0.01f) } }

    private fun lockForKids(on: Boolean) { kidsLock = on; if (on) startLockTask() else stopLockTask() }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun turn(landscape: Boolean) {
        requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    // --- Screen -------------------------------------------------------------------------------

    @Composable
    private fun Player() {
        val item = Engine.current
        var panel by remember { mutableStateOf<Panel?>(null) }
        var hint by remember { mutableStateOf<String?>(null) }
        var zoom by remember { mutableFloatStateOf(1f) }
        var pan by remember { mutableStateOf(Offset.Zero) }
        var touched by remember { mutableIntStateOf(0) }

        LaunchedEffect(item == null) { if (item == null) finish() }
        LaunchedEffect(Engine.videoSize) { Engine.videoSize?.let { if (!turned) turn(it.width >= it.height) } }
        LaunchedEffect(item?.path) { zoom = 1f; pan = Offset.Zero }
        LaunchedEffect(controls, touched, Engine.playing, panel) { if (controls && Engine.playing && panel == null && Engine.tv == null && item?.isVideo == true) { delay(4_000); controls = false } }
        LaunchedEffect(Engine.ended) { if (Engine.ended) controls = true }
        LaunchedEffect(hint) { if (hint != null) { delay(900); hint = null } }
        BackHandler { when { kidsLock -> {}; panel != null -> panel = null; else -> leave() } }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView({ video }, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y })
            if (pip) return@Box
            if (kidsLock) { KidsLock(); return@Box }

            Box(Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { if (panel != null) panel = null else controls = !controls },
                        onDoubleTap = { at ->
                            when {
                                at.x < size.width * 0.35f -> { Engine.seek(seekTarget(Engine.position, -1f / 9, Engine.duration)); hint = "−10 s" }
                                at.x > size.width * 0.65f -> { Engine.seek(seekTarget(Engine.position, 1f / 9, Engine.duration)); hint = "+10 s" }
                                else -> Engine.toggle()
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val edge = 32.dp.toPx() // leave the system's own edge swipes alone
                        val fromEdge = down.position.y < edge || down.position.y > size.height - edge
                        var mode = 0 // 1 seek, 2 brightness, 3 volume, 4 zoom
                        val startAt = Engine.position
                        var startLevel = 0f
                        var target = startAt
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.changes.none { it.pressed }) break
                            if (e.changes.count { it.pressed } > 1 && mode != 1) mode = 4
                            val move = e.changes.first().position - down.position
                            if (mode == 0 && !fromEdge && move.getDistance() > viewConfiguration.touchSlop * 1.5f) {
                                mode = if (abs(move.x) > abs(move.y)) 1 else if (down.position.x < size.width / 2) 2 else 3
                                startLevel = if (mode == 2) brightness else volume
                            }
                            when (mode) {
                                1 -> if (Engine.duration > 0) { target = seekTarget(startAt, move.x / size.width, Engine.duration); hint = "${formatTime(target)}  (${if (target >= startAt) "+" else "−"}${formatTime(abs(target - startAt))})" }
                                2 -> { brightness = level(startLevel, -move.y / size.height); hint = "Brightness ${(brightness * 100).toInt()}%" }
                                3 -> { val v = level(startLevel, -move.y / size.height); volume = v; hint = "Volume ${(v * 100).toInt()}%" }
                                4 -> {
                                    zoom = (zoom * e.calculateZoom()).coerceIn(1f, 5f)
                                    val mx = size.width * (zoom - 1) / 2; val my = size.height * (zoom - 1) / 2
                                    val p = pan + e.calculatePan()
                                    pan = Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
                                    hint = "Zoom ${(zoom * 100).toInt()}%"
                                }
                            }
                            if (mode != 0) e.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                        if (mode == 1 && Engine.duration > 0) Engine.seek(target)
                    }
                })

            Status(item)
            hint?.let { Text(it, Modifier.align(Alignment.Center).background(Color(0xB3000000), RoundedCornerShape(10.dp)).padding(horizontal = 18.dp, vertical = 10.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium) }
            if (controls) Controls(item) { panel = it; touched++ }
            panel?.let { SidePanel(it) { panel = null } }
        }
    }

    @Composable
    private fun BoxScope.Status(item: MediaItem?) {
        val tv = Engine.tv
        Column(Modifier.align(Alignment.Center).padding(horizontal = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                Engine.failed && tv != null -> Message("Couldn't play on ${tv.displayName}", "Check that the TV is on, on the same Wi-Fi and connected to the internet, then try again.")
                Engine.failed -> Message("This file won't play", if (Store.decoder == Decoder.SW) "It may be damaged or incomplete." else "Try the SW decoder from the top bar.")
                tv != null -> Message("Playing on ${tv.displayName}", "Control it from here.")
                item?.isVideo == false -> Icon(Icons.Rounded.MusicNote, null, Modifier.size(96.dp), tint = Marigold)
                Engine.buffering && !Engine.playing -> CircularProgressIndicator()
            }
        }
    }

    @Composable
    private fun Message(title: String, body: String) {
        Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(body, Modifier.padding(top = 4.dp, bottom = 90.dp), color = Color(0xFFC2CCC7), textAlign = TextAlign.Center)
    }

    @Composable
    private fun BoxScope.Controls(item: MediaItem?, open: (Panel) -> Unit) {
        val shade = Color(0x99000000)
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(shade).windowInsetsPadding(WindowInsets.displayCutout).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { leave() }
            Text(item?.name?.substringBeforeLast('.').orEmpty(), Modifier.weight(1f).padding(horizontal = 8.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            TextButton({ open(Panel.DECODER) }, contentPadding = PaddingValues(4.dp)) { Text(Store.decoder.label, color = Color.White, fontWeight = FontWeight.Bold) }
            Tool(Icons.Rounded.Subtitles, "Subtitles") { open(Panel.SUBS) }
            Tool(Icons.Rounded.Audiotrack, "Audio track") { open(Panel.AUDIO) }
            Tool(if (Engine.tv != null) Icons.Rounded.CastConnected else Icons.Rounded.Cast, "Play on TV", if (Engine.tv != null) Marigold else Color.White) { open(Panel.CAST) }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(shade).windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 12.dp, vertical = 4.dp)) {
            var drag by remember { mutableStateOf<Float?>(null) }
            val d = Engine.duration
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(drag?.toLong() ?: Engine.position), color = Color.White, fontSize = 13.sp)
                Slider(drag ?: Engine.position.toFloat().coerceIn(0f, maxOf(1f, d.toFloat())), { drag = it }, Modifier.weight(1f).padding(horizontal = 10.dp), enabled = d > 0,
                    onValueChangeFinished = { drag?.let { Engine.seek(it.toLong()) }; drag = null }, valueRange = 0f..maxOf(1f, d.toFloat()))
                Text(formatTime(d), color = Color.White, fontSize = 13.sp)
            }
            // Transport first; the extras follow it onto a second row when the phone is upright.
            FlowRow(Modifier.fillMaxWidth(), Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tool(Icons.Rounded.SkipPrevious, "Previous", enabled = Engine.index > 0) { Engine.skip(-1) }
                    Tool(Icons.Rounded.Replay10, "Back 10 seconds") { Engine.seek(seekTarget(Engine.position, -1f / 9, d)) }
                    FilledIconButton(Engine::toggle, Modifier.padding(horizontal = 6.dp).size(56.dp), shape = CircleShape) {
                        Icon(if (Engine.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (Engine.playing) "Pause" else "Play", Modifier.size(32.dp))
                    }
                    Tool(Icons.Rounded.Forward10, "Forward 10 seconds") { Engine.seek(seekTarget(Engine.position, 1f / 9, d)) }
                    Tool(Icons.Rounded.SkipNext, "Next", enabled = Engine.index < Engine.queue.lastIndex) { Engine.skip(1) }
                }
                Row(Modifier.height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ open(Panel.SPEED) }) { Text(speedLabel(Engine.speed), color = Color.White, fontWeight = FontWeight.Bold) }
                    TextButton({ val k = shapes.keys.toList(); Engine.changeScale(k[(k.indexOf(Engine.scale) + 1) % k.size]) }) { Text(shapes[Engine.scale]!!, color = Color.White, fontWeight = FontWeight.Bold) }
                    Tool(Icons.Rounded.ScreenRotation, "Rotate") { turned = true; turn(resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) }
                    Tool(Icons.Rounded.PictureInPictureAlt, "Picture-in-picture", enabled = Engine.videoSize != null && Engine.tv == null && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) { enterPip() }
                    Tool(Icons.Rounded.ChildCare, "Kids lock") { lockForKids(true) }
                }
            }
        }
    }

    @Composable
    private fun Tool(icon: ImageVector, label: String, tint: Color = Color.White, enabled: Boolean = true, act: () -> Unit) =
        IconButton(act, enabled = enabled) { Icon(icon, label, tint = if (enabled) tint else Color(0x59FFFFFF)) }

    private fun speedLabel(s: Float) = "${if (s % 1f == 0f) s.toInt().toString() else s.toString()}×"

    @Composable
    private fun BoxScope.KidsLock() {
        var done by remember { mutableIntStateOf(0) }
        var tip by remember { mutableStateOf(true) }
        LaunchedEffect(tip) { delay(6_000); tip = false }
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures { done = cornerProgress(done, it.x, it.y, size.width.toFloat(), size.height.toFloat()); if (done == 4) lockForKids(false) }
        })
        if (tip) Text("Kids lock is on. To unlock, tap the four corners clockwise, starting at the top left.",
            Modifier.align(Alignment.Center).padding(48.dp).background(Color(0xCC000000), RoundedCornerShape(10.dp)).padding(18.dp), color = Color.White, textAlign = TextAlign.Center)
    }

    @Composable
    private fun BoxScope.SidePanel(p: Panel, close: () -> Unit) {
        Surface(Modifier.align(Alignment.CenterEnd).fillMaxHeight().widthIn(max = 340.dp).fillMaxWidth(0.9f), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.displayCutout).padding(20.dp)) {
                Text(p.title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                when (p) {
                    Panel.SPEED -> {
                        Slider(Engine.speed, { Engine.changeSpeed(Math.round(it * 20) / 20f) }, valueRange = 0.25f..4f)
                        Row(Modifier.horizontalScroll(rememberScrollState())) { listOf(0.5f, 1f, 1.25f, 1.5f, 2f).forEach { TextButton({ Engine.changeSpeed(it) }) { Text(speedLabel(it)) } } }
                        Text("Now ${speedLabel(Engine.speed)}")
                    }
                    Panel.DECODER -> Decoder.entries.forEach { Choice(it.label, it.about, it == Store.decoder) { Engine.setDecoder(it); close() } }
                    Panel.AUDIO -> {
                        val tracks = Engine.audioTracks()
                        if (tracks.none { it.id >= 0 }) Text("This file has no sound.")
                        tracks.forEach { t -> Choice(if (t.id < 0) "No sound" else t.name, null, t.id == Engine.audioTrack()) { Engine.setAudioTrack(t.id); close() } }
                    }
                    Panel.SUBS -> Subtitles(close)
                    Panel.CAST -> Tvs(close)
                }
            }
        }
    }

    @Composable
    private fun Subtitles(close: () -> Unit) {
        Engine.subTracks().filter { it.id >= 0 }.forEach { t -> Choice(t.name, null, t.id == Engine.subTrack()) { Engine.setSubTrack(t.id); close() } }
        Choice("Off", null, Engine.subTrack() < 0) { Engine.setSubTrack(-1); close() }
        OutlinedButton({ close(); pickSubtitle.launch(arrayOf("*/*")) }) { Text("Open a subtitle file") }
        Heading("Timing")
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ Engine.setSubDelay(Engine.subDelayMs - 250) }) { Icon(Icons.Rounded.Remove, "Show subtitles earlier") }
            Text("%+.2f s".format(Engine.subDelayMs / 1000.0), Modifier.width(80.dp), textAlign = TextAlign.Center)
            IconButton({ Engine.setSubDelay(Engine.subDelayMs + 250) }) { Icon(Icons.Rounded.Add, "Show subtitles later") }
        }
        val s = Store.subStyle
        Heading("Size")
        Row(Modifier.horizontalScroll(rememberScrollState())) { listOf("Small" to 20, "Medium" to 16, "Large" to 12, "Huge" to 9).forEach { (l, v) -> Pill(l, s.size == v) { Engine.setSubStyle(s.copy(size = v)) } } }
        Heading("Colour")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf(0xFFFFFF to "White", 0xFFE14D to "Yellow", 0x7DE8FF to "Blue", 0x8CF29B to "Green").forEach { (c, l) -> Pill(l, s.color == c, Color(c or (0xFF shl 24))) { Engine.setSubStyle(s.copy(color = c)) } }
        }
        Heading("Style")
        Row { Pill("Bold", s.bold) { Engine.setSubStyle(s.copy(bold = !s.bold)) }; Pill("Dark box", s.background) { Engine.setSubStyle(s.copy(background = !s.background)) } }
    }

    @Composable
    private fun Pill(label: String, on: Boolean, color: Color = Color.Unspecified, pick: () -> Unit) =
        FilterChip(on, pick, { Text(label, color = color) }, Modifier.padding(end = 8.dp))

    @Composable
    private fun Tvs(close: () -> Unit) {
        DisposableEffect(Unit) { Engine.startSearch(); onDispose { Engine.stopSearch() } }
        Engine.tvs.forEach { t -> Choice(t.displayName, null, t == Engine.tv) { Engine.castTo(t); close() } }
        if (Engine.tv != null) Choice("This phone", null, false) { Engine.castTo(null); close() }
        else if (Engine.tvs.isEmpty()) {
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text("Looking for TVs", Modifier.padding(start = 12.dp)) }
            Text("The TV must be on the same Wi-Fi as this phone, and needs its own internet connection to start.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Heading("Show the whole phone screen")
        OutlinedButton({ try { startActivity(Intent("android.settings.CAST_SETTINGS")) } catch (_: android.content.ActivityNotFoundException) { toast("This phone has no screen casting settings.") } }) { Text("Open Android's Cast screen") }
    }
}
