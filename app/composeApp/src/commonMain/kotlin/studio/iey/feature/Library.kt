@file:OptIn(
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package studio.iey.feature

import androidx.compose.ui.platform.LocalDensity

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun SharedTransitionScope.LibraryPage(s: PlayerState, t: IeyDensityTokens) {
    LaunchedEffect(s, s.date, s.accountGeneration) { s.loadStats() }
    val colors = MaterialTheme.colorScheme
    val needsLogin = s.nickname == null && s.repository is QrLoginRepository
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(if (t.size == SizeClass.Compact) "曲库" else "音乐库", MaterialTheme.typography.headlineLarge,
            modifier = Modifier.weight(1f))
        val weekMinutes by remember(s) { derivedStateOf { s.stats.totalSeconds / 60 } }
        FilledTonalButton(onClick = { s.open("stats") }, modifier = Modifier.testTag("library-stats"),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.tertiaryContainer,
                contentColor = colors.onTertiaryContainer)) {
            Symbol(Glyph.Stats, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (weekMinutes > 0) "本周 " + listeningDuration(weekMinutes * 60) else "听歌统计")
        }
    }
    if (s.repository is TrackCollections || s.deviceMusic != null) {
        val links = buildList {
            add(Triple("歌单", Glyph.Playlist, "userplaylists"))
            if (s.savedCatalog != null) SavedMedia.entries.forEach {
                add(Triple(it.label, if (it == SavedMedia.Albums) Glyph.Cover else Glyph.Profile, it.route))
            }
            if (s.repository is TrackCollections) add(Triple("云盘", Glyph.Storage, "cloud"))
            if (s.deviceMusic != null) add(Triple("本地", Glyph.Library, "device"))
        }
        Row(Modifier.widthIn(max = 540.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)),
            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            links.forEach { (label, icon, route) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(4.dp)).background(colors.secondaryContainer)
                    .then(if (route == "cloud") Modifier.testTag("library-cloud") else Modifier)
                    .clickable(role = Role.Button) {
                        if (route == "cloud" && s.account == null) s.requestLogin() else s.open(route)
                    }.padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Symbol(icon, Modifier.size(22.dp), colors.onSecondaryContainer)
                    Text(label, color = colors.onSecondaryContainer, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 780.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                Column(Modifier.weight(1.42f), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    FavoriteCollection(s, needsLogin)
                    PlaylistIndex(s, needsLogin)
                    LibrarySavedMedia(s)
                }
                Column(Modifier.weight(1f)) { LibraryHistory(s, 10, compact = false) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                FavoriteCollection(s, needsLogin)
                PlaylistIndex(s, needsLogin)
                LibrarySavedMedia(s)
                LibraryHistory(s, 5, compact = t.size == SizeClass.Compact)
            }
        }
    }
}

@Composable
private fun FavoriteCollection(s: PlayerState, needsLogin: Boolean) {
    val colors = MaterialTheme.colorScheme
    val songs = s.favorites.toList()
    val covers = remember(songs) {
        songs.asSequence().filter { !it.coverUrl.isNullOrBlank() }.distinctBy { it.sleeve.sampleKey }.take(4).toList()
    }
    val shape = RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp, topEnd = 120.dp, bottomEnd = 120.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val art = minOf(maxWidth * .40f, 188.dp, (maxWidth - 104.dp - 60.dp * scale).coerceAtLeast(64.dp))
        val roomy = maxWidth - art >= 245.dp * scale
        val interactions = remember { MutableInteractionSource() }
        val pressed by interactions.collectIsPressedAsState()
        val hovered by interactions.collectIsHoveredAsState()
        val tilt = animateFloatAsState(if (pressed) -5f else if (hovered) 4f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
        Row(Modifier.fillMaxWidth().clip(shape).background(colors.primary)
            .artClickable(covers.firstOrNull()?.sleeve, interactions = interactions) { if (needsLogin) s.requestLogin() else s.open("liked") }
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Symbol(Glyph.Heart, Modifier.size(14.dp), colors.onPrimary, filled = true)
                    if (s.likedCount > 0) Label("${s.likedCount} 首", MaterialTheme.typography.labelLarge, color = colors.onPrimary)
                }
                Label("我喜欢的音乐", if (roomy) MaterialTheme.typography.headlineLarge
                    else MaterialTheme.typography.titleLarge, color = colors.onPrimary, maxLines = 2)
                if (songs.isNotEmpty()) {
                    val current = s.queueSource == "liked" && s.track != null
                    val pause = current && s.playing
                    Button(onClick = { if (current) s.togglePlayback() else s.play(songs.first(), songs, "liked") },
                        modifier = Modifier.testTag("library-favorite-play"),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer)) {
                        Symbol(if (pause) Glyph.Pause else Glyph.Play, Modifier.size(16.dp), LocalContentColor.current)
                        Spacer(Modifier.width(6.dp))
                        Text(if (pause) "暂停" else if (current) "继续播放" else "播放全部")
                    }
                } else Label(if (needsLogin) "登录查看" else s.feedStatus[Feed.Likes] ?: "收藏的歌曲会出现在这里",
                    MaterialTheme.typography.bodySmall, color = colors.onPrimary, maxLines = 2)
            }
            Box(Modifier.size(art).graphicsLayer { rotationZ = tilt.value }
                .clip(MaterialShapes.Clover4Leaf.toShape()).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
                when {
                    covers.isEmpty() -> Symbol(Glyph.Heart, Modifier.fillMaxSize(.42f), colors.onPrimaryContainer, filled = true)
                    covers.size == 1 -> Artwork(covers.first().sleeve, Modifier.fillMaxSize(), radius = 0.dp, listTint = true)
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        // Fill both halves even when a small collection has only two or three distinct sleeves.
                        val leftCount = covers.size / 2
                        listOf(covers.take(leftCount), covers.drop(leftCount)).forEach { half ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                half.forEach { track -> Artwork(track.sleeve, Modifier.fillMaxWidth().weight(1f), radius = 0.dp,
                                    listTint = track == covers.first()) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.PlaylistIndex(s: PlayerState, needsLogin: Boolean) {
    val lists = s.orderedPlaylists
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle("自建与收藏歌单") { s.open("userplaylists") }
        if (lists.isEmpty()) {
            if (needsLogin) TextButton(onClick = s::requestLogin) { Text("登录后查看歌单") }
            else StatusLine(s.feedStatus[Feed.Lists] ?: "还没有歌单") { s.retryFeed(Feed.Lists) }
        } else BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val wide = width >= 480.dp
            val columns = if (wide || width >= 320.dp) 2 else 1
            val side = if (wide) 96.dp else 48.dp
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                lists.take(6).gridRows(columns).forEach { row ->
                    TileRow(row, columns, 12.dp) { _, list, cell ->
                        Row(cell.clip(RoundedCornerShape(12.dp))
                            .artClickable(list.sleeve) { s.openPlaylist(list) }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Artwork(list.sleeve, sharedArt("cover${list.id}").size(side).testTag("playlist-art-${list.id}"), radius = 8.dp, listTint = true)
                            Column(Modifier.weight(1f)) {
                                Label(list.name, MaterialTheme.typography.titleSmall, modifier = sharedArt("title${list.id}"), maxLines = 2)
                                Label("${list.trackCount} 首", MaterialTheme.typography.bodySmall, muted = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryHistory(s: PlayerState, limit: Int, compact: Boolean) {
    val recent = s.recent
    val colors = MaterialTheme.colorScheme
    Column {
        SectionTitle("最近播放") { s.open("recent") }
        if (recent.isEmpty()) StatusLine(s.feedStatus[Feed.Recent] ?: "播放过的歌曲会出现在这里") { s.retryFeed(Feed.Recent) }
        recent.take(limit).forEachIndexed { index, track ->
            val current = s.isCurrentRow(index, recent, "recent")
            SongActions(s, track) { openMenu ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .then(if (current) Modifier.background(currentSongColor()) else Modifier)
                    .artCombinedClickable(track.sleeve, onLongClick = openMenu) { s.selectSong(index, recent, "recent") }
                    .testTag("library-recent-${track.id}").padding(vertical = 6.dp, horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    SongCover(s, track.sleeve, Modifier.size(42.dp), "recent", current = current)
                    SongCaption(track, Modifier.weight(1f), current, maxLines = if (compact) 2 else 1)
                    if (current && s.playing) Symbol(Glyph.Stats, Modifier.size(15.dp), playbackScheme.primary)
                    if (!compact && track.durationMs > 0) TimeLabel((track.durationMs / 1000).toInt())
                    SongActionButton(track, openMenu)
                }
            }
        }
    }
}
