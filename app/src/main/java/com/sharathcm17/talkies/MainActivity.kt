package com.sharathcm17.talkies

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private enum class Tab(val label: String, val icon: ImageVector) {
    VIDEOS("Videos", Icons.Rounded.VideoLibrary), MUSIC("Music", Icons.Rounded.MusicNote),
    PLAYLISTS("Playlists", Icons.AutoMirrored.Rounded.PlaylistPlay), PRIVATE("Private", Icons.Rounded.Lock),
}

class MainActivity : ComponentActivity() {
    private var all by mutableStateOf<List<MediaItem>?>(null)
    private var allowed by mutableStateOf(false)
    private var busy by mutableStateOf<String?>(null)
    private val scope: CoroutineScope = MainScope()

    private val wanted = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    private val askAccess = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        // Android stops showing the prompt after two refusals, so go to the settings page instead.
        if (r.values.none { it } && wanted.none { shouldShowRequestPermissionRationale(it) })
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        refresh()
    }
    private var afterDelete: (Boolean) -> Unit = {}
    private val askDelete = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        afterDelete(it.resultCode == Activity.RESULT_OK); afterDelete = {}; refresh()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        setContent { TalkiesTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { if (allowed) Home() else Welcome() } } }
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        allowed = wanted.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (allowed) scope.launch { all = Library.load(this@MainActivity) }
    }

    private fun play(items: List<MediaItem>, i: Int) {
        Engine.open(items, i)
        if (items[i].isVideo) startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun requestDelete(m: MediaItem, then: (Boolean) -> Unit) {
        afterDelete = then
        askDelete.launch(IntentSenderRequest.Builder(MediaStore.createDeleteRequest(contentResolver, listOf(Library.uri(m))).intentSender).build())
    }

    private fun moveToPrivate(m: MediaItem) {
        scope.launch {
            busy = "Moving ${m.name}"
            try {
                val copy = withContext(Dispatchers.IO) { Vault.copyIn(m) }
                requestDelete(m) { ok -> if (!ok) { copy.delete(); toast("Not moved. The original is still in your library.") } else toast("Moved to your private folder") }
            } catch (e: IOException) { toast(e.message ?: "Couldn't move this file.") }
            busy = null
        }
    }

    private fun restore(m: MediaItem, done: () -> Unit) {
        scope.launch {
            busy = "Moving ${m.name}"
            try { withContext(Dispatchers.IO) { Vault.restore(m) }; toast(if (m.isVideo) "Moved to Movies/Talkies" else "Moved to Music/Talkies") }
            catch (e: IOException) { toast(e.message ?: "Couldn't move this file.") }
            busy = null; done(); refresh()
        }
    }

    private fun share(m: MediaItem) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
        .setType(if (m.isVideo) "video/*" else "audio/*").putExtra(Intent.EXTRA_STREAM, Library.uri(m)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // --- Screens ------------------------------------------------------------------------------

    @Composable
    private fun Welcome() = Column(Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp), Arrangement.Center) {
        Text("Your videos, on your phone.", fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text("Talkies plays the files you already have. It has no accounts and no ads, and never goes online.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(28.dp))
        Button({ askAccess.launch(wanted) }) { Text("Allow access to videos and music") }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Home() {
        var tab by rememberSaveable { mutableStateOf(Tab.VIDEOS) }
        var folder by rememberSaveable { mutableStateOf<String?>(null) }
        var playlist by rememberSaveable { mutableStateOf<String?>(null) }
        var flat by rememberSaveable { mutableStateOf(false) }
        var query by rememberSaveable { mutableStateOf<String?>(null) }
        var settings by remember { mutableStateOf(false) }
        var adding by remember { mutableStateOf<MediaItem?>(null) }
        var newList by remember { mutableStateOf(false) }
        val typing = remember { FocusRequester() }
        LaunchedEffect(query != null) { if (query != null) typing.requestFocus() }
        val media = all
        val videos = remember(media) { media.orEmpty().filter { it.isVideo } }
        val music = remember(media) { media.orEmpty().filter { !it.isVideo } }
        val inside = folder != null || playlist != null
        val back = { folder = null; playlist = null; query = null }
        BackHandler(inside || query != null) { back() }

        LaunchedEffect(tab) {
            if (tab == Tab.PRIVATE) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        if (query != null) TextField(query!!, { query = it }, Modifier.fillMaxWidth().focusRequester(typing), placeholder = { Text("Search ${if (tab == Tab.MUSIC) "music" else "videos"}") },
                            singleLine = true, colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent))
                        else Text(folder?.let { File(it).name } ?: playlist ?: tab.label, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    navigationIcon = { if (inside || query != null) IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    actions = {
                        if (query == null && (tab == Tab.VIDEOS || tab == Tab.MUSIC)) {
                            IconButton({ query = "" }) { Icon(Icons.Rounded.Search, "Search") }
                            if (tab == Tab.VIDEOS && folder == null) IconButton({ flat = !flat }) {
                                Icon(if (flat) Icons.Rounded.Folder else Icons.Rounded.ViewAgenda, if (flat) "Show folders" else "Show all videos")
                            }
                            SortMenu()
                        }
                        if (playlist != null) IconButton({ Store.savePlaylists(Store.playlists - playlist!!); playlist = null }) { Icon(Icons.Rounded.Delete, "Delete playlist") }
                        if (tab == Tab.PRIVATE && Vault.unlocked) IconButton({ Vault.lock() }) { Icon(Icons.Rounded.LockOpen, "Lock now") }
                        if (query == null) IconButton({ settings = true }) { Icon(Icons.Rounded.Settings, "Settings") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
            },
            floatingActionButton = { if (tab == Tab.PLAYLISTS && playlist == null) ExtendedFloatingActionButton(text = { Text("New playlist") }, icon = { Icon(Icons.Rounded.Add, null) }, onClick = { newList = true }) },
            bottomBar = {
                Column {
                    MiniPlayer()
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        Tab.entries.forEach { t -> NavigationBarItem(tab == t, { tab = t; back() }, { Icon(t.icon, null) }, label = { Text(t.label) }) }
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                when (tab) {
                    Tab.VIDEOS -> when {
                        media == null -> {}
                        videos.isEmpty() -> Empty("No videos yet", "Videos you record or copy to this phone will show up here.")
                        query != null -> Items(videos.search(query!!).sortedFor(Store.sort)) { adding = it }
                        folder != null -> Items(videos.filter { File(it.path).parent == folder }.sortedFor(Store.sort)) { adding = it }
                        flat -> Items(videos.sortedFor(Store.sort)) { adding = it }
                        else -> Folders(videos) { folder = it }
                    }
                    Tab.MUSIC -> when {
                        media == null -> {}
                        music.isEmpty() -> Empty("No music yet", "Songs on this phone will show up here.")
                        else -> Items(music.search(query.orEmpty()).sortedFor(Store.sort)) { adding = it }
                    }
                    Tab.PLAYLISTS -> {
                        val byPath = remember(media) { media.orEmpty().associateBy { it.path } }
                        if (playlist != null) Items(Store.playlists[playlist].orEmpty().mapNotNull { byPath[it] }, playlist) { adding = it }
                        else if (Store.playlists.isEmpty()) Empty("No playlists yet", "Make one here, or use the menu next to any video or song.")
                        else LazyColumn {
                            items(Store.playlists.toList()) { (name, paths) ->
                                val n = paths.count { it in byPath }
                                ListItem({ Text(name) }, Modifier.clickable { playlist = name }, supportingContent = { Text(if (n == 1) "1 item" else "$n items") },
                                    leadingContent = { Tile(Icons.AutoMirrored.Rounded.PlaylistPlay) }, colors = clear())
                            }
                        }
                    }
                    Tab.PRIVATE -> if (Vault.unlocked) PrivateItems() else PinGate()
                }
            }
        }
        if (settings) SettingsSheet { settings = false }
        if (newList) NameDialog({ newList = false }) { Store.savePlaylists(Store.playlists + (it to Store.playlists[it].orEmpty())) }
        adding?.let { m -> AddToPlaylist(m) { adding = null } }
    }

    @Composable
    private fun SortMenu() {
        var open by remember { mutableStateOf(false) }
        Box {
            IconButton({ open = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort") }
            DropdownMenu(open, { open = false }) {
                Sort.entries.forEach { s ->
                    DropdownMenuItem({ Text(s.label) }, { Store.saveSort(s); open = false }, trailingIcon = { if (s == Store.sort) Icon(Icons.Rounded.Check, "Selected") })
                }
            }
        }
    }

    @Composable
    private fun Folders(videos: List<MediaItem>, open: (String) -> Unit) {
        val folders = remember(videos) { videos.groupBy { File(it.path).parent.orEmpty() }.toList().sortedWith(compareBy(naturalOrder) { File(it.first).name }) }
        LazyColumn {
            items(folders, { it.first }) { (path, items) ->
                @Suppress("UNUSED_EXPRESSION") Store.revision
                val fresh = items.count { isNew(it.addedSec, Store.position(it.path), System.currentTimeMillis() / 1000) }
                ListItem({ Text(File(path).name, fontWeight = FontWeight.Medium) }, Modifier.clickable { open(path) },
                    supportingContent = { Text((if (items.size == 1) "1 video" else "${items.size} videos") + "  ·  " + formatSize(items.sumOf { it.size })) },
                    leadingContent = { Tile(Icons.Rounded.Folder) }, trailingContent = { if (fresh > 0) Badge("$fresh new") }, colors = clear())
            }
        }
    }

    @Composable
    private fun Items(items: List<MediaItem>, playlist: String? = null, add: (MediaItem) -> Unit) {
        if (items.isEmpty()) return Empty(if (playlist != null) "This playlist is empty" else "Nothing found", if (playlist != null) "Use the menu next to any video or song to add it." else "Try a different word.")
        LazyColumn {
            itemsIndexed(items, { _, m -> m.path }) { i, m ->
                Row(m, { play(items, i) }) { close ->
                    MenuRow("Add to playlist") { close(); add(m) }
                    if (playlist != null) MenuRow("Remove from playlist") { close(); Store.savePlaylists(Store.playlists + (playlist to (Store.playlists[playlist].orEmpty() - m.path))) }
                    MenuRow("Move to private folder") { close(); if (Vault.hasPin) moveToPrivate(m) else toast("Set a PIN in the Private tab first") }
                    MenuRow("Share") { close(); share(m) }
                    MenuRow("Delete") { close(); requestDelete(m) {} }
                }
            }
        }
    }

    @Composable
    private fun MenuRow(label: String, act: () -> Unit) = DropdownMenuItem({ Text(label) }, act)

    @Composable
    private fun Row(m: MediaItem, open: () -> Unit, menu: @Composable (close: () -> Unit) -> Unit) {
        var show by remember { mutableStateOf(false) }
        @Suppress("UNUSED_EXPRESSION") Store.revision
        val seen = Store.position(m.path)
        Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (m.isVideo) Thumb(m, seen) else Tile(Icons.Rounded.MusicNote)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(m.name.substringBeforeLast('.'), maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (m.isVideo && m.id >= 0 && isNew(m.addedSec, seen, System.currentTimeMillis() / 1000)) { Badge("New"); Spacer(Modifier.width(8.dp)) }
                    val detail = if (m.isVideo) formatSize(m.size) else listOf(m.artist, if (m.durationMs > 0) formatTime(m.durationMs) else "").filter { it.isNotEmpty() }.joinToString("  ·  ")
                    Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box {
                IconButton({ show = true }) { Icon(Icons.Rounded.MoreVert, "More for ${m.name}") }
                DropdownMenu(show, { show = false }) { menu { show = false } }
            }
        }
    }

    @Composable
    private fun Thumb(m: MediaItem, seen: Long?) {
        val c = LocalContext.current
        val img by produceState(Library.cachedThumb(m), m.path) { if (value == null) value = Library.thumb(c, m) }
        Box(Modifier.size(128.dp, 72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                ?: Icon(Icons.Rounded.Movie, null, Modifier.align(Alignment.Center), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            if (m.durationMs > 0) {
                Text(formatTime(m.durationMs), Modifier.align(Alignment.BottomEnd).padding(5.dp).background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                    color = Color.White, fontSize = 12.sp, lineHeight = 16.sp)
                if (seen != null && seen > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth((seen.toFloat() / m.durationMs).coerceIn(0.02f, 1f)).height(3.dp).background(Marigold))
            }
        }
    }

    @Composable
    private fun Tile(icon: ImageVector) = Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(10.dp)), Alignment.Center) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }

    @Composable
    private fun Badge(s: String) = Text(s, Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        color = MaterialTheme.colorScheme.onPrimary, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)

    @Composable
    private fun clear() = ListItemDefaults.colors(containerColor = Color.Transparent)

    @Composable
    private fun Empty(title: String, body: String) = Column(Modifier.fillMaxSize().padding(40.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(body, Modifier.padding(top = 6.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    @Composable
    private fun MiniPlayer() {
        val m = Engine.current ?: return
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column {
                Row(Modifier.fillMaxWidth().clickable { startActivity(Intent(this@MainActivity, PlayerActivity::class.java)) }.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (Vault.owns(m)) "Private video" else m.name.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        val sub = Engine.tv?.let { "Playing on ${it.displayName}" } ?: m.artist
                        if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    IconButton(Engine::toggle) { Icon(if (Engine.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (Engine.playing) "Pause" else "Play") }
                    IconButton({ Engine.skip(1) }, enabled = Engine.index < Engine.queue.lastIndex) { Icon(Icons.Rounded.SkipNext, "Next") }
                    IconButton(Engine::stop) { Icon(Icons.Rounded.Close, "Stop") }
                }
                if (Engine.duration > 0) LinearProgressIndicator({ Engine.position.toFloat() / Engine.duration }, Modifier.fillMaxWidth().height(2.dp), drawStopIndicator = {})
            }
        }
    }

    @Composable
    private fun NameDialog(close: () -> Unit, done: (String) -> Unit) {
        var name by remember { mutableStateOf("") }
        AlertDialog(close, { TextButton({ done(name.trim()); close() }, enabled = name.isNotBlank()) { Text("Create playlist") } },
            dismissButton = { TextButton(close) { Text("Cancel") } }, title = { Text("New playlist") }, text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) })
    }

    @Composable
    private fun AddToPlaylist(m: MediaItem, close: () -> Unit) {
        var naming by remember { mutableStateOf(Store.playlists.isEmpty()) }
        val add = { n: String -> Store.addToPlaylist(n, m.path); toast("Added to $n") }
        if (naming) return NameDialog(close, add)
        AlertDialog(close, { TextButton({ naming = true }) { Text("New playlist") } }, dismissButton = { TextButton(close) { Text("Cancel") } }, title = { Text("Add to playlist") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Store.playlists.keys.forEach { n -> Text(n, Modifier.fillMaxWidth().clickable { add(n); close() }.padding(vertical = 14.dp)) } } })
    }

    // --- Private folder -----------------------------------------------------------------------

    @Composable
    private fun PinGate() {
        val setting = !Vault.hasPin
        var pin by remember { mutableStateOf("") }
        var first by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf("") }
        var wait by remember { mutableLongStateOf(Vault.waitMs()) }
        var checking by remember { mutableStateOf(false) }
        LaunchedEffect(wait > 0) { while (wait > 0) { delay(500); wait = Vault.waitMs() } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.Lock, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Text(when { !setting -> "Enter your PIN"; first == null -> "Choose a PIN"; else -> "Enter it again" }, Modifier.padding(top = 16.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (setting) Text("Private files leave your gallery and open only here. A forgotten PIN can't be recovered, and uninstalling Talkies deletes the files inside.",
                Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(pin, { v -> pin = v.filter { it.isDigit() }.take(12); error = "" }, Modifier.padding(top = 20.dp), label = { Text("PIN, 4 to 12 digits") }, singleLine = true, enabled = wait == 0L && !checking,
                isError = error.isNotEmpty(), visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                supportingText = { Text(if (wait > 0) "Too many tries. Wait ${formatTime(wait + 999)}." else error) })
            Button({
                val p = pin; pin = ""
                when {
                    !setting -> scope.launch {
                        checking = true
                        val ok = withContext(Dispatchers.Default) { Vault.tryPin(p) }
                        checking = false; wait = Vault.waitMs(); if (!ok) error = "Wrong PIN"
                    }
                    first == null -> first = p
                    first == p -> scope.launch { checking = true; withContext(Dispatchers.Default) { Vault.setPin(p) }; checking = false }
                    else -> { first = null; error = "The two PINs didn't match. Start again." }
                }
            }, Modifier.padding(top = 8.dp), enabled = pin.length >= 4 && wait == 0L && !checking) { Text(if (setting && first == null) "Next" else if (setting) "Set PIN" else "Unlock") }
        }
    }

    @Composable
    private fun PrivateItems() {
        var items by remember { mutableStateOf(Vault.items()) }
        var deleting by remember { mutableStateOf<MediaItem?>(null) }
        if (items.isEmpty()) return Empty("Nothing private yet", "Open the menu next to a video or song and choose Move to private folder.")
        val shown = items.sortedFor(Store.sort)
        LazyColumn {
            itemsIndexed(shown, { _, m -> m.path }) { i, m ->
                Row(m, { play(shown, i) }) { close ->
                    MenuRow("Move back to library") { close(); restore(m) { items = Vault.items() } }
                    MenuRow("Delete") { close(); deleting = m }
                }
            }
        }
        deleting?.let { m ->
            AlertDialog({ deleting = null }, { TextButton({ Vault.delete(m); items = Vault.items(); deleting = null }) { Text("Delete file") } }, dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
                title = { Text("Delete this file?") }, text = { Text("${m.name} will be gone for good.") })
        }
    }

    // --- Settings -----------------------------------------------------------------------------

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SettingsSheet(close: () -> Unit) = ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Heading("When I leave a video")
            OnLeave.entries.forEach { Choice(it.label, null, it == Store.onLeave) { Store.saveOnLeave(it) } }
            Heading("Decoder")
            Decoder.entries.forEach { Choice(it.label, it.about, it == Store.decoder) { Engine.setDecoder(it) } }
            Heading("Subtitle files")
            Text("Talkies can load a subtitle file that sits next to a video with the same name. Android needs you to allow file access for that. You can always pick a file by hand instead.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (Environment.isExternalStorageManager()) Text("File access is on", Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.primary)
            else OutlinedButton({ startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) }, Modifier.padding(top = 10.dp)) { Text("Allow file access") }
            Heading("About")
            Text("Talkies ${packageManager.getPackageInfo(packageName, 0).versionName}. Playback by libVLC from VideoLAN, used under the LGPL 2.1 licence.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun Heading(s: String) = Text(s, Modifier.padding(top = 20.dp, bottom = 6.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)

@Composable
fun Choice(label: String, about: String?, on: Boolean, pick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = pick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    RadioButton(on, pick)
    Column { Text(label); if (about != null) Text(about, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}
