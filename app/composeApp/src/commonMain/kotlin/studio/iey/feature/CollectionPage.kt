package studio.iey.feature

import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalDensity

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.DeviceMusicSource
import studio.iey.data.QrLoginRepository
import studio.iey.data.artist
import studio.iey.data.TrackCollections
import studio.iey.data.TrackSummary
import studio.iey.navigation.request
import studio.iey.navigation.Feed
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

internal fun TrackSummary.matchesQuery(needle: String) = needle.isEmpty() ||
    name.contains(needle, true) || album.contains(needle, true) || artists.any { it.contains(needle, true) }


@Composable
internal fun CollectionPage(s: PlayerState, t: IeyDensityTokens, liked: Boolean, inset: Dp) {
    val route = if (liked) "liked" else "recent"
    val tracks = if (liked) s.favorites.toList() else s.recent
    val authenticated = s.nickname != null || s.repository !is QrLoginRepository
    val feed = if (liked) Feed.Likes else Feed.Recent
    TrackCollection(s, t, inset, route, if (liked) "我喜欢的音乐" else "最近播放", tracks,
        s.feedStatus[feed], if (liked) "点歌曲的爱心，收藏到这里" else "播放过的歌曲会出现在这里", authenticated) { s.retryFeed(feed) }
}

@Composable
internal fun DeviceCollectionPage(s: PlayerState, t: IeyDensityTokens, inset: Dp) {
    DeviceTracks(s.deviceMusic ?: return) { songs, status, retry ->
        TrackCollection(s, t, inset, "device", "本地音乐", songs, status, "选择设备上的音乐文件", true, retry = retry)
    }
}

@Composable
internal fun DeviceTracks(source: DeviceMusicSource, content: @Composable (List<TrackSummary>, String?, () -> Unit) -> Unit) {
    var retry by remember(source) { mutableIntStateOf(0) }
    var failed by remember(source, retry) { mutableStateOf(false) }
    val library = source.library
    if (library == null) LaunchedEffect(source, retry) {
        request(source::open, {}, { failed = true })
    }
    val status = if (library != null) null else if (failed) "读取本地音乐失败" else "正在读取本地音乐"
    content(library?.songs.orEmpty(), status) { retry++ }
}

@Composable
internal fun RemoteCollectionPage(s: PlayerState, t: IeyDensityTokens, route: String, inset: Dp) {
    val api = s.repository as? TrackCollections ?: return
    val owner = s.account?.id
    val cloud = route == "cloud"
    val reuseCloud = cloud && !LocalMobileUi.current
    val heart = route.startsWith("heart/")
    val shared = route.startsWith("shared-song/")
    key(route, owner) {
        var contents by remember { mutableStateOf<studio.iey.data.CloudContents?>(null) }
        var retry by remember { mutableIntStateOf(0) }
        var tracks by remember { mutableStateOf(emptyList<TrackSummary>()) }
        var status by remember(retry) { mutableStateOf<String?>("正在加载歌曲") }
        LaunchedEffect(api, retry) {
            if ((cloud || heart) && owner == null) { status = null; return@LaunchedEffect }
            request({
                when {
                    heart -> (api as studio.iey.data.ListeningServices).heartTracks(requireNotNull(owner),
                        route.substringAfter('/').substringBefore('/').toULong(), route.substringAfterLast('/').toULong())
                    cloud -> (if (reuseCloud) s.cloudContents(requireNotNull(owner)) else api.cloudTracks(requireNotNull(owner)))
                        .also { contents = it }.tracks
                    shared -> listOf(api.trackDetail(route.substringAfter('/').toULong()))
                    else -> api.similarTracks(route.substringAfter('/').toULong())
                }
            },
                { tracks = it; status = null }, { status = "歌曲加载失败" })
        }
        TrackCollection(s, t, inset, route, if (heart) "心动模式" else if (cloud) "音乐云盘" else if (shared) "分享的歌曲" else "相似歌曲", tracks, status,
            if (cloud) "云盘里还没有歌曲" else "暂时没有相似歌曲", !(cloud || heart) || owner != null, contents) {
            if (reuseCloud && owner != null) s.invalidateCloud(owner)
            retry++
        }
    }
}

@Composable
private fun TrackCollection(s: PlayerState, t: IeyDensityTokens, inset: Dp, route: String, title: String,
    tracks: List<TrackSummary>, status: String?, empty: String, authenticated: Boolean, cloud: studio.iey.data.CloudContents? = null, retry: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val liked = route == "liked"
    val recent = route == "recent"
    var editing by rememberSaveable(route) { mutableStateOf(false) }
    val inputFilter = rememberListFilter(route)
    var order by rememberSaveable(route) { mutableStateOf(TrackOrder.Original) }
    RestoreList(route, inputFilter) { sort, show -> order = sort; editing = show }
    val needle = inputFilter.value.text.trim()
    val result = filteredTracks(tracks, needle, order)
    val visible = result.orEmpty()
    val source = if (needle.isEmpty() && order == TrackOrder.Original) route else "$route/${order.name}/$needle"
    val duration = remember(visible) { visible.sumOf { it.durationMs } / 1000 }
    val days = if (recent && order == TrackOrder.Original) {
        val zone = TimeZone.currentSystemDefault()
        remember(s.recentHistory, zone) {
            s.recentHistory.associate { entry ->
                entry.track.id to entry.playedAtMs?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(zone).date }
            }
        }
    } else emptyMap()
    val dated = days.values.any { it != null }
    val state = rememberLazyListState()
    var previousSource by remember { mutableStateOf(source) }
    LaunchedEffect(source) {
        if (previousSource != source) state.requestScrollToItem(0)
        previousSource = source
    }
    val compact = t.size == SizeClass.Compact
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        val wide = maxWidth >= 780.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val shortWide = LocalMobileUi.current && maxWidth >= 480.dp && maxHeight < 330.dp
        Column(Modifier.fillMaxSize()) {
            val count = if (result == null) null else if (needle.isEmpty()) "${tracks.size} 首" else "找到 ${visible.size} 首"
            val origin = if (recent && !authenticated) {
                if (s.history.persistent) "本机记录" else "本次使用"
            } else null
            val detail = listOfNotNull(origin, count, if (duration > 0) listeningDuration(duration) else null)
                .joinToString("　")
            val heartMode = route.startsWith("heart/")
            val banner = (liked || recent || heartMode) && !editing && this@BoxWithConstraints.maxHeight >= 490.dp
            val labeledPlay = banner && compact && this@BoxWithConstraints.maxWidth >= 300.dp * LocalDensity.current.fontScale
            val playback: @Composable (Boolean) -> Unit = { small ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (visible.isNotEmpty()) {
                        val iconOnly = small || compact && !labeledPlay
                        CollectionPlayback(s, visible, source, title,
                            shuffle = if (!small && visible.size > 1) ({ s.startShuffled(visible, source) }) else null,
                            filtered = needle.isNotBlank(), iconOnly = iconOnly,
                            modifier = if (compact && !iconOnly) Modifier.weight(1f) else Modifier)
                    }
                    if (!small && liked && tracks.isNotEmpty() && !editing && s.repository is studio.iey.data.ListeningServices) {
                        s.userLists.firstOrNull { it.isLikedPlaylist }?.let { list ->
                            FilledTonalButton(onClick = {
                                val seed = tracks.firstOrNull { it.id == s.track?.id } ?: tracks.first()
                                s.open("heart/${list.id}/${seed.id}")
                            }, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
                                Symbol(Glyph.Heart, Modifier.size(18.dp), filled = true)
                                Spacer(Modifier.width(6.dp))
                                Text("心动模式")
                            }
                        }
                    }
                }
            }
            val dock = remember(state) { DockedImage(state) }
            val size = if (compact) 64.dp else 116.dp
            val emblem: @Composable (Modifier) -> Unit = { slot ->
                Box(slot.background(cs.primary, RoundedCornerShape(32, 32, 32, 10)), contentAlignment = Alignment.Center) {
                    Symbol(if (recent) Glyph.History else Glyph.Heart, Modifier.fillMaxSize(.52f), cs.onPrimary, filled = !recent)
                }
            }
            val expandedHeader: @Composable () -> Unit = {
                Surface(shape = RoundedCornerShape(28.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(if (compact) 14.dp else 20.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp)) {
                        emblem(dock.origin(Modifier.size(size)))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(title, style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge)
                            if (tracks.isNotEmpty()) {
                                Text(detail, style = MaterialTheme.typography.bodyMedium)
                                if (!compact) playback(false)
                            }
                        }
                        if (wide) {
                            val demo = LocalDemoArtwork.current
                            val covers = remember(tracks, demo) {
                                tracks.asSequence().filter { demo || !it.coverUrl.isNullOrBlank() }
                                    .distinctBy { it.coverUrl ?: it.album }.take(2).toList()
                            }
                            covers.forEachIndexed { index, song ->
                                Artwork(song.sleeve, Modifier.size(size).testTag("collection-accent"), shape = collectionAccentShape(index))
                            }
                        }
                    }
                }
                if (compact && tracks.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    playback(false)
                }
                Spacer(Modifier.height(14.dp))
            }
            val heading: @Composable () -> Unit = {
                Label(title, if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge, maxLines = 2)
                if (tracks.isNotEmpty()) Label(detail, MaterialTheme.typography.bodyMedium, muted = true)
            }
            val shortInput = editing && LocalMobileUi.current && this@BoxWithConstraints.maxHeight < 280.dp &&
                WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val add = if (route == "device") studio.iey.data.LocalImportMusic.current else null
            val collapse = if (banner && visible.isNotEmpty()) state.headerProgress else 0f
            Row(Modifier.fillMaxWidth().zIndex(1f).topBarBackground(scrollColor(collapse)).testTag("page-toolbar").padding(vertical = if (shortInput) 2.dp else if (LocalToolbarNavigation.current) 4.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (editing) {
                    ListFilter(inputFilter, Modifier.weight(1f).testTag("collection-filter")) {
                        editing = false
                    }
                } else {
                    DetailBack(s)
                    if (shortWide) {
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Label(title, MaterialTheme.typography.titleMedium)
                            if (tracks.isNotEmpty()) Label(detail, MaterialTheme.typography.bodySmall, muted = true)
                        }
                        if (tracks.isNotEmpty()) playback(false)
                        Spacer(Modifier.width(8.dp))
                    } else if (banner && visible.isNotEmpty()) {
                        dock.Slot(emblem)
                        val reveal = ((dock.progress - .2f) / .8f).ease()
                        Box(Modifier.weight(1f).padding(start = dock.titleInset() + 6.dp, end = 4.dp)) {
                            if (reveal > 0f) Label(title, MaterialTheme.typography.titleMedium, modifier = Modifier.arrive(reveal))
                        }
                        if (collapse > .78f) Box(Modifier.arrive(((collapse - .78f) / .20f).ease())) { playback(true) }
                    } else Spacer(Modifier.weight(1f))
                    if (add != null) FilledTonalButton(onClick = add) { Text("添加音乐") }
                    if (tracks.isNotEmpty()) Action(Glyph.Search, "在列表中查找", { editing = true }, ActionTone.Ghost, size = 48.dp)
                }
                if (tracks.isNotEmpty()) {
                    val original = if (liked) "收藏顺序" else if (recent) "最近优先" else "默认顺序"
                    fun label(value: TrackOrder) = if (value == TrackOrder.Original) original else value.label
                    SortMenu(order, listOf(TrackOrder.Original, TrackOrder.Title, TrackOrder.Artist), ::label, { order = it }) {
                        Action(Glyph.Sort, label(order), it, ActionTone.Ghost, size = 48.dp)
                    }
                }
            }
            if (!shortInput) {
                if (editing) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Label(detail, MaterialTheme.typography.bodyMedium, muted = true, modifier = Modifier.weight(1f), maxLines = 2)
                        if (add != null) FilledTonalButton(onClick = add) { Text("添加音乐") }
                        playback(false)
                    }
                } else if (!shortWide && !banner) {
                    heading()
                    if (tracks.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        playback(false)
                    }
                }
                if (!shortWide && !editing && !banner) Spacer(Modifier.height(16.dp))
                if (cloud != null) CloudTools(s, cloud, retry)
            }
            if (banner && visible.isEmpty()) expandedHeader()
            if (visible.isNotEmpty()) {
                LocateSong(state, visible, if (banner) 1 else 0)
                LazyColumn(Modifier.fillMaxSize().testTag("collection-list"), state = state,
                    contentPadding = PaddingValues(bottom = inset + t.gutter), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (banner) item("collection-header") { Column { expandedHeader() } }
                    itemsIndexed(visible, key = { _, item -> item.id.toString() }) { index, song ->
                        val day = days[song.id]
                        val first = index == 0 || dated && day != days[visible[index - 1].id]
                        val last = index == visible.lastIndex || dated && day != days[visible[index + 1].id]
                        Column {
                            if (dated && first) {
                                Text(historyDay(day, s.date), Modifier.padding(start = 10.dp, top = 10.dp, bottom = 6.dp)
                                    .testTag("history-day"), style = MaterialTheme.typography.titleSmall, color = cs.tertiary)
                            }
                            TrackRow(index, s, t, visible, source, first, last, wideColumns = wide, segmented = true, titleColumnWeight = .56f)
                        }
                    }
                }
            } else Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                when {
                    result == null -> LoadingTracks("正在整理曲目")
                    tracks.isEmpty() && status != null && (!liked || authenticated) ->
                        StatusLine(status, loading = { LoadingTracks(it) }, retry = retry)
                    needle.isNotEmpty() -> Label("没有匹配的曲目", MaterialTheme.typography.titleMedium)
                    route.startsWith("heart/") && !authenticated -> Button(onClick = s::requestLogin) { Text("登录后使用心动模式") }
                    route == "cloud" && !authenticated -> Button(onClick = s::requestLogin) { Text("登录后查看音乐云盘") }
                    liked && !authenticated -> Button(onClick = s::requestLogin) { Text("登录后查看喜欢的音乐") }
                    else -> StatusLine(status ?: empty, retry = retry)
                }
            }
        }
    }
}


private fun historyDay(day: LocalDate?, today: LocalDate): String = when (day) {
    null -> "其他播放记录"
    today -> "今天"
    today.minus(1, DateTimeUnit.DAY) -> "昨天"
    else -> if (day.year == today.year) "${day.month.ordinal + 1}月${day.day}日" else "${day.year}年${day.month.ordinal + 1}月${day.day}日"
}

internal fun collectionAccentShape(index: Int) = if (index == 0)
    RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomEndPercent = 6, bottomStartPercent = 6)
else RoundedCornerShape(topStartPercent = 6, topEndPercent = 6, bottomEndPercent = 50, bottomStartPercent = 50)
