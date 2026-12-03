@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import studio.iey.data.*
import studio.iey.navigation.Feed
import studio.iey.navigation.PlayerState
import studio.iey.theme.AmbientPalette
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

@Composable
internal fun ListenerPage(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    LaunchedEffect(s, s.date, s.retry) { s.loadStats() }
    val compact = t.size == SizeClass.Compact
    val owner = s.account?.id
    LaunchedEffect(s, owner, s.retry) { if (owner != null) s.loadListenerDetails(owner) }
    Column(Modifier.fillMaxWidth().testTag("listener-page").verticalScroll(rememberScrollState())
        .padding(bottom = t.gutter + dockInset), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val coverInset = if (compact) Modifier.padding(start = t.gutter, end = t.gutter, top = 12.dp) else Modifier
        ProfileCover(s, compact, coverInset, t)
        Column(Modifier.widthIn(max = t.maxContent).fillMaxWidth().padding(horizontal = t.gutter),
            verticalArrangement = Arrangement.spacedBy(28.dp)) {
            if (s.nickname != null || s.repository !is QrLoginRepository) {
                var panel by rememberSaveable(owner?.toString()) { mutableStateOf<String?>(null) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ProfileDestination("喜欢的音乐", s.likedCount.takeIf { it > 0 }?.let { "$it 首" }.orEmpty(), Glyph.Heart, panel == "liked", Modifier.weight(1f).testTag("listener-likes")) { panel = if (panel == "liked") null else "liked" }
                    ProfileDestination("听歌统计", s.listenerDetails?.listenSongs?.let { "听过 ${it} 首" }.orEmpty(),
                        Glyph.Stats, panel == "stats", Modifier.weight(1f).testTag("listener-stats")) { panel = if (panel == "stats") null else "stats" }
                }
                when (panel) {
                    "liked" -> Column(Modifier.fillMaxWidth().testTag("listener-liked-panel")) {
                        SectionTitle("查看全部喜欢的音乐", modifier = Modifier.testTag("listener-all-liked")) { s.open("liked") }
                        val tracks = s.favorites.toList()
                        if (tracks.isEmpty()) StatusLine(s.feedStatus[Feed.Likes] ?: "还没有喜欢的音乐", loading = { LoadingTracks(it) }) { s.retry++ }
                        else TrackRows(tracks.take(6), s, t, sequence = tracks, source = "liked")
                    }
                    "stats" -> Column(Modifier.fillMaxWidth().testTag("listener-stats-panel")) {
                        SectionTitle("查看完整统计") { s.open("stats") }
                        ListeningWeek(s)
                    }
                }
            }
            if (s.libraryPlaylists.isNotEmpty() || s.nickname != null) ProfilePlaylists(s, s.libraryPlaylists)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 740.dp && LocalDensity.current.fontScale <= 1.35f) {
                    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        Box(Modifier.weight(1f)) { ListeningShelf(s) }
                        if (s.weeklyRanking.isNotEmpty()) Box(Modifier.weight(1f)) { WeeklyFavorites(s) }
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    ListeningShelf(s)
                    if (s.weeklyRanking.isNotEmpty()) WeeklyFavorites(s)
                }
            }
        }
    }
}

@Composable
private fun ProfileDestination(title: String, detail: String, glyph: Glyph, expanded: Boolean, modifier: Modifier, open: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val favorite = glyph == Glyph.Heart
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val lift = animateFloatAsState(if (pressed) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
    Surface(onClick = open, modifier = modifier.semantics { stateDescription = if (expanded) "已展开" else "已收起" }, interactionSource = interactions,
        shape = RoundedCornerShape(20.dp),
        color = if (favorite) cs.tertiaryContainer else cs.primaryContainer,
        contentColor = if (favorite) cs.onTertiaryContainer else cs.onPrimaryContainer) {
        Row(Modifier.heightIn(min = 72.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).graphicsLayer {
                rotationZ = (if (favorite) -12f else 8f) * lift.value
                scaleX = 1f - .08f * lift.value
                scaleY = scaleX
            }.background(if (favorite) cs.tertiary else cs.primary,
                if (favorite) CircleShape else RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Symbol(glyph, Modifier.size(22.dp), if (favorite) cs.onTertiary else cs.onPrimary)
            }
            Column(Modifier.weight(1f)) {
                Label(title, MaterialTheme.typography.titleMedium, maxLines = 2)
                if (detail.isNotBlank()) Label(detail, MaterialTheme.typography.bodySmall)
            }
            Symbol(Glyph.Down, Modifier.size(16.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f })
        }
    }
}

@Composable
private fun ProfileCover(s: PlayerState, compact: Boolean, modifier: Modifier, t: IeyDensityTokens) {
    val details = s.listenerDetails
    val colors = MaterialTheme.colorScheme
    val cover = details?.backgroundUrl
    val photo = LocalRemoteArtwork.current && cover != null
    val ink = if (compact && photo) Color.White else if (compact) colors.onSecondaryContainer else colors.onSurface
    val type = MaterialTheme.typography
    val guest = s.nickname == null && s.repository is QrLoginRepository
    val pad = if (compact) 16.dp else 28.dp
    val panel = if (compact) colors.secondaryContainer else colors.surfaceContainerHigh
    BoxWithConstraints(modifier.fillMaxWidth().then(if (compact) Modifier.clip(RoundedCornerShape(22.dp)) else Modifier)
        .background(panel).testTag("listener-cover")) {
        val gutter = if (compact) pad else t.gutter + ((maxWidth - t.maxContent) / 2).coerceAtLeast(0.dp)
        // Leave room for the identity and its actions even on a narrow desktop or with enlarged type.
        val photoWidth = if (photo && !compact)
            minOf(maxWidth * .49f, (maxWidth - gutter - 284.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).coerceAtLeast(0.dp))
        else 0.dp
        if (photo && compact) {
            AsyncImage(cover, null, Modifier.matchParentSize().testTag("listener-background"), contentScale = ContentScale.Crop)
            Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .58f)))))
        } else if (photoWidth > 0.dp) {
            val context = LocalPlatformContext.current
            val request = remember(context, cover) {
                ImageRequest.Builder(context).data(cover).apply { enablePaletteSampling() }.build()
            }
            val cache = LocalArtworkPalettes.current
            var painter by remember(cover) { mutableStateOf<Painter?>(null) }
            var palette by remember(cover) { mutableStateOf<AmbientPalette?>(null) }
            val source = Sleeve(s.account?.id ?: 0uL, cover)
            LaunchedEffect(cache, source, painter) {
                painter?.let { palette = cache.sample(source.sampleKey, it) }
            }
            val bridge = lerp(panel, palette?.c0 ?: panel, if (s.dark) .35f else .38f)
            FeatheredHeaderCover(photoWidth, panel, bridge) { image ->
                AsyncImage(request, null, image.testTag("listener-background"), contentScale = ContentScale.Crop,
                    onSuccess = { painter = it.painter })
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = gutter, end = if (compact) pad else maxOf(pad, photoWidth))
            .heightIn(min = if (compact) 168.dp else (maxWidth * .21f).coerceIn(194.dp, 244.dp))
            .padding(vertical = pad), verticalArrangement = if (compact) Arrangement.Bottom else Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp)) {
                val avatar = if (compact) 62.dp else 82.dp
                AccountAvatar(s.account?.avatarUrl, Modifier.size(avatar).border(2.dp, ink.copy(alpha = .72f), CircleShape),
                    avatar * .45f)
                Column(Modifier.weight(1f).padding(end = if (compact) 36.dp else 0.dp)) {
                    Label(s.account?.nickname ?: s.nickname ?: "我的音乐空间",
                        (if (compact) type.headlineMedium else type.displaySmall).copy(fontWeight = FontWeight.Bold),
                        color = ink, maxLines = 2, modifier = Modifier.semantics { heading() })
                    val facts = listOfNotNull(details?.level?.let { "Lv.$it" }, details?.follows?.let { "$it 关注" },
                        details?.followers?.let { "$it 粉丝" })
                    if (facts.isNotEmpty()) Label(facts.joinToString("　"), type.labelLarge, color = ink, maxLines = 2)
                }
            }
            details?.signature?.let {
                Spacer(Modifier.height(9.dp))
                var expanded by remember(s.account?.id) { mutableStateOf(false) }
                Text(it, Modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(6.dp)).clickable { expanded = !expanded },
                    color = ink, style = type.bodyMedium, maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            if (guest) FilledTonalButton(onClick = s::requestLogin) { Text("登录网易云音乐") }
        }
        if (compact) Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
            Surface(onClick = { s.open("settings") }, modifier = Modifier.size(48.dp),
                color = if (photo) Color.Black.copy(alpha = .40f) else colors.surfaceContainer, shape = CircleShape) {
                Box(Modifier.fillMaxSize().semantics { contentDescription = "设置" }, contentAlignment = Alignment.Center) {
                    Symbol(Glyph.Settings, Modifier.size(21.dp), ink)
                }
            }
        }
    }
}

@Composable
private fun ProfilePlaylists(s: PlayerState, lists: List<PlaylistSummary>) {
    Column(Modifier.fillMaxWidth()) {
        SectionTitle("我的歌单") { s.open("userplaylists") }
        if (lists.isEmpty()) {
            StatusLine(s.feedStatus[Feed.Lists] ?: "还没有歌单") { s.retry++ }
        } else BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = when {
                maxWidth >= 690.dp || (lists.size == 4 && maxWidth >= 500.dp) -> 4
                maxWidth >= 420.dp -> 3
                else -> 2
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (group in lists.take(columns * 2).chunked(columns)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        group.forEach { playlist ->
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .artClickable(playlist.sleeve) { s.openPlaylist(playlist) }
                                .testTag("listener-list-${playlist.id}")) {
                                Artwork(playlist.sleeve, Modifier.fillMaxWidth().aspectRatio(1f), radius = 14.dp, onPalette = listPalette(playlist.sleeve))
                                Column(Modifier.padding(start = 4.dp, top = 7.dp, end = 4.dp, bottom = 5.dp)) {
                                    Label(playlist.name, MaterialTheme.typography.titleSmall, maxLines = 2)
                                    val kind = when (playlist.libraryKind) {
                                        PlaylistKind.Created -> "自建"
                                        PlaylistKind.Saved -> "收藏"
                                        null -> null
                                    }
                                    Label(listOfNotNull(kind, "${playlist.trackCount} 首").joinToString("　"),
                                        MaterialTheme.typography.labelMedium, muted = true)
                                }
                            }
                        }
                        repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ListeningShelf(s: PlayerState, limit: Int = 4) {
    val cs = MaterialTheme.colorScheme
    val songs = s.recent
    Column(Modifier.fillMaxWidth()) {
        SectionTitle("最近听过") { s.open("recent") }
        if (songs.isEmpty()) StatusLine(s.feedStatus[Feed.Recent] ?: "暂无播放记录", loading = { LoadingTracks(it) }) { s.retry++ }
        else Column(Modifier.clip(RoundedCornerShape(18.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            songs.take(limit).forEach { song ->
                Row(Modifier.fillMaxWidth().background(cs.surfaceContainer).artClickable(song.sleeve) {
                    s.selectSong(song, songs, "recent")
                }.heightIn(min = 60.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    SongCover(s, song.sleeve, Modifier.size(46.dp), "recent")
                    Column(Modifier.weight(1f)) {
                        Label(song.name, MaterialTheme.typography.titleSmall)
                        Label(song.artist, MaterialTheme.typography.bodySmall, muted = true)
                    }
                    TimeLabel((song.durationMs / 1000).toInt())
                }
            }
        }
    }
}

@Composable
private fun WeeklyFavorites(s: PlayerState) {
    val ranking = s.weeklyRanking.take(3)
    val songs = s.weeklyRanking.map { it.track }
    Column(Modifier.fillMaxWidth()) {
        SectionTitle("本周常听") { s.open("stats") }
        ranking.forEachIndexed { index, entry ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .artClickable(entry.track.sleeve) { s.selectSong(entry.track, songs, "profile-week") }
                .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Label((index + 1).toString(), MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                SongCover(s, entry.track.sleeve, Modifier.size(36.dp), "profile-week")
                Column(Modifier.weight(1f)) {
                    Label(entry.track.name, MaterialTheme.typography.titleSmall)
                    Label(entry.track.artist, MaterialTheme.typography.bodySmall, muted = true)
                }
                if (entry.plays > 0) Label("${entry.plays} 次", MaterialTheme.typography.labelMedium, muted = true)
            }
        }
    }
}
