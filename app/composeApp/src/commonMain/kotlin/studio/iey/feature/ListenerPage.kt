@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import studio.iey.data.*
import studio.iey.navigation.Feed
import studio.iey.navigation.PlayerState
import studio.iey.theme.AmbientPalette
import studio.iey.theme.LocalPaletteStyle
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

@Composable
internal fun SharedTransitionScope.ListenerPage(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    LaunchedEffect(s, s.date, s.accountGeneration) { s.loadStats() }
    val compact = t.size == SizeClass.Compact
    val guest = s.nickname == null && s.repository is QrLoginRepository
    LazyColumn(Modifier.widthIn(max = t.maxContent).fillMaxSize().testTag("listener-page"),
        contentPadding = PaddingValues(start = t.gutter, end = t.gutter, top = t.gutter, bottom = t.gutter + dockInset),
        verticalArrangement = Arrangement.spacedBy(24.dp)) {
        item("identity") { ProfileCover(s, compact, Modifier) }
        item("destinations") {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val narrow = maxWidth < 520.dp * LocalDensity.current.fontScale
                val cards: @Composable (Modifier) -> Unit = { slot ->
                    if (!guest) ProfileDestination("喜欢的音乐", s.likedCount.takeIf { it > 0 }?.let { "$it 首" },
                        Glyph.Heart, narrow, slot.testTag("listener-likes")) { s.open("liked") }
                    ProfileDestination("最近播放", s.recent.firstOrNull()?.name,
                        Glyph.History, narrow, slot.testTag("listener-recent")) { s.open("recent") }
                    if (!guest) ProfileDestination("听歌统计", s.listenerDetails?.listenSongs?.let { "听过 $it 首" },
                        Glyph.Stats, narrow, slot.testTag("listener-stats")) { s.open("stats") }
                }
                if (narrow) Column(verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.clip(RoundedCornerShape(22.dp))) { cards(Modifier.fillMaxWidth()) }
                else Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    cards(Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        if (s.savedCatalog != null) item("saved") { LibrarySavedMedia(s) }
        if (s.libraryPlaylists.isNotEmpty() || s.nickname != null) item("playlists") {
            ProfilePlaylists(s, s.libraryPlaylists)
        }
        item("listening") {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 740.dp && LocalDensity.current.fontScale <= 1.35f) {
                    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        Box(Modifier.weight(1f)) { ListeningShelf(s, compact) }
                        if (s.weeklyRanking.isNotEmpty()) Box(Modifier.weight(1f)) { WeeklyFavorites(s) }
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    ListeningShelf(s, compact)
                    if (s.weeklyRanking.isNotEmpty()) WeeklyFavorites(s)
                }
            }
        }
    }
}

@Composable
private fun ProfileDestination(title: String, detail: String?, glyph: Glyph, narrow: Boolean, modifier: Modifier, open: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val tint = when (glyph) {
        Glyph.Heart -> cs.tertiary
        Glyph.Stats -> cs.primary
        else -> cs.secondary
    }
    Surface(onClick = open, modifier = modifier, shape = RoundedCornerShape(if (narrow) 5.dp else 22.dp),
        color = lerp(cs.surfaceContainer, tint, .08f), contentColor = cs.onSurface) {
        val caption: @Composable (Modifier) -> Unit = { slot ->
            Column(slot, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Label(title, MaterialTheme.typography.titleMedium, maxLines = 2)
                if (!detail.isNullOrBlank()) Label(detail, MaterialTheme.typography.bodySmall, muted = true)
            }
        }
        if (narrow) Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Symbol(glyph, Modifier.size(24.dp), tint, filled = true)
            caption(Modifier.weight(1f))
            Symbol(Glyph.Forward, Modifier.size(18.dp), cs.onSurfaceVariant)
        } else Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Symbol(glyph, Modifier.size(26.dp), tint, filled = true)
                Spacer(Modifier.weight(1f))
                Symbol(Glyph.Forward, Modifier.size(18.dp), cs.onSurfaceVariant)
            }
            caption(Modifier)
        }
    }
}

@Composable
private fun ProfileCover(s: PlayerState, compact: Boolean, modifier: Modifier) {
    val details = s.listenerDetails
    val colors = MaterialTheme.colorScheme
    val cover = details?.backgroundUrl
    val photo = LocalRemoteArtwork.current && cover != null
    val ink = if (compact && photo) Color.White else if (compact) colors.onSecondaryContainer else colors.onSurface
    val type = MaterialTheme.typography
    val guest = s.nickname == null && s.repository is QrLoginRepository
    val pad = if (compact) 16.dp else 28.dp
    val panel = if (compact) colors.secondaryContainer else colors.surfaceContainerHigh
    BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
        .background(panel).testTag("listener-cover")) {
        val gutter = pad
        // Leave room for the identity and its actions even on a narrow desktop or with enlarged type.
        val photoWidth = if (photo && !compact)
            minOf(maxWidth * .49f, (maxWidth - gutter - 284.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).coerceAtLeast(0.dp))
        else 0.dp
        if (photo && compact) {
            val context = LocalPlatformContext.current
            val request = remember(context, cover) { profileImage(context, requireNotNull(cover), true) }
            AsyncImage(request, null, Modifier.matchParentSize().testTag("listener-background"), contentScale = ContentScale.Crop)
            Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .58f)))))
        } else if (photoWidth > 0.dp) {
            val context = LocalPlatformContext.current
            val request = remember(context, cover) {
                profileImage(context, requireNotNull(cover), true)
            }
            val cache = LocalArtworkPalettes.current
            var painter by remember(cover) { mutableStateOf<Painter?>(null) }
            var palette by remember(cover) { mutableStateOf<AmbientPalette?>(null) }
            val source = Sleeve(s.account?.id ?: 0uL, cover)
            LaunchedEffect(cache, source, painter) {
                painter?.let { palette = cache.sample(source, it) }
            }
            val tint = palette?.let { artistPhotoColors(it, s.dark, LocalPaletteStyle.current).seed } ?: panel
            val bridge = lerp(panel, tint, if (s.dark) .35f else .38f)
            FeatheredHeaderCover(photoWidth, panel, bridge) { image ->
                AsyncImage(request, null, image.testTag("listener-background"), contentScale = ContentScale.Crop,
                    onSuccess = { painter = it.painter })
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = gutter, end = if (compact) pad else maxOf(pad, photoWidth))
            .heightIn(min = if (compact) 168.dp else (maxWidth * .21f).coerceIn(166.dp, 208.dp))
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
            StatusLine(s.feedStatus[Feed.Lists] ?: "还没有歌单") { s.retryFeed(Feed.Lists) }
        } else BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = when {
                width >= 690.dp || (lists.size == 4 && width >= 500.dp) -> 4
                width >= 420.dp -> 3
                width < 200.dp -> 1
                else -> 2
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (group in lists.take(columns).chunked(columns)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        group.forEach { playlist ->
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .artClickable(playlist.sleeve) { s.openPlaylist(playlist) }
                                .testTag("listener-list-${playlist.id}")) {
                                Artwork(playlist.sleeve, Modifier.fillMaxWidth().aspectRatio(1f), radius = 14.dp, listTint = true)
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
private fun ListeningShelf(s: PlayerState, compact: Boolean, limit: Int = 4) {
    val cs = MaterialTheme.colorScheme
    val songs = s.recent
    Column(Modifier.fillMaxWidth()) {
        SectionTitle("最近听过") { s.open("recent") }
        if (songs.isEmpty()) StatusLine(s.feedStatus[Feed.Recent] ?: "暂无播放记录", loading = { LoadingTracks(it) }) { s.retryFeed(Feed.Recent) }
        else Column(Modifier.clip(RoundedCornerShape(18.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            songs.take(limit).forEach { song ->
                Row(Modifier.fillMaxWidth().background(cs.surfaceContainer).artClickable(song.sleeve) {
                    s.selectSong(song, songs, "recent")
                }.heightIn(min = 60.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    SongCover(s, song.sleeve, Modifier.size(46.dp), "recent")
                    Column(Modifier.weight(1f)) {
                        Label(song.name, MaterialTheme.typography.titleSmall, maxLines = if (compact) 2 else 1)
                        Label(song.artist, MaterialTheme.typography.bodySmall, muted = true)
                    }
                    if (!compact) TimeLabel((song.durationMs / 1000).toInt())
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
