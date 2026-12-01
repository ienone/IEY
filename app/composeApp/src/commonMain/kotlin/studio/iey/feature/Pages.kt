@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.graphics.shapes.Morph
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun SharedTransitionScope.Pages(
    route: String,
    s: PlayerState,
    t: IeyDensityTokens,
    transport: TransportMotion,
    dockInset: Dp,
) {
    val compact = t.size == SizeClass.Compact
    val home = route == Tab.Home.name
    if (compact && route.startsWith("artist/")) {
        CatalogPage(s, t, route.substringAfter('/').toULong(), artist = true, dockInset = dockInset)
        return
    }
    Column(
        Modifier.widthIn(max = t.maxContent)
            .fillMaxWidth()
            .then(if (home) Modifier.testTag("home-scroll") else Modifier)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = t.gutter)
            .padding(
                top = if (compact) 12.dp else if (home) 24.dp else 16.dp,
                bottom = t.gutter + dockInset,
            ),
        verticalArrangement =
            Arrangement.spacedBy(
                if (home && !compact) 30.dp else if (compact && !home) 12.dp else 16.dp
            ),
    ) {
        if (compact && route in listOf(Tab.Home.name, Tab.Discover.name, Tab.Library.name))
            SearchHeader(s, compact)
        if (route in listOf(Tab.Discover.name, "new"))
            LaunchedEffect(s.repository, s.retry) { s.loadNewSongs() }
        when {
            route.startsWith("list/") ->
                PlaylistDetailPage(route.substringAfter('/').toULong(), s, t, transport)
            route.startsWith("artist/") || route.startsWith("album/") ->
                CatalogPage(s, t, route.substringAfter('/').toULong(), artist = route.startsWith("artist/"))
            route == "daily" -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface)
                    Label(s.recommendationTitle, MaterialTheme.typography.headlineLarge)
                }
                if (s.daily.isEmpty()) StatusLine(s.songsStatus) { s.retry++ }
                else GroupedTracks(s.daily, s, t, "daily")
            }
            route == Tab.Home.name -> HomePage(s, t, transport)
            route == Tab.Discover.name -> DiscoverPage(s, t)
            route in libraryLinks.map { it.route } -> PersonalPage(route, s, t)
            route == "new" -> {
                PageTitle("推荐新歌", s)
                if (s.newSongs.isEmpty())
                    StatusLine(s.feedStatus[Feed.NewSongs] ?: "暂无新歌") { s.retry++ }
                else GroupedTracks(s.newSongs, s, t, "new")
            }
            route == "userplaylists" -> {
                PageTitle("自建与收藏歌单", s)
                SleeveGallery(s.libraryPlaylists, s, all = true)
            }
            route == "playlists" -> {
                PageTitle("推荐歌单", s)
                SleeveGallery(s.playlists, s, all = true)
            }
            route == Tab.Library.name -> LibraryPage(s, t)
            route == Tab.Search.name -> SearchPage(s, t)
            route == Tab.Profile.name -> ProfilePage(s)
        }
    }
}

@Composable
private fun SharedTransitionScope.PlaylistDetailPage(
    id: ULong,
    s: PlayerState,
    t: IeyDensityTokens,
    transport: TransportMotion,
) {
    val compact = t.size == SizeClass.Compact
    Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface)
    var detail by remember(id) { mutableStateOf<PlaylistDetail?>(null) }
    val pageSize = 50
    var visibleCount by remember(id) { mutableIntStateOf(pageSize) }
    var retry by remember(id) { mutableIntStateOf(0) }
    var status by remember(id) { mutableStateOf("") }
    val currentId = s.track?.id
    val source = "playlist/$id"
    var shuffleRequest by remember(id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(s.repository, id, visibleCount, retry, currentId, shuffleRequest) {
        var loaded = detail
        while (loaded == null || loaded.tracks.size < loaded.totalTracks) {
            val tracks = loaded?.tracks.orEmpty()
            val visiblePage = tracks.size < visibleCount
            val needsShuffle = shuffleRequest != null && shuffleRequest == s.selectionVersion
            if (!visiblePage && !needsShuffle && (currentId == null || tracks.any { it.id == currentId })) break
            // A song started elsewhere can belong to a later page. Cache that lookup
            // without adding hundreds of off-screen rows to the composition.
            status = if (needsShuffle) "正在准备随机播放" else if (visiblePage) "正在加载歌单" else ""
            var next: PlaylistDetail? = null
            request(
                {
                    s.repository.playlistDetail(id, tracks.size, if (visiblePage) pageSize else 500)
                },
                { next = it },
                { if (visiblePage || needsShuffle) status = "歌单加载失败" },
            )
            val page = next ?: return@LaunchedEffect
            loaded = page.copy(tracks = tracks + page.tracks)
            detail = loaded
            if (page.tracks.isEmpty()) break
        }
        if (shuffleRequest != null && shuffleRequest == s.selectionVersion && loaded != null) {
            val shuffled = loaded.tracks.shuffled()
            if (shuffled.isNotEmpty()) s.play(shuffled.first(), shuffled, "shuffle/$id")
        }
        shuffleRequest = null
        status = ""
    }
    val list =
        detail
            ?: run {
                StatusLine(status) { retry++ }
                return
            }
    val visibleTracks = remember(list.tracks, visibleCount) { list.tracks.take(visibleCount) }
    val containsCurrent =
        remember(list.tracks, currentId) { list.tracks.any { it.id == currentId } }
    val playing = containsCurrent && s.playing
    val morph by
        animateFloatAsState(
            if (playing) 1f else 0f,
            MaterialTheme.motionScheme.defaultSpatialSpec(),
        )
    TonalGroup {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 26.dp),
        ) {
            Artwork(
                Sleeve(id, list.coverUrl ?: list.summary.coverUrl),
                sharedArt("cover$id").size(if (compact) 108.dp else 176.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Label("歌单", MaterialTheme.typography.bodySmall, muted = true)
                Label(
                    list.summary.name,
                    MaterialTheme.typography.headlineLarge,
                    modifier = sharedArt("title$id"),
                    maxLines = 2,
                )
                Label("${list.totalTracks} 首曲目", MaterialTheme.typography.bodySmall, muted = true)
                if (list.tracks.isNotEmpty())
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Transport(
                            playing,
                            morph.coerceIn(0f, 1f),
                            transport.phase,
                            48.dp,
                            description = if (playing) "暂停歌单" else "播放歌单",
                        ) {
                            if (containsCurrent) s.togglePlayback()
                            else {
                                s.play(list.tracks.first(), list.tracks, source)
                                s.expansionTarget = 1f
                            }
                        }
                        Action(
                            Glyph.Shuffle,
                            "随机播放",
                            {
                                shuffleRequest = s.selectionVersion
                            },
                            tone = ActionTone.Ghost,
                        )
                    }
            }
        }
    }
    TonalGroup(segmented = !compact) {
        Label(
            "曲目列表",
            MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(vertical = 10.dp),
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            TrackRows(visibleTracks, s, t, list.tracks, wideColumns = maxWidth >= 840.dp, source = source)
        }
        if (status.isNotEmpty()) StatusLine(status) { retry++ }
        else if (visibleTracks.size < list.totalTracks)
            TextButton(onClick = { visibleCount += pageSize }) { Text("加载更多曲目") }
    }
}

internal data class LibraryLink(val title: String, val icon: Glyph, val route: String)

internal val libraryLinks =
    listOf(
        LibraryLink("我喜欢的音乐", Glyph.Heart, "liked"),
        LibraryLink("最近播放", Glyph.History, "recent"),
        LibraryLink("听歌统计", Glyph.Stats, "stats"),
    )

@Composable
internal fun SearchHeader(s: PlayerState, compact: Boolean) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.weight(1f)) {
            if (!compact && s.stack.lastOrNull() == Tab.Search.name) {
                val focus = remember { FocusRequester() }
                val ink = cs.onSurface
                Row(
                    Modifier.widthIn(max = 480.dp).fillMaxWidth().height(44.dp)
                        .testTag("search-pill").clip(CircleShape).background(cs.surfaceContainerHigh)
                        .clickable { focus.requestFocus() }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Symbol(Glyph.Search, Modifier.size(18.dp), cs.primary)
                    BasicTextField(
                        value = s.query, onValueChange = { s.query = it },
                        modifier = Modifier.weight(1f).focusRequester(focus)
                            .semantics { contentDescription = "搜索歌曲或创作者" },
                        singleLine = true, cursorBrush = SolidColor(cs.primary),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = ink),
                        decorationBox = { input ->
                            Box {
                                if (s.query.isEmpty()) Label("搜索歌曲或创作者", muted = true)
                                input()
                            }
                        },
                    )
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            } else {
                Surface(
                    onClick = {
                        s.open(Tab.Search.name)
                        if (compact) s.searchActive = true
                    },
                    modifier =
                        Modifier.widthIn(max = if (compact) Dp.Unspecified else 480.dp)
                            .fillMaxWidth()
                            .height(if (compact) 38.dp else 44.dp)
                            .testTag("search-pill"),
                    shape = CircleShape,
                    color = cs.surfaceContainerHigh.copy(alpha = .87f),
                ) {
                    Row(
                        Modifier.padding(horizontal = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Symbol(Glyph.Search, Modifier.size(17.dp), cs.onSurfaceVariant)
                        Label("搜索歌曲或歌手", MaterialTheme.typography.bodyMedium, muted = true)
                    }
                }
            }
        }
        if (!compact) {
            Action(Glyph.Stats, "听歌统计", { s.open("stats") }, tone = ActionTone.Ghost, size = 40.dp)
            val inSettings = s.stack.lastOrNull() == Tab.Profile.name
            IconButton(
                onClick = { s.open(Tab.Profile.name) },
                modifier = Modifier.size(40.dp).semantics {
                    selected = inSettings
                    contentDescription = "设置"
                },
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = if (inSettings) cs.primaryContainer else Color.Transparent,
                    contentColor = if (inSettings) cs.onPrimaryContainer else cs.onSurface,
                ),
            ) { Symbol(Glyph.Settings, Modifier.size(20.dp)) }
            val account = s.account
            Surface(
                onClick = { if (s.nickname == null) s.requestLogin() else s.open(Tab.Profile.name) },
                shape = CircleShape,
                color = cs.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.height(36.dp).padding(start = 5.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    AccountAvatar(account?.avatarUrl, Modifier.size(27.dp), 16.dp)
                    Label(
                        s.nickname ?: "登录",
                        MaterialTheme.typography.labelLarge,
                        modifier = Modifier.widthIn(max = 80.dp),
                    )
                }
            }
        }
        Action(
            if (s.dark) Glyph.Sun else Glyph.Moon,
            "切换日夜模式",
            { s.dark = !s.dark },
            tone = ActionTone.Ghost,
            size = 40.dp,
        )
    }
}

@Composable
private fun PageTitle(title: String, s: PlayerState) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface)
        Label(title, MaterialTheme.typography.headlineLarge)
    }
}

@Composable
private fun SharedTransitionScope.LibraryPage(s: PlayerState, t: IeyDensityTokens) {
    val compact = t.size == SizeClass.Compact
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(if (compact) "曲库" else "音乐库", MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
        TextButton(onClick = { s.open("stats") }) {
            Symbol(Glyph.Stats, Modifier.size(17.dp), cs.primary)
            Spacer(Modifier.width(6.dp))
            Text("听歌统计")
        }
    }

    val needsLogin = s.nickname == null && s.repository is QrLoginRepository
    val favorites = s.favorites.toList()
    val covers = remember(favorites) { favorites.distinctBy { it.coverUrl }.filter { !it.coverUrl.isNullOrBlank() }.take(5) }
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cs.secondaryContainer)) {
        val small = maxWidth < 520.dp
        val side = if (small) 104.dp else 132.dp
        val count = ((maxWidth * .54f) / side).toInt().coerceIn(1, 5)
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
            if (needsLogin) s.requestLogin() else s.open("liked")
        }.padding(start = if (small) 16.dp else 24.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Symbol(Glyph.Heart, Modifier.size(16.dp), cs.onSecondaryContainer, filled = true)
                    Label(if (s.likedCount > 0) "${s.likedCount} 首" else "个人收藏", MaterialTheme.typography.labelMedium,
                        color = cs.onSecondaryContainer)
                }
                Label("我喜欢的音乐", if (small) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                    color = cs.onSecondaryContainer)
                if (favorites.isNotEmpty()) {
                    val current = s.queueSource == "liked" && s.track != null
                    val pause = current && s.playing
                    FilledTonalButton(onClick = {
                        if (current) s.togglePlayback() else s.play(favorites.first(), favorites, "liked")
                    }, modifier = Modifier.testTag("library-favorite-play"),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = cs.onSecondaryContainer, contentColor = cs.secondaryContainer)) {
                        Symbol(if (pause) Glyph.Pause else Glyph.Play, Modifier.size(15.dp), LocalContentColor.current)
                        Spacer(Modifier.width(6.dp))
                        Text(if (pause) "暂停" else if (current) "继续播放" else "播放全部")
                    }
                } else {
                    Label(if (needsLogin) "登录查看" else s.feedStatus[Feed.Likes] ?: "收藏的歌曲会出现在这里",
                        MaterialTheme.typography.bodySmall, color = cs.onSecondaryContainer)
                }
            }
            if (covers.isEmpty()) {
                Box(Modifier.size(side).clip(RoundedCornerShape(18.dp)).background(cs.secondary), contentAlignment = Alignment.Center) {
                    Symbol(Glyph.Heart, Modifier.size(side * .42f), cs.onSecondary, filled = true)
                }
            } else covers.take(count).forEach { track ->
                Artwork(track.sleeve, Modifier.size(side), radius = 17.dp)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle("自建与收藏歌单") { s.open("userplaylists") }
        if (s.libraryPlaylists.isNotEmpty()) SleeveGallery(s.libraryPlaylists, s, libraryShelf = true)
        else if (needsLogin) TextButton(onClick = s::requestLogin) { Text("登录后查看歌单") }
        else StatusLine(s.feedStatus[Feed.Lists] ?: "还没有歌单") { s.retry++ }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle("最近播放") { s.open("recent") }
        val recent = s.recent
        if (recent.isEmpty()) StatusLine(s.feedStatus[Feed.Recent] ?: "播放过的歌曲会出现在这里") { s.retry++ }
        else BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 840.dp) 3 else if (maxWidth >= 510.dp) 2 else 1
            Column {
                recent.take(if (columns == 1) 4 else columns * 2).chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { track ->
                            Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                                s.play(track, recent, "recent")
                            }.testTag("library-recent-${track.id}").padding(4.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Artwork(track.sleeve, Modifier.size(44.dp), radius = 8.dp)
                                Column(Modifier.weight(1f)) {
                                    TrackTitle(track.name, s.track?.id == track.id && s.playing, style = MaterialTheme.typography.titleSmall)
                                    Label(track.artist, MaterialTheme.typography.bodySmall, muted = true)
                                }
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonalPage(route: String, s: PlayerState, t: IeyDensityTokens) {
    PageTitle(libraryLinks.first { it.route == route }.title, s)
    if (route == "stats") {
        val stats = s.stats
        TonalGroup {
            Label("本周播放时长（本机）", MaterialTheme.typography.titleMedium)
            Label("${stats.totalSeconds / 60} 分钟", MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(16.dp))
            WeekBars(stats, s.date.dayOfWeek.ordinal)
        }
        if (stats.ranking.isNotEmpty()) {
            Label("本周常听", MaterialTheme.typography.titleLarge)
            val tracks = stats.ranking.map { it.track }
            TonalGroup {
                stats.ranking.forEachIndexed { index, entry ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { s.play(entry.track, tracks) }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Label(
                            (index + 1).toString(),
                            MaterialTheme.typography.labelLarge,
                            modifier = Modifier.width(26.dp),
                        )
                        Artwork(entry.track.sleeve, Modifier.size(40.dp), radius = 8.dp)
                        Column(Modifier.weight(1f)) {
                            TrackTitle(entry.track.name, s.playing && s.track?.id == entry.track.id)
                            Label(
                                entry.track.artist,
                                MaterialTheme.typography.bodySmall,
                                muted = true,
                            )
                        }
                        Label("${entry.plays} 次", MaterialTheme.typography.bodySmall, muted = true)
                    }
                }
            }
        }
        s.feedStatus[Feed.Stats]?.let { StatusLine(it) { s.retry++ } }
    } else {
        val liked = route == "liked"
        val songs = if (liked) s.favorites.toList() else s.recent
        if (!liked && s.nickname == null && s.repository is QrLoginRepository)
            Label("本次使用", MaterialTheme.typography.labelLarge, muted = true)
        if (songs.isNotEmpty()) GroupedTracks(songs, s, t, route)
        else if (liked && s.repository is QrLoginRepository && s.nickname == null)
            TextButton(onClick = s::requestLogin) { Text("登录后查看喜欢的音乐") }
        else
            StatusLine(
                s.feedStatus[if (liked) Feed.Likes else Feed.Recent]
                    ?: if (liked) "点歌曲的爱心，收藏到这里" else "播放过的歌曲会出现在这里"
            ) {
                s.retry++
            }
    }
}

@Composable
private fun SharedTransitionScope.SearchPage(s: PlayerState, t: IeyDensityTokens) {
    val cs = MaterialTheme.colorScheme
    if (s.stack.size > 1) PageTitle("搜索", s)
    else Label("搜索", MaterialTheme.typography.headlineLarge)
    if (t.size != SizeClass.Compact) {
        SearchResults(s, t)
        return
    }
    AnimatedVisibility(!s.searchActive) {
        val scope = this
        Surface(
            onClick = { s.searchActive = true },
            modifier =
                Modifier.sharedBounds(rememberSharedContentState("query"), scope).fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = cs.secondaryContainer.copy(alpha = 0.88f),
        ) {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Symbol(Glyph.Search, Modifier.size(22.dp), cs.onSecondaryContainer)
                Label(
                    s.query.ifBlank { "搜索音乐或创作者" },
                    MaterialTheme.typography.titleMedium,
                    color = cs.onSecondaryContainer.copy(alpha = 0.78f),
                )
            }
        }
    }
    if (!s.searchActive) SearchResults(s, t)
}

@Composable
internal fun Facets(labels: List<String>, selected: Int, onClick: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Column(
                Modifier.selectable(active, role = Role.Tab) { onClick(index) }
                    .padding(horizontal = 4.dp)
                    .heightIn(min = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Label(
                    label,
                    if (active) MaterialTheme.typography.labelLarge
                    else MaterialTheme.typography.bodyMedium,
                    color = if (active) colors.onSurface else colors.onSurfaceVariant,
                )
                Spacer(
                    Modifier.padding(top = 5.dp)
                        .size(16.dp, 2.dp)
                        .background(if (active) colors.primary else Color.Transparent)
                )
            }
        }
    }
}

@Composable
internal fun SectionTitle(
    name: String,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleLarge,
    action: () -> Unit,
) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = action)
            .heightIn(min = 40.dp)
            .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Label(name, style)
        Symbol(
            Glyph.Down,
            Modifier.size(14.dp).rotate(-90f),
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun SharedTransitionScope.sharedArt(key: String): Modifier {
    val motion = MaterialTheme.motionScheme
    return Modifier.sharedBounds(
        rememberSharedContentState(key),
        LocalNavAnimatedContentScope.current,
        boundsTransform = { _, _ -> motion.defaultSpatialSpec() },
    )
}

@Composable
fun GroupedTracks(
    songs: List<TrackSummary>,
    s: PlayerState,
    t: IeyDensityTokens,
    source: String? = null,
) {
    TonalGroup(segmented = t.size != SizeClass.Compact) { TrackRows(songs, s, t, source = source) }
}

@Composable
internal fun TrackRows(
    songs: List<TrackSummary>,
    s: PlayerState,
    t: IeyDensityTokens,
    sequence: List<TrackSummary> = songs,
    wideColumns: Boolean = false,
    source: String? = null,
    segmented: Boolean = t.size != SizeClass.Compact,
) {
    Column(verticalArrangement = Arrangement.spacedBy(if (segmented) 2.dp else 0.dp)) {
        songs.forEachIndexed { index, song ->
            key(song.id) {
                TrackRow(song, s, t, sequence, source, index == 0, index == songs.lastIndex, wideColumns, segmented)
            }
        }
    }
}

@Composable
internal fun TrackRow(
    song: TrackSummary,
    s: PlayerState,
    t: IeyDensityTokens,
    sequence: List<TrackSummary>,
    source: String?,
    first: Boolean,
    last: Boolean,
    wideColumns: Boolean = false,
    segmented: Boolean = t.size != SizeClass.Compact,
) {
    val colors = MaterialTheme.colorScheme
    val current = s.track?.id == song.id
    val playing = current && s.playing
    val top = if (first) 16.dp else 4.dp
    val bottom = if (last) 16.dp else 4.dp
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    val sleeve = song.sleeve
    val accent = (s.trackPalette(sleeve) ?: sleeve.palette).c0
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val light = animateFloatAsState(if (hovered) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    val base = if (current) colors.secondaryContainer else colors.surfaceContainer
    val morph = remember { Morph(MaterialShapes.Square, MaterialShapes.Cookie7Sided) }
    val progress =
        animateFloatAsState(
            if (current) 1f else 0f,
            MaterialTheme.motionScheme.fastSpatialSpec(),
        )
    val thumbnail = remember {
        GenericShape { size, _ ->
            val path = morph.toPath(progress.value.coerceIn(0f, 1f))
            path.transform(Matrix().apply { scale(size.width, size.height) })
            addPath(path)
        }
    }
    SegmentedListItem(
        onClick = { s.play(song, sequence, source) },
        shapes = ListItemDefaults.shapes(shape = shape),
        modifier =
            Modifier.fillMaxWidth()
                .height(t.row)
                .testTag("track-row-${song.id}")
                .clip(shape)
                .drawBehind { drawRect(lerp(base, accent, light.value * if (current) .15f else .26f)) },
        interactionSource = interactions,
        colors = ListItemDefaults.segmentedColors(containerColor = Color.Transparent),
        contentPadding = PaddingValues(horizontal = if (segmented) 10.dp else 4.dp),
        leadingContent = {
            Box(contentAlignment = Alignment.BottomEnd) {
                Artwork(
                    sleeve,
                    Modifier.size(40.dp),
                    shape = thumbnail,
                    onPalette = { s.cacheTrackPalette(sleeve, it) },
                )
                if (current) TrackSignal(playing, s.reduced)
            }
        },
        supportingContent =
            if (wideColumns) null
            else {
                { Label(song.artist, MaterialTheme.typography.bodySmall, muted = true) }
            },
        trailingContent = {
            TimeLabel(song.seconds, Modifier.width(if (wideColumns) 56.dp else 48.dp))
        },
    ) {
        if (wideColumns) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackTitle(song.name, playing, Modifier.weight(.65f))
                Label(
                    song.artist,
                    MaterialTheme.typography.bodySmall,
                    muted = true,
                    modifier = Modifier.weight(.35f),
                )
            }
        } else TrackTitle(song.name, playing)
    }
}

@Composable
private fun TrackSignal(playing: Boolean, reduced: Boolean) {
    val phase by rememberMotionPhase(playing && !reduced)
    val color = MaterialTheme.colorScheme.onPrimary
    Canvas(
        Modifier.size(18.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .padding(3.dp)
            .semantics { contentDescription = if (playing) "正在播放" else "已暂停" }
    ) {
        repeat(4) { index ->
            val half =
                size.height *
                    if (playing) .25f + .15f * kotlin.math.sin(phase * 4f + index * 1.8f) else .07f
            val x = size.width * (.14f + index * .24f)
            drawLine(
                color,
                Offset(x, center.y - half),
                Offset(x, center.y + half),
                2.dp.toPx(),
                StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun ConnectedButtonGroup(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        labels.forEachIndexed { index, label ->
            ToggleButton(
                checked = index == selected,
                onCheckedChange = { select(index) },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 4.dp),
                shapes =
                    when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
            ) {
                Text(label)
            }
        }
    }
}

@Composable
fun SharedTransitionScope.SearchOverlay(s: PlayerState, t: IeyDensityTokens, back: Float) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        s.searchActive,
        enter = fadeIn(motion.defaultEffectsSpec()),
        exit = fadeOut(motion.defaultEffectsSpec()),
    ) {
        val visibility = this
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    scaleX = 1f - .09f * back
                    scaleY = scaleX
                    translationX = size.width * .12f * back
                    shape = RoundedCornerShape((30 * back).dp)
                    clip = true
                }
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = t.maxContent)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(t.gutter),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Action(Glyph.Back, "关闭搜索", { s.searchActive = false }, tone = ActionTone.Tonal)
                    Label("搜索", MaterialTheme.typography.headlineLarge)
                }
                val focus = remember { FocusRequester() }
                OutlinedTextField(
                    s.query,
                    { s.query = it },
                    Modifier.sharedBounds(rememberSharedContentState("query"), visibility)
                        .fillMaxWidth()
                        .focusRequester(focus),
                    singleLine = true,
                    leadingIcon = { Symbol(Glyph.Search) },
                    placeholder = { Text("音乐或创作者") },
                    shape = RoundedCornerShape(16.dp),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
                SearchResults(s, t)
            }
        }
    }
}
