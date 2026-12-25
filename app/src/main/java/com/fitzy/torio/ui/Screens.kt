package com.fitzy.torio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.fitzy.torio.data.BookEntity
import com.fitzy.torio.net.Provider
import com.fitzy.torio.net.SourceResult
import com.fitzy.torio.net.formatSize
import com.fitzy.torio.search.ResultGroup
import com.fitzy.torio.search.groupResults
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private enum class Tab(val label: String) { Search("Search"), Library("Library"), Player("Player"), Settings("Settings") }

@Composable
fun TorioRoot(vm: TorioViewModel) {
    val theme by vm.theme.collectAsStateWithLifecycle()
    TorioMaterialTheme(theme) {
        var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Tab.Search) }
        val upd by vm.update.collectAsStateWithLifecycle()
        val ctx = androidx.compose.ui.platform.LocalContext.current
        // Downloaded update is ready: open the system installer (the user confirms there).
        LaunchedEffect(upd) {
            (upd as? UpdateState.Ready)?.let { vm.installLaunched(it.info, com.fitzy.torio.net.Updater.install(ctx, it.file)) }
        }
        val p by rememberPlayerSummary(vm)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (theme == TorioTheme.Glass && p.coverUrl != null) AsyncImage(p.coverUrl, null, contentScale = ContentScale.Crop,
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color(0x99000000), androidx.compose.ui.graphics.BlendMode.Darken),
            modifier = Modifier.fillMaxSize().blur(48.dp))
        Scaffold(
            containerColor = if (theme == TorioTheme.Glass && p.coverUrl != null) Color.Transparent else MaterialTheme.colorScheme.background,
            bottomBar = {
                Column {
                    if (p.bookId != null && tab != Tab.Player) MiniPlayer(p, vm) { tab = Tab.Player }
                    NavigationBar {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(selected = tab == t, onClick = { tab = t },
                                icon = { Icon(when (t) { Tab.Search -> Icons.Default.Search; Tab.Library -> Icons.Default.LibraryBooks
                                    Tab.Player -> Icons.Default.Headphones; Tab.Settings -> Icons.Default.Settings }, t.label) },
                                label = { Text(t.label) })
                        }
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {   // keyboard never covers the focused field
                when (tab) {
                    Tab.Search -> SearchScreen(vm) { tab = Tab.Player }
                    Tab.Library -> LibraryScreen(vm) { tab = Tab.Player }
                    Tab.Player -> PlayerScreen(vm)
                    Tab.Settings -> SettingsScreen(vm)
                }
            }
        }
        }
    }
}

/** Player state without the ticking clock fields, so the screen chrome doesn't recompose twice a second. */
@Composable
private fun rememberPlayerSummary(vm: TorioViewModel) = remember(vm) {
    vm.player.ui.map { it.copy(positionMs = 0, bookPositionMs = 0, sleepLeftMs = 0) }.distinctUntilChanged()
}.collectAsStateWithLifecycle(vm.player.ui.value)

@Composable
private fun MiniPlayer(p: com.fitzy.torio.player.PlayerUi, vm: TorioViewModel, open: () -> Unit) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (p.coverUrl != null) AsyncImage(p.coverUrl, "Cover", contentScale = ContentScale.Crop,
                modifier = Modifier.size(40.dp).clip(MaterialTheme.shapes.small))
            TextButton(onClick = open, modifier = Modifier.weight(1f)) {
                Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
            }
            IconButton(onClick = { vm.player.toggle() }) {
                Icon(if (p.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (p.isPlaying) "Pause" else "Play")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchScreen(vm: TorioViewModel, goPlayer: () -> Unit) {
    val s by vm.search.collectAsStateWithLifecycle()
    var q by vm.query
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(q, { q = it }, label = { Text("Search audiobooks") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { vm.runSearch(q) }),
            trailingIcon = { IconButton({ vm.runSearch(q) }) { Icon(Icons.Default.Search, "Search") } })
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        s.messages.forEach { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
        val groups = remember(s.results) { groupResults(s.results) }
        LazyColumn(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEach { (g, rows) ->
                val open = vm.collapsedGroups[g.name] != true
                item(key = "group-${g.name}") { GroupHeader(g, rows.size, open) { vm.collapsedGroups[g.name] = open } }   // no animation: instant snap
                if (open) items(rows, key = { it.id }) { r -> SourceCard(r, busy = s.busyId == r.id,
                    onStream = { vm.pick(r, true, goPlayer) }, onDownload = { vm.pick(r, false) {} }, onSave = { vm.saveForLater(r) }) }
            }
        }
    }
}

@Composable
private fun GroupHeader(g: ResultGroup, count: Int, open: Boolean, toggle: () -> Unit) {
    val color = when (g) { ResultGroup.ABB -> Hud.Cyan; ResultGroup.FULL_LENGTH -> Hud.Amber; ResultGroup.TORBOX_CACHE -> Hud.Emerald; ResultGroup.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (open) "Collapse ${g.label}" else "Expand ${g.label}", tint = color)
        Box(Modifier.padding(start = 8.dp).size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(color))
        Text(g.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp))
        Text("$count", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceCard(r: SourceResult, busy: Boolean, onStream: () -> Unit, onDownload: () -> Unit, onSave: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.padding(end = 8.dp).size(8.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(listOf(MaterialTheme.colorScheme.error, Hud.Amber, Hud.Emerald)[r.health]))
                Text(when (r.provider) {
                    Provider.TORBOX_CLOUD -> "TorBox Cloud"; Provider.TORBOX_SEARCH -> if (r.cached) "TorBox Cached" else "Torrent"; Provider.FULL_LENGTH -> "Full Length Audiobooks"; Provider.AUDIOBOOKBAY -> if (r.cached) "AudiobookBay (cached)" else "AudiobookBay"; Provider.MAGNET -> "Your magnet (direct)"; Provider.ARCHIVE -> "Internet Archive (LibriVox)"
                } + if (r.usenet) " · Usenet" else "", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 4.dp))
            val rate = if (r.bitrateKbps > 0) " | ${r.bitrateKbps}kbps" else ""
            val health = when { r.provider == Provider.MAGNET -> "Direct torrent"; r.provider == Provider.TORBOX_CLOUD -> "In your cloud"; r.cached -> "Instant"; r.seeders > 0 -> "${r.seeders} seeds"; else -> "Direct" }
            Text("${r.codec} | ${formatSize(r.sizeBytes)}$rate | $health", style = MaterialTheme.typography.bodySmall, fontFamily = LocalMetricFont.current)
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(32.dp)) else {
                    Button(onStream) { Icon(Icons.Default.Bolt, null); Spacer(Modifier.width(4.dp)); Text("Stream Live") }
                    OutlinedButton(onDownload) { Icon(Icons.Default.Download, null); Spacer(Modifier.width(4.dp)); Text("Download") }
                    OutlinedButton(onSave) { Icon(Icons.Default.BookmarkAdd, null); Spacer(Modifier.width(4.dp)); Text("Add to library") }
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(vm: TorioViewModel, goPlayer: () -> Unit) {
    val books by vm.books.collectAsStateWithLifecycle()
    val prog by vm.progress.collectAsStateWithLifecycle()
    val cur by rememberPlayerSummary(vm)
    var deleting by remember { mutableStateOf<BookEntity?>(null) }
    deleting?.let { b ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete book?") },
            text = { Text("\"${b.title}\", its downloaded files and your place in it will be removed.") },
            confirmButton = { TextButton({ vm.delete(b); deleting = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } })
    }
    val dl by vm.downloads.collectAsStateWithLifecycle()
    var section by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val names = listOf("All books", "In progress", "Downloaded", "Finished")
    val shown = books.filter { b ->
        val p = prog[b.id]
        when (section) { 0 -> true; 1 -> p != null && !p.finished
            2 -> b.downloaded; else -> p?.finished == true }
    }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = section) { names.forEachIndexed { i, n -> Tab(section == i, { section = i }, text = { Text(n) }) } }
        if (shown.isEmpty()) Text("Nothing here yet.", Modifier.padding(24.dp))
        LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.id }, span = { b -> GridItemSpan(if (b.id == shown.first().id) maxLineSpan else 1) }) { b ->
                val p = prog[b.id]
                if (b.id != shown.first().id) {
                    Column(Modifier.clickable { vm.play(b); goPlayer() }) {
                        Surface(Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.medium), tonalElevation = 4.dp) {
                            if (b.coverUrl != null) AsyncImage(b.coverUrl, "Cover", contentScale = ContentScale.Crop)
                            else Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Headphones, null, Modifier.size(32.dp)) }
                        }
                        Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                        Text(if (b.downloaded) "Offline" else "Streaming", style = MaterialTheme.typography.labelSmall, color = if (b.downloaded) Hud.Emerald else MaterialTheme.colorScheme.onSurfaceVariant)
                        if (p != null) LinearProgressIndicator(progress = { (if (p.finished) 100 else p.percent) / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                    return@items
                }
                Card(Modifier.fillMaxWidth().clickable { vm.play(b); goPlayer() }) {
                  Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(Modifier.size(if (b.id == shown.first().id) 152.dp else 104.dp).clip(MaterialTheme.shapes.small), tonalElevation = 4.dp) {
                        if (b.coverUrl != null) AsyncImage(b.coverUrl, "Cover", contentScale = ContentScale.Fit)
                        else Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Headphones, null, Modifier.size(32.dp)) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text("${b.codec} | ${formatSize(b.sizeBytes)}" + if (b.downloaded) " | Offline" else " | Streaming", style = MaterialTheme.typography.bodySmall, fontFamily = LocalMetricFont.current)
                        dl[b.id]?.let { d ->
                            Text("Downloading $d%", style = MaterialTheme.typography.labelSmall)
                            LinearProgressIndicator(progress = { d / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                        } ?: if (p != null) {
                            Text(if (p.finished) "100% listened" else "${p.percent}% listened", style = MaterialTheme.typography.labelSmall)
                            LinearProgressIndicator(progress = { (if (p.finished) 100 else p.percent) / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                        } else Unit
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {   // wraps on narrow phones
                            FilledTonalButton({ vm.play(b); goPlayer() }) {
                                Icon(if (cur.bookId == b.id && cur.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null)
                                Text(if (cur.bookId == b.id) (if (cur.isPlaying) "Playing" else "Resume") else if (p?.percent ?: 0 > 0) "Resume ${p?.percent}%" else "Play")
                            }
                            if (!b.downloaded) IconButton({ vm.download(b) }) { Icon(Icons.Default.Download, "Download") }
                            IconButton({ vm.markFinished(b, p?.finished != true) }) { Icon(Icons.Default.CheckCircle, "Toggle finished") }
                            IconButton({ deleting = b }) { Icon(Icons.Default.Delete, "Delete") }
                        }
                    }
                  }
                }
            }
        }
    }
}

private fun fmt(ms: Long): String {
    val s = ms / 1000; return "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerScreen(vm: TorioViewModel) {
    val p by vm.player.ui.collectAsStateWithLifecycle()
    var drawer by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var whole by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var sleepMenu by remember { mutableStateOf(false) }
    if (p.bookId == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Pick a book from Search or Library") }; return }
    val ci = com.fitzy.torio.audio.M4bChapterParser.indexAt(p.chapters, p.bookPositionMs)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val vinyl = LocalTorioTheme.current == TorioTheme.Vinyl
        val ring = MaterialTheme.colorScheme.primary
        Box(Modifier.weight(1f).fillMaxWidth().then(if (vinyl) Modifier.drawBehind {   // faint groove rings around the round cover
            repeat(3) { drawCircle(ring.copy(alpha = 0.16f - it * 0.04f), radius = size.height / 2 - (2 - it) * 7.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())) }
        } else Modifier), Alignment.Center) {
            Surface(Modifier.fillMaxHeight().then(if (vinyl) Modifier.padding(20.dp) else Modifier).aspectRatio(1f, matchHeightConstraintsFirst = false).clip(if (LocalTorioTheme.current == TorioTheme.Vinyl) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(20.dp)), tonalElevation = 4.dp) {
                if (p.coverUrl != null) AsyncImage(p.coverUrl, "Cover", contentScale = ContentScale.Fit)
                else Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Headphones, null, Modifier.size(96.dp)) }
            }
        }
        Text(p.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
        // Author plus the chapter name (or "Part x of y" for multi-file books); never the raw file name.
        val sub = listOfNotNull(p.author.takeIf { it.isNotBlank() }, if (ci >= 0) p.chapters[ci].title else if (p.trackTitles.size > 1) "Part ${p.trackIndex + 1} of ${p.trackTitles.size}" else null).joinToString(" · ")
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        // Chapter view: embedded chapter if any, else the current file. Whole-book view: the full timeline.
        val embedded = !whole && ci >= 0
        val lo = if (embedded) p.chapters[ci].startMs else 0L
        val hi = if (embedded) (p.chapters.getOrNull(ci + 1)?.startMs ?: p.bookDurationMs) else if (whole) p.bookDurationMs else p.durationMs
        val cur = if (embedded) p.bookPositionMs else if (whole) p.bookPositionMs else p.positionMs
        val max = (hi - lo).coerceAtLeast(1).toFloat()
        Slider(drag ?: (cur - lo).toFloat().coerceIn(0f, max), { drag = it }, valueRange = 0f..max,
            onValueChangeFinished = { drag?.let { d -> if (embedded || whole) vm.player.seekBook(lo + d.toLong()) else vm.player.seekTo(d.toLong()) }; drag = null }, modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmt((drag ?: (cur - lo).toFloat()).toLong()), fontFamily = LocalMetricFont.current); Text(fmt(hi - lo), fontFamily = LocalMetricFont.current)
        }
        if (p.bookDurationMs > 0) Text("${(p.bookPositionMs * 100 / p.bookDurationMs).coerceIn(0, 100)}% of book listened", style = MaterialTheme.typography.labelMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (whole) "Whole book" else "Chapter", Modifier.weight(1f)); Switch(whole, { whole = it; drag = null })
        }
        p.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (p.undoVisible) FilledTonalButton({ vm.player.undoJump() }, Modifier.heightIn(min = 48.dp)) { Icon(Icons.Default.Undo, null); Text(" Undo jump") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconButton({ vm.player.skip(-30_000) }) { Icon(Icons.Default.Replay30, "Back 30 seconds", Modifier.size(36.dp)) }
            FilledIconButton({ vm.player.toggle() }, Modifier.size(72.dp)) {
                Icon(if (p.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (p.isPlaying) "Pause" else "Play", Modifier.size(40.dp))
            }
            IconButton({ vm.player.skip(30_000) }) { Icon(Icons.Default.Forward30, "Forward 30 seconds", Modifier.size(36.dp)) }
        }
        Text("Speed ${"%.2f".format(p.speed).trimEnd('0').trimEnd('.')}x", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf(0.8f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)) { s ->
                FilterChip(Math.abs(p.speed - s) < 0.05f, { vm.player.setSpeed(s) }, { Text("${s}x") }, modifier = Modifier.heightIn(min = 44.dp), shape = chipShape())
            }
        }
        PureVoicePill(vm.studioAvailable) { vm.setPureVoice(it) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple("Voice clarity", p.dsp, { v: Boolean -> vm.player.setDsp(v) }), Triple("Isolate voice", p.isolate, { v: Boolean -> vm.player.setIsolate(v) }),
                Triple("Skip silence", p.skipSilence, { v: Boolean -> vm.player.setSkipSilence(v) })).forEach { (label, on, set) ->
                FilterChip(on, { set(!on) }, { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp), shape = chipShape())
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ drawer = true }) { Icon(Icons.Default.List, null); Text(" Chapters (${if (p.chapters.isNotEmpty()) p.chapters.size else p.trackTitles.size})") }
            Box {
                OutlinedButton({ sleepMenu = true }) {
                    Icon(Icons.Default.Bedtime, null); Text(if (p.sleepLeftMs > 0) " ${p.sleepLeftMs / 60_000 + 1} min" else " Sleep")
                }
                DropdownMenu(sleepMenu, { sleepMenu = false }) {
                    listOf(0 to "Off", 15 to "15 min", 30 to "30 min", 45 to "45 min", 60 to "60 min").forEach { (m, l) ->
                        DropdownMenuItem({ Text(l) }, { vm.player.setSleep(m); sleepMenu = false })
                    }
                }
            }
        }
    }
    if (drawer) ModalBottomSheet({ drawer = false }) {
        if (p.chapters.isNotEmpty()) LazyColumn { itemsIndexed(p.chapters) { i, c ->
            ListItem({ Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, Modifier.clickableNoRipple { vm.player.seekBook(c.startMs); drawer = false },
                supportingContent = { Text(fmt(c.startMs)) },
                leadingContent = { if (i == ci) Icon(Icons.Default.PlayArrow, "Playing") })
        } }
        else LazyColumn { itemsIndexed(p.trackTitles) { i, t ->
            ListItem({ Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis) }, Modifier.clickableNoRipple { vm.player.selectTrack(i); drawer = false },
                leadingContent = { if (i == p.trackIndex) Icon(Icons.Default.PlayArrow, "Playing") })
        } }
    }
}

@Composable
private fun chipShape() = LocalTorioTheme.current.let { if (it == TorioTheme.Vinyl || it == TorioTheme.Glass) RoundedCornerShape(50) else MaterialTheme.shapes.small }

@Composable
private fun ThemeSwatch(t: TorioTheme, selected: Boolean, onClick: () -> Unit) {
    val c = t.previewColors()
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(104.dp).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().height(72.dp).clip(shape).background(c.background)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.primary else c.outline.copy(alpha = 0.4f), shape).padding(10.dp)) {
            Column(Modifier.align(Alignment.TopStart), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.width(48.dp).height(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.onBackground))
                Box(Modifier.width(32.dp).height(5.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.onSurfaceVariant))
            }
            Box(Modifier.align(Alignment.BottomStart).size(16.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.primary))
        }
        Text(t.label, style = MaterialTheme.typography.labelMedium, fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.Bold else null, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
    }
}

private fun Modifier.clickableNoRipple(f: () -> Unit) = this.then(Modifier.clickable(onClick = f))

@Composable
private fun SettingsScreen(vm: TorioViewModel) {
    val s = vm.settings
    var key by remember { mutableStateOf(s.torboxKey) }
    var abb by remember { mutableStateOf(s.abbUrl) }
    var auto by remember { mutableStateOf(s.autoResume) }
    var autoUpd by remember { mutableStateOf(s.autoUpdate) }
    var studio by remember { mutableStateOf(s.studioDsp) }
    var seed by remember { mutableStateOf(s.seedTorrents) }
    var neural by remember { mutableStateOf(s.neuralIsolate) }
    var exciter by remember { mutableStateOf(s.exciter) }
    var level by remember { mutableStateOf(s.levelLoudness) }
    var absUrl by remember { mutableStateOf(s.absUrl) }
    var absTok by remember { mutableStateOf(s.absToken) }
    var rewind by remember { mutableStateOf(s.autoRewind) }
    var diag by remember { mutableStateOf(s.diagLog) }
    val upd by vm.update.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val cur by vm.theme.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Theme", style = MaterialTheme.typography.titleMedium)
        Text(cur.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(TorioTheme.entries) { t -> ThemeSwatch(t, cur == t) { vm.setTheme(t) } }
        }
        OutlinedTextField(key, { key = it; s.torboxKey = it }, label = { Text("TorBox API key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        OutlinedTextField(absUrl, { absUrl = it; s.absUrl = it }, label = { Text("Audiobookshelf server (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(absTok, { absTok = it; s.absToken = it }, label = { Text("Audiobookshelf API token") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        OutlinedTextField(abb, { abb = it; s.abbUrl = it }, label = { Text("AudiobookBay address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Auto-resume on launch", Modifier.weight(1f)); Switch(auto, { auto = it; s.autoResume = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Smart auto-rewind on resume", Modifier.weight(1f)); Switch(rewind, { rewind = it; s.autoRewind = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Auto-update on launch", Modifier.weight(1f)); Switch(autoUpd, { autoUpd = it; s.autoUpdate = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Keep seeding magnet downloads after they finish", Modifier.weight(1f)); Switch(seed, { seed = it; s.seedTorrents = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Studio voice chain (float DSP, experimental; applies after you close and reopen the app)", Modifier.weight(1f)); Switch(studio, { studio = it; s.studioDsp = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Harmonic exciter (adds synthetic highs; needs Studio chain)", Modifier.weight(1f)); Switch(exciter, { exciter = it; s.exciter = it; com.fitzy.torio.audio.dsp.PureVoiceState.exciter = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Neural voice isolation (experimental, uses CPU; applies after you close and reopen the app)", Modifier.weight(1f)); Switch(neural, { neural = it; s.neuralIsolate = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Level loudness between books (studio chain)", Modifier.weight(1f)); Switch(level, { level = it; s.levelLoudness = it; com.fitzy.torio.audio.dsp.PureVoiceState.leveling = it })
        }
        val pipe by com.fitzy.torio.audio.dsp.PureVoiceState.status.collectAsStateWithLifecycle()
        Text("Audio pipeline: $pipe", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Diagnostic logging (off = no log kept)", Modifier.weight(1f)); Switch(diag, { diag = it; s.diagLog = it; com.fitzy.torio.diagnostics.Diag.setEnabled(it) })
        }
        OutlinedButton({ vm.exportDiagnostics(ctx) }, Modifier.heightIn(min = 48.dp)) { Text("Export Diagnostic Package") }
        Text("Torio build ${com.fitzy.torio.net.Updater.currentBuild(ctx)}", style = MaterialTheme.typography.bodySmall)
        when (val u = upd) {
            is UpdateState.Checking -> Text("Checking for updates...")
            is UpdateState.UpToDate -> Text("You're on the latest build." + (u.latest?.let { " (GitHub latest: build $it)" } ?: " (no release found on GitHub)"))
            is UpdateState.Downloading -> Text("Downloading build ${u.info.build}...")
            is UpdateState.Failed -> Text(u.message, color = MaterialTheme.colorScheme.error)
            is UpdateState.Available -> {
                Text("Build ${u.info.build} is available." + (u.note?.let { " $it" } ?: ""))
                Button({ vm.downloadUpdate(u.info) }, Modifier.fillMaxWidth()) { Text("Update to build ${u.info.build}") }
            }
            else -> {}
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ vm.checkForUpdates(auto = false) }, Modifier.weight(1f)) { Text("Check for updates") }
            OutlinedButton({ uri.openUri((upd as? UpdateState.Available)?.info?.pageUrl ?: com.fitzy.torio.net.RELEASES_PAGE) }, Modifier.weight(1f)) { Text("View on GitHub") }
        }
    }
}
