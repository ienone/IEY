@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
            route.startsWith("artist/") || route.startsWith("album/") -> {
                val name = route.substringAfter('/')
                Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface)
                Label(name, MaterialTheme.typography.headlineLarge)
                RepositorySearch(s, name) { result ->
                    val songs =
                        result.tracks.filter {
                            if (route.startsWith("album/")) it.album == name else name in it.artists
                        }
                    if (songs.isEmpty()) Label("暂无曲目", muted = true) else GroupedTracks(songs, s, t)
                }
            }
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
                SleeveGallery(s.userLists, s, all = true)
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
    LaunchedEffect(s.repository, id, visibleCount, retry, currentId) {
        var loaded = detail
        while (loaded == null || loaded.tracks.size < loaded.totalTracks) {
            val tracks = loaded?.tracks.orEmpty()
            val visiblePage = tracks.size < visibleCount
            if (!visiblePage && (currentId == null || tracks.any { it.id == currentId })) break
            // A song started elsewhere can belong to a later page. Cache that lookup
            // without adding hundreds of off-screen rows to the composition.
            status = if (visiblePage) "正在加载歌单" else ""
            var next: PlaylistDetail? = null
            request(
                {
                    s.repository.playlistDetail(id, tracks.size, if (visiblePage) pageSize else 500)
                },
                { next = it },
                { if (visiblePage) status = "歌单加载失败" },
            )
            val page = next ?: return@LaunchedEffect
            loaded = page.copy(tracks = tracks + page.tracks)
            detail = loaded
            if (page.tracks.isEmpty()) break
        }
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
                                s.play(visibleTracks.first(), visibleTracks)
                                s.expansionTarget = 1f
                            }
                        }
                        Action(
                            Glyph.Shuffle,
                            "随机播放",
                            {
                                val shuffled = visibleTracks.shuffled()
                                s.play(shuffled.first(), shuffled)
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
            TrackRows(visibleTracks, s, t, wideColumns = maxWidth >= 840.dp)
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
                    if (account?.avatarUrl != null)
                        Artwork(
                            Sleeve(account.id, account.avatarUrl),
                            Modifier.size(27.dp),
                            shape = CircleShape,
                        )
                    else
                        Box(
                            Modifier.size(27.dp).background(cs.secondaryContainer, CircleShape),
                            Alignment.Center,
                        ) {
                            Symbol(Glyph.Profile, Modifier.size(16.dp), cs.onSecondaryContainer)
                        }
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
    Label(if (t.size == SizeClass.Compact) "曲库" else "音乐库", MaterialTheme.typography.headlineLarge)
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 550.dp
        val showDetail = maxWidth >= 820.dp
        val liked = libraryLinks.first()
        val quickLink: @Composable (LibraryLink, Modifier) -> Unit = { item, modifier ->
            val recent = item.route == "recent"
            val bg = if (recent) cs.secondaryContainer else cs.tertiaryContainer
            val ink = if (recent) cs.onSecondaryContainer else cs.onTertiaryContainer
            Surface(
                onClick = { s.open(item.route) }, modifier = modifier, color = bg,
                contentColor = ink, shape = RoundedCornerShape(20.dp),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Symbol(item.icon, Modifier.size(19.dp), ink)
                    Column(Modifier.weight(1f)) {
                        Label(item.title, MaterialTheme.typography.labelLarge)
                        Label(if (recent) "${s.recent.size} 首" else "${s.stats.totalSeconds / 60} 分钟",
                            if (narrow) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall)
                    }
                    if (showDetail && recent && s.recent.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
                            s.recent.take(3).forEach { track ->
                                Artwork(track.sleeve, Modifier.size(36.dp).border(2.dp, bg, CircleShape),
                                    shape = CircleShape)
                            }
                        }
                    } else if (showDetail && !recent) {
                        Box(Modifier.width(86.dp)) {
                            WeekBars(s.stats, s.date.dayOfWeek.ordinal)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Surface(
                onClick = { s.open(liked.route) },
                modifier = Modifier.weight(if (narrow) 1.12f else 1.2f).fillMaxHeight(),
                color = cs.primaryContainer, contentColor = cs.onPrimaryContainer,
                shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp, topEnd = 8.dp, bottomEnd = 8.dp),
            ) {
                Box(Modifier.fillMaxSize().padding(16.dp)) {
                    Symbol(Glyph.Heart, Modifier.align(Alignment.TopEnd).size(if (narrow) 34.dp else 46.dp),
                        cs.primary, filled = true)
                    Column(Modifier.align(Alignment.BottomStart)) {
                        Label("${s.likedCount}", MaterialTheme.typography.displayMedium.copy(
                            fontSize = if (narrow) 38.sp else 44.sp, fontWeight = FontWeight.Black))
                        Label(liked.title, MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (narrow) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    libraryLinks.drop(1).forEach { quickLink(it, Modifier.fillMaxWidth()) }
                }
            } else libraryLinks.drop(1).forEach {
                quickLink(it, Modifier.weight(1f).heightIn(min = 112.dp).fillMaxHeight())
            }
        }
    }
    if (s.userLists.isNotEmpty() && t.size == SizeClass.Expanded) {
        PlaylistPreview(s, t, library = true)
        return
    }
    Label("自建与收藏歌单", MaterialTheme.typography.titleLarge)
    if (s.userLists.isNotEmpty()) SleeveGallery(s.userLists, s, all = true)
    else if (s.nickname == null && s.repository is QrLoginRepository) {
        TextButton(onClick = s::requestLogin) { Text("登录后查看歌单") }
    } else StatusLine(s.feedStatus[Feed.Lists] ?: "还没有歌单") { s.retry++ }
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
private fun ProfilePage(s: PlayerState) {
    val cs = MaterialTheme.colorScheme
    Label("我的", MaterialTheme.typography.headlineLarge)
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = s.nickname == null, role = Role.Button, onClick = s::requestLogin)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(56.dp).clip(MaterialShapes.SoftBurst.toShape()).background(cs.primary),
            contentAlignment = Alignment.Center,
        ) {
            Symbol(Glyph.Profile, Modifier.size(26.dp), cs.onPrimary)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(s.nickname ?: "登录网易云", MaterialTheme.typography.titleLarge)
            Label(
                if (s.nickname == null) "登录后查看你的每日推荐" else "已登录网易云音乐",
                MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        if (s.nickname == null) Symbol(Glyph.Forward, color = cs.onSurface)
    }
    HorizontalDivider(color = cs.outlineVariant)
    Label("外观与流光", MaterialTheme.typography.titleLarge)
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.76f),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Toggle("夜间深邃模式", s.dark) { s.dark = it }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("背景流光范围", MaterialTheme.typography.titleMedium)
                Facets(
                    BackgroundStyle.entries.map { it.label },
                    BackgroundStyle.entries.indexOf(s.style),
                ) {
                    s.style = BackgroundStyle.entries[it]
                }
            }
            Toggle("减弱背景流动", s.reduced) { s.reduced = it }
        }
    }
}

@Composable
private fun Toggle(name: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(name, MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Switch(on, set)
    }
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
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(if (segmented) 2.dp else 0.dp)) {
        songs.forEachIndexed { index, song ->
            val current = s.track?.id == song.id
            val playing = current && s.playing
            val top = if (index == 0) 16.dp else 4.dp
            val bottom = if (index == songs.lastIndex) 16.dp else 4.dp
            val shape = RoundedCornerShape(top, top, bottom, bottom)
            key(song.id) {
                val sleeve = song.sleeve
                val accent = (s.trackPalette(sleeve) ?: sleeve.palette).c0
                var hovered by remember { mutableStateOf(false) }
                val point = remember { mutableStateOf(Offset.Zero) }
                val light =
                    animateFloatAsState(
                        if (hovered) 1f else 0f,
                        MaterialTheme.motionScheme.fastEffectsSpec(),
                    )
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
                            .pointerInput(song.id) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val mouse =
                                            event.changes.firstOrNull {
                                                it.type == PointerType.Mouse
                                            } ?: continue
                                        if (event.type == PointerEventType.Exit) hovered = false
                                        else if (
                                            event.type == PointerEventType.Enter ||
                                                event.type == PointerEventType.Move
                                        ) {
                                            point.value = mouse.position
                                            hovered = true
                                        }
                                    }
                                }
                            }
                            .drawBehind {
                                val amount = light.value
                                drawRect(lerp(base, accent, amount * if (current) .10f else .23f))
                                if (amount > .001f) {
                                    val radius = 90.dp.toPx()
                                    val center = point.value
                                    drawCircle(
                                        Brush.radialGradient(
                                            listOf(
                                                accent.copy(alpha = amount * .21f),
                                                accent.copy(alpha = 0f),
                                            ),
                                            center,
                                            radius,
                                        ),
                                        radius,
                                        center,
                                    )
                                }
                            },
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
        }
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
private fun SearchResults(s: PlayerState, t: IeyDensityTokens) {
    ConnectedButtonGroup(listOf("单曲", "歌单", "歌手", "专辑"), s.facet) { s.facet = it }
    val show: @Composable (SearchResult) -> Unit = { result ->
        val names =
            when (s.facet) {
                2 -> result.tracks.flatMap { it.artists }.distinct()
                3 -> result.tracks.map { it.album }.filter { it.isNotBlank() }.distinct()
                else -> emptyList()
            }
        TonalGroup(segmented = s.facet == 0 && t.size != SizeClass.Compact) {
            when {
                s.facet == 0 && result.tracks.isNotEmpty() -> TrackRows(result.tracks, s, t)
                s.facet == 1 && result.playlists.isNotEmpty() ->
                    result.playlists.forEach { list ->
                        SearchResultRow(list.name, "${list.trackCount} 首", list.sleeve) {
                            s.searchActive = false
                            s.open("list/${list.id}")
                        }
                    }
                names.isNotEmpty() ->
                    names.forEach { name ->
                        val album = s.facet == 3
                        val songs =
                            result.tracks.filter {
                                if (album) it.album == name else name in it.artists
                            }
                        SearchResultRow(
                            name,
                            if (album) songs.first().artist else "${songs.size} 首相关单曲",
                            songs.first().sleeve,
                            round = !album,
                        ) {
                            s.searchActive = false
                            s.open(if (album) "album/$name" else "artist/$name")
                        }
                    }
                else -> Label("没有找到匹配的结果", muted = true)
            }
        }
    }
    if (s.query.isBlank()) show(SearchResult(s.daily, s.playlists))
    else RepositorySearch(s, s.query.trim(), show)
}

@Composable
private fun SearchResultRow(
    title: String,
    subtitle: String,
    sleeve: Sleeve,
    round: Boolean = false,
    open: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = open)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            sleeve,
            Modifier.size(40.dp),
            shape = if (round) CircleShape else RoundedCornerShape(8.dp),
        )
        Column(Modifier.weight(1f)) {
            Label(title, MaterialTheme.typography.titleMedium)
            Label(subtitle, MaterialTheme.typography.bodySmall, muted = true)
        }
        Symbol(Glyph.Forward, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ConnectedButtonGroup(labels: List<String>, selected: Int, select: (Int) -> Unit) {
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
private fun RepositorySearch(
    s: PlayerState,
    query: String,
    content: @Composable (SearchResult) -> Unit,
) {
    var result by remember(query) { mutableStateOf<SearchResult?>(null) }
    var status by remember(query) { mutableStateOf("正在搜索") }
    var retry by remember(query) { mutableIntStateOf(0) }
    LaunchedEffect(s.repository, query, retry) {
        status = "正在搜索"
        kotlinx.coroutines.delay(180)
        request({ s.repository.search(query) }, { result = it }, { status = "搜索失败" })
    }
    result?.let { content(it) } ?: StatusLine(status) { retry++ }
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
