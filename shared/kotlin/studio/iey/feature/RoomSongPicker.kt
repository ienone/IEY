package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import studio.iey.data.*
import studio.iey.navigation.*

private enum class Source(val label: String) {
    Songs("歌曲"), Lists("我的歌单"), Albums("收藏专辑")
}

private data class CollectionRef(val source: Source, val sleeve: Sleeve, val name: String, val caption: String) {
    fun tracks(repo: IeyRepository): CatalogPage<TrackSummary> {
        var first: PlaylistDetail? = null
        return CatalogPage(TrackSummary::id) { offset, limit ->
            if (source == Source.Albums) {
                CatalogSlice(repo.albumDetail(sleeve.id).tracks, false)
            } else {
                val page = repo.playlistPage(sleeve.id, first, offset, limit)
                if (offset == 0) first = page
                CatalogSlice(page.tracks, offset + page.tracks.size < page.totalTracks, page.totalTracks)
            }
        }
    }
}

private class Picks(s: PlayerState, session: TogetherSession) {
    private var sequence = 0
    val selected = mutableStateMapOf<ULong, Pair<Int, TrackSummary>>()
    fun select(song: TrackSummary) {
        if (song.id !in selected) selected[song.id] = sequence++ to song
    }
    val confirmed = mutableStateMapOf<ULong, Boolean>()
    val queued by derivedStateOf {
        if (session.multi == null) s.upcoming.mapTo(hashSetOf()) { it.id } else emptySet<ULong>()
    }
    fun available(song: TrackSummary) = song.id !in queued && song.id !in confirmed
    var multiple by mutableStateOf(false)
    var progress by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var loadingAll by mutableStateOf(false)
    var job by mutableStateOf<Job?>(null)
    fun toggle(song: TrackSummary) {
        if (selected.remove(song.id) == null) select(song)
    }
    fun reset() {
        loadingAll = false
        selected.clear()
        multiple = false
    }
}

@Composable
internal fun ColumnScope.RoomSongPicker(s: PlayerState, session: TogetherSession, title: String,
    back: () -> Unit, close: (() -> Unit)?) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val picks = remember(s, session) { Picks(s, session) }
    val albums = s.savedCatalog?.pages?.get(SavedMedia.Albums)
    val sources = if (albums == null) listOf(Source.Songs, Source.Lists) else Source.entries
    var source by remember { mutableStateOf(Source.Songs) }
    var collection by remember { mutableStateOf<CollectionRef?>(null) }
    val holder = rememberSaveableStateHolder()
    val event = rememberNavigationEventState(NavigationEventInfo.None)
    val up = {
        focus.clearFocus()
        picks.loadingAll = false
        if (collection == null) back() else collection = null
    }
    NavigationBackHandler(event, isBackEnabled = LocalMobileUi.current && session.visible && collection != null,
        onBackCompleted = up)

    fun submit(songs: List<TrackSummary>) {
        if (session.busy || picks.job != null || songs.isEmpty()) return
        focus.clearFocus()
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                picks.total = songs.size
                picks.progress = 0
                session.addSongs(songs) { song ->
                    picks.selected.remove(song.id)
                    picks.confirmed[song.id] = true
                    picks.progress++
                }
                if (picks.progress == songs.size) picks.reset()
            } finally {
                picks.job = null
            }
        }
        picks.job = job
        job.start()
    }

    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Action(Glyph.Back, if (collection == null) "返回一起听" else "返回${source.label}", up, ActionTone.Ghost, size = 48.dp)
        Label(collection?.name ?: title, MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        TextButton({
            if (picks.multiple) picks.reset() else picks.multiple = true
        }, enabled = !session.busy) { Text(if (picks.multiple) "取消" else "多选") }
        if (close != null) Action(Glyph.Close, "收起一起听", close, ActionTone.Ghost, size = 48.dp)
    }
    RoomError(session)
    val pick: (TrackSummary) -> Unit = {
        if (picks.multiple) picks.toggle(it) else submit(listOf(it))
    }
    val reveal = remember { RowReveal() }
    PaneStack(collection, event.transitionState.backEvent?.progress, s.reduced, Modifier.weight(1f).fillMaxWidth(), reveal,
        main = {
            Column(Modifier.fillMaxSize()) {
                ConnectedButtonGroup(sources.map { it.label }, source.ordinal, tag = "room-source") {
                    focus.clearFocus()
                    source = sources[it]
                }
                holder.SaveableStateProvider(source.name) {
                    val query = rememberListFilter(source)
                    val term = query.value.text.trim()
                    val hint = when (source) {
                        Source.Songs -> "搜索歌曲或歌手"
                        Source.Lists -> "查找我的歌单"
                        Source.Albums -> "查找收藏的专辑或歌手"
                    }
                    ListFilter(query, Modifier.fillMaxWidth().padding(vertical = 8.dp), hint)
                    if (source == Source.Songs) {
                        val page = remember(term) {
                            if (term.isBlank()) null else catalogList(TrackSummary::id) { offset, limit ->
                                if (offset == 0) delay(260)
                                s.repository.searchTracks(term, offset, limit)
                            }
                        }
                        val quick = remember {
                            val recent = s.recent.take(20) + s.daily.take(20)
                            if (session.multi == null) {
                                val queue = picks.queued
                                recent.distinctBy { it.id }.sortedBy { it.id in queue }
                            }
                            else (listOfNotNull(s.track) + s.upcoming.take(50) + recent).distinctBy { it.id }
                        }
                        key(term) {
                            Tracks(if (page == null) quick else page.items, page, picks, session, pick)
                        }
                    } else {
                        Collections(s, source, albums, term, reveal) { focus.clearFocus(); collection = it }
                    }
                }
            }
        }) { ref ->
        val page = remember(ref) { ref.tracks(s.repository) }
        Column(Modifier.fillMaxSize()) {
            Tracks(page.items, page, picks, session, pick)
        }
    }
    if (picks.multiple) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (picks.loadingAll) {
                Label("正在读取歌单", modifier = Modifier.weight(1f))
                FilledTonalButton({ picks.loadingAll = false }) { Text("停止") }
            } else if (picks.job != null) {
                Label("已添加 ${picks.progress} / ${picks.total} 首", modifier = Modifier.weight(1f))
                FilledTonalButton({ picks.job?.cancel() }) { Text("停止") }
            } else {
                TextButton({ picks.selected.clear() }, enabled = picks.selected.isNotEmpty()) { Text("清空") }
                Button({ submit(picks.selected.values.sortedBy { it.first }.map { it.second }) }, Modifier.weight(1f),
                    enabled = !session.busy && picks.selected.isNotEmpty()) {
                    Text(if (picks.selected.isEmpty()) "请选择歌曲" else "添加 ${picks.selected.size} 首")
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Collections(s: PlayerState, source: Source, albums: CatalogPage<CatalogEntry>?,
    term: String, reveal: RowReveal, open: (CollectionRef) -> Unit) {
    val albumPage = albums.takeIf { source == Source.Albums }
    val lists = s.userLists
    val loaded = albumPage?.items
    val rows = remember(source, lists, loaded, term) {
        if (loaded != null) loaded.filter { album ->
            album.name.contains(term, true) || album.artists.any { it.contains(term, true) }
        }.map {
            CollectionRef(source, Sleeve(it.id, it.coverUrl), it.name, it.artists.joinToString(" / "))
        } else lists.filter { it.name.contains(term, true) }.map {
            val kind = when {
                it.isLikedPlaylist -> "我喜欢的音乐"
                it.libraryKind == PlaylistKind.Saved -> "收藏"
                else -> "自建"
            }
            CollectionRef(source, it.sleeve, if (it.isLikedPlaylist) kind else it.name,
                if (it.isLikedPlaylist) "${it.trackCount} 首" else "$kind  ${it.trackCount} 首")
        }
    }
    if (source == Source.Lists && !s.libraryListsReady) {
        if (s.feedStatus[Feed.Lists] == "加载失败")
            TextButton({ s.retryFeed(Feed.Lists) }) { Text("歌单加载失败，重试") }
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    key(term) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding = PaddingValues(bottom = 12.dp)) {
            itemsIndexed(rows, key = { _, row -> row.sleeve.id.toString() }) { index, row ->
                val bounds = remember { ListRowBounds() }
                Surface({ reveal.capture(bounds.coordinates); open(row) }, bounds.modifier.fillMaxWidth().testTag("room-collection-${row.sleeve.id}"),
                    shape = groupedRowShape(index == 0, index == rows.lastIndex),
                    color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Artwork(row.sleeve, Modifier.size(48.dp), radius = 12.dp)
                        Column(Modifier.weight(1f)) {
                            Label(row.name, MaterialTheme.typography.titleSmall)
                            if (row.caption.isNotBlank()) Label(row.caption, MaterialTheme.typography.bodySmall, muted = true)
                        }
                        Symbol(Glyph.Forward, Modifier.size(20.dp))
                    }
                }
            }
            tail(albumPage, rows.isEmpty(), if (term.isNotBlank()) "没有匹配的结果"
                else if (source == Source.Albums) "还没有收藏专辑" else "还没有歌单")
        }
    }
}

@Composable
private fun ColumnScope.Tracks(items: List<TrackSummary>, page: CatalogPage<TrackSummary>?,
    picks: Picks, session: TogetherSession, pick: (TrackSummary) -> Unit) {
    val songs = remember(items) { items.filterNot { it.id == 0uL || it.id.isDeviceSong } }
    // Search results are open-ended. A playlist, in contrast, has an explicit
    // track count and can be selected without manually scrolling every page.
    if (picks.loadingAll && page != null && page.total != null) {
        LaunchedEffect(page) {
            try {
                while (!page.complete) {
                    if (page.loading) snapshotFlow { page.loading }.first { !it } else page.loadMore()
                    if (page.failed) return@LaunchedEffect
                }
                if (picks.loadingAll && picks.multiple) page.items.forEach {
                    if (!it.id.isDeviceSong && it.id != 0uL && picks.available(it)) picks.select(it)
                }
            } finally { picks.loadingAll = false }
        }
    }
    // Cached LazyColumn rows can be detached when a batch completes. Read the
    // mode in composition so a detached Surface never observes the reset.
    val multiple = picks.multiple
    if (multiple && songs.isNotEmpty()) {
        val more = page?.complete == false
        val fullList = more && page.total != null
        val selectable = songs.filter(picks::available)
        val all = !fullList && selectable.isNotEmpty() && selectable.all { it.id in picks.selected }
        TextButton({
            if (fullList) picks.loadingAll = true
            else selectable.forEach { song ->
                if (all) picks.selected.remove(song.id) else picks.select(song)
            }
        }, enabled = !session.busy && !picks.loadingAll && (fullList || selectable.isNotEmpty())) {
            Text(when {
                picks.loadingAll -> "已读取 ${page?.offset} / ${page?.total} 首"
                fullList -> "全选歌单"
                all -> "取消全选"
                more -> "全选已加载的 ${selectable.size} 首"
                else -> "全选"
            })
        }
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(bottom = 12.dp)) {
        itemsIndexed(songs, key = { _, song -> song.id.toString() }) { i, song ->
            val confirmed = song.id in picks.confirmed
            val queued = song.id in picks.queued
            val selected = song.id in picks.selected
            val colors = MaterialTheme.colorScheme
            Surface({ pick(song) }, Modifier.fillMaxWidth().testTag("room-song-${song.id}")
                .semantics { if (multiple) this.selected = selected },
                enabled = !session.busy && !picks.loadingAll && !confirmed && !queued, shape = groupedRowShape(i == 0, i == songs.lastIndex),
                color = if (selected) colors.secondaryContainer else colors.surfaceContainer) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Artwork(song.sleeve, Modifier.size(42.dp))
                    SongCaption(song, Modifier.weight(1f), maxLines = 2)
                    when {
                        confirmed -> Label("已添加", MaterialTheme.typography.labelMedium, color = colors.primary)
                        queued -> Label("已在队列", MaterialTheme.typography.labelMedium, muted = true)
                        multiple -> Checkbox(selected, onCheckedChange = null)
                        else -> Symbol(Glyph.Add, color = colors.primary)
                    }
                }
            }
        }
        if (!picks.loadingAll) tail(page, songs.isEmpty(), if (page == null) "搜索一首歌开始吧" else "没有可点的歌曲")
    }
}

private fun LazyListScope.tail(page: CatalogPage<*>?, empty: Boolean, text: String) {
    if (page != null && !page.complete) item {
        val scope = rememberCoroutineScope()
        if (page.failed) TextButton({ scope.launch { page.loadMore() } }) { Text("加载失败，点此重试") }
        else {
            LaunchedEffect(page, page.offset) { page.loadMore() }
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }
    } else if (empty) item { Label(text, muted = true, modifier = Modifier.padding(16.dp)) }
}
