package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import studio.iey.theme.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.*
import kotlin.time.Instant
import studio.iey.data.*
import studio.iey.navigation.*

private fun dateLabel(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()

private val factSections = listOf("metadata", "credits")
private val factTitles = setOf("作词", "作曲", "编曲", "制作人", "录音", "录音师", "混音", "混音师",
    "母带工程师", "和声", "曲风", "语种", "BPM", "发行时间")

private fun songFacts(root: JsonObject): Map<String, String> = buildMap {
    val song = root.rows("songs").firstOrNull()
    song?.text("publishTime")?.toLongOrNull()?.takeIf { it > 0 }?.let { put("发行日期", dateLabel(it)) }
    (song?.get("alia") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?.joinToString(" / ")?.takeIf(String::isNotBlank)?.let { put("别名", it) }
    val wiki = root.obj("data").rows("blocks").firstOrNull { it.text("bizCode") == "songDetailNewSongWiki" }
        ?.obj("rnData") ?: return@buildMap
    val values = mutableMapOf<String, MutableSet<String>>()
    for (block in wiki.rows("blocks")) {
        val code = block.text("blockCode")
        if (code != "wikiSubBlockSongInfoVo" && code != "wikiSubBlockBaseInfoVo") continue
        for (item in block.obj("blockInfo").rows("wikiSubElementVos")) {
            val title = item.text("title") ?: continue
            if (title !in factTitles) continue
            val parts = item.rows("wikiSubMetaVos").mapNotNull { it.text("text") }
                .ifEmpty { listOfNotNull(item.text("content")) }
            if (title == "BPM" && (parts.firstOrNull()?.toDoubleOrNull() ?: 0.0) <= 0) continue
            if (parts.isNotEmpty()) values.getOrPut(title) { linkedSetOf() }.addAll(parts)
        }
    }
    values.forEach { (title, parts) ->
        put(if (title == "发行时间") "发行日期" else title, parts.joinToString(" / "))
    }
}

@Composable
internal fun QueueContent(s: PlayerState, modifier: Modifier, phone: Boolean = false) {
    val session = s.together
    if (session?.multi != null) {
        RoomQueue(s, session, modifier)
        return
    }
    var history by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        ConnectedButtonGroup(listOf("待播", "历史"), if (history) 1 else 0,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), "queue-section") { history = it == 1 }
        if (!history) QueuePanel(s, false, Modifier.weight(1f), pinned = true)
        else QueueHistory(s, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
            if (phone) s.phonePage = 0
        }
    }
}

@Composable
internal fun QueueHistory(s: PlayerState, modifier: Modifier, selected: () -> Unit) {
    BoxWithConstraints(modifier) {
        val t = IeyDensityTokens.at(maxWidth)
        val songs = s.recent
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (songs.isEmpty()) item { Text("暂无播放记录", Modifier.padding(16.dp)) }
            items(songs.size) { i -> TrackRow(i, s, t, songs, "recent", onChoose = selected) }
        }
    }
}

@Composable
internal fun SongDetails(s: PlayerState, song: TrackSummary, modifier: Modifier, load: Boolean = true,
    preview: ListeningReturn? = null) = key(song.id, s.accountGeneration) {
    val api = s.repository as? CompanionRepository
    val catalogue = s.repository as? TrackCollections
    val cache = remember { s.songContext(song.id) }
    val facts by remember(cache) {
        derivedStateOf { buildMap { factSections.forEach { putAll(cache.sections[it].orEmpty()) } } }
    }
    val related = cache.similar.orEmpty()
    val albums = cache.albums.orEmpty()
    val lists = cache.lists.orEmpty()
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(retry, load) {
        if (!load || song.id.isDeviceSong) return@LaunchedEffect
        failed = false
        try {
            coroutineScope {
                if (api != null) {
                    for (section in factSections) if (section !in cache.sections) launch {
                        if (section == "metadata") loading = true
                        val data = optional { songFacts(api.songContext(song.id, section)) }
                        if (data != null) cache.sections[section] = data else if (section == "metadata") failed = true
                    }
                    if (cache.lists == null) launch {
                        cache.lists = optional { api.songContext(song.id, "playlists").contextPlaylists() }
                    }
                }
                launch { s.loadAllTimeRanking() }
                if (catalogue != null && cache.similar == null) launch {
                    cache.similar = optional { catalogue.similarTracks(song.id) }?.take(6)
                }
                if (cache.albums == null) song.artistRefs.firstOrNull()?.let { artist -> launch {
                    cache.albums = optional { s.repository.artistAlbums(artist.id, 0, 5) }
                        ?.filter { it.id != song.albumId }?.take(4)
                } }
            }
        } finally { loading = false }
    }
    val docked = LocalPaneDocked.current
    val scroll = rememberLazyListState(preview?.scrollIndex ?: 0, preview?.scrollOffset ?: 0)
    fun browse(route: String, list: PlaylistSummary? = null) {
        s.openFromListening(route, docked, list, scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset)
    }
    val stream = s.stream?.takeIf { it.songId == song.id }
    val plays = s.allTimeRanking?.find { it.track.id == song.id }?.plays
    val local = s.history.value.stats(song.id)
    val recent = s.recentHistory.firstOrNull { it.track.id == song.id }?.playedAtMs
    BoxWithConstraints(modifier.testTag("song-details")) {
        val t = IeyDensityTokens.at(maxWidth)
        LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Artwork(song.sleeve, Modifier.size(76.dp), 16.dp, onPalette = { s.cacheTrackPalette(song.sleeve, it) })
                    Column(Modifier.weight(1f)) {
                        Text(song.name, style = MaterialTheme.typography.titleLarge)
                        Text(song.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!song.id.isDeviceSong) MusicLinkButton(s, MusicLinkKind.Song, song.id, song.name)
                }
            }
            if (s.inspected != null && s.track != null && s.track?.id != song.id) item {
                TextButton({ s.inspected = null }) { Text("返回正在播放") }
            }
            val hasAlbum = song.album.isNotBlank()
            if (hasAlbum) item {
                SearchResultRow(song.album, "收录专辑", song.sleeve, 0, song.artistRefs.size,
                    open = song.albumId?.let { id -> { browse("album/$id") } })
            }
            itemsIndexed(song.artistRefs) { i, ref ->
                LaunchedEffect(ref.id, load) {
                    if (load && ref.id !in cache.portraits) {
                        s.artistPortrait(ref.id)?.let { cache.portraits[ref.id] = it }
                    }
                }
                SearchResultRow(ref.name, "艺人", Sleeve(ref.id, cache.portraits[ref.id]), i + (if (hasAlbum) 1 else 0),
                    song.artistRefs.lastIndex + (if (hasAlbum) 1 else 0), round = true) { browse("artist/${ref.id}") }
            }
            if (facts.isNotEmpty()) item {
                DetailHeading("歌曲百科与创作人员")
                DetailGroup { facts.forEach { (name, value) -> DetailValue(name, value) } }
            }
            if (stream != null) item {
                DetailHeading("音频信息")
                DetailGroup {
                    stream.actualQuality?.let { QualityLabel(it) }
                    audioDetails(stream.format).forEach { (label, value) -> DetailValue(label, value) }
                    formatSize(stream.format)?.let { DetailValue("大小", it) }
                }
            }
            if (plays != null || recent != null || local != null) item {
                DetailHeading("我的播放统计")
                DetailGroup {
                    if (plays != null) DetailValue("云端播放", "$plays 次")
                    if (local != null) {
                        DetailValue("本机播放", "${local.localPlays} 次")
                        DetailValue("本机首次", dateLabel(local.firstLocalPlayMs))
                        if (local.heardSeconds > 0) {
                            val seconds = local.heardSeconds
                            DetailValue("本机时长", if (seconds < 60) "$seconds 秒" else "${seconds / 60} 分 ${seconds % 60} 秒")
                        }
                    }
                    if (recent != null) DetailValue("最近播放", dateLabel(recent))
                }
            }
            if (related.isNotEmpty()) item { DetailHeading("相似歌曲") }
            items(related.size) { i -> TrackRow(i, s, t, related, "similar/${song.id}") }
            if (lists.isNotEmpty()) item { DetailHeading("包含这首歌的歌单") }
            itemsIndexed(lists) { i, list ->
                SearchResultRow(list.name, if (list.trackCount > 0) "${list.trackCount} 首" else "歌单",
                    Sleeve(list.id, list.coverUrl), i, lists.lastIndex) {
                    browse("list/${list.id}", list)
                }
            }
            if (albums.isNotEmpty()) item { DetailHeading("艺人的其他专辑") }
            itemsIndexed(albums) { i, album ->
                SearchResultRow(album.name, album.publishedMs?.let(::dateLabel) ?: "专辑",
                    Sleeve(album.id, album.coverUrl), i, albums.lastIndex) { browse("album/${album.id}") }
            }
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (failed) item { TextButton({ retry++ }) { Text("重新加载歌曲资料") } }
        }
    }
}

@Composable
private fun DetailHeading(label: String) {
    Text(label, Modifier.padding(top = 14.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun DetailGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = groupedRowShape(true, true),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun DetailValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(label, MaterialTheme.typography.bodyMedium, muted = true, modifier = Modifier.width(94.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
