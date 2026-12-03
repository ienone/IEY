package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.navigation.PageVisit
import studio.iey.navigation.request
import studio.iey.theme.*

@Composable
internal fun SharedTransitionScope.PlaylistDetailPage(s: PlayerState, t: IeyDensityTokens, visit: PageVisit.Playlist, inset: Dp) {
    key(visit) {
        val id = visit.playlistId
        val source = "playlist/$id"
        val pageSize = PageVisit.Playlist.PageSize
        val wanted = visit.wanted
        var retry by remember { mutableIntStateOf(0) }
        var status by remember { mutableStateOf("正在加载歌单") }
        var shuffleAt by remember { mutableStateOf<Int?>(null) }
        val current = s.track?.id
        LaunchedEffect(wanted, retry, current, shuffleAt, visit.revision) {
            var list = visit.detail
            while (list == null || list.tracks.size < list.totalTracks) {
                val offset = list?.tracks?.size ?: 0
                val preparingShuffle = shuffleAt != null && shuffleAt == s.selectionVersion
                val visiblePage = offset < wanted
                // Older repositories may only expose membership through successive pages.
                val findTrack = current != null && list?.trackIds == null && list?.tracks?.none { it.id == current } != false
                if (!visiblePage && !preparingShuffle && !findTrack) break
                status = when {
                    preparingShuffle -> "正在准备随机播放"
                    visiblePage -> "正在加载歌单"
                    else -> ""
                }
                var fetched: PlaylistDetail? = null
                request({ s.repository.playlistDetail(id, offset, if (visiblePage) pageSize else 500) },
                    { fetched = it }, { status = "歌单加载失败" })
                val page = fetched ?: return@LaunchedEffect
                if (page.tracks.isEmpty() && offset < page.totalTracks) {
                    status = "曲目加载失败"
                    return@LaunchedEffect
                }
                list = if (list == null) page else list.copy(totalTracks = page.totalTracks, tracks = list.tracks + page.tracks)
                visit.detail = list
            }
            if (shuffleAt != null && shuffleAt == s.selectionVersion) {
                s.startShuffled(list?.tracks.orEmpty(), source)
            }
            shuffleAt = null
            status = ""
        }

        val list = visit.detail
        val entry = list?.summary ?: s.playlistPreview?.takeIf { it.id == id }
        val tracks = list?.tracks.orEmpty()
        val visible = remember(tracks, wanted) { tracks.take(wanted) }
        val contains = remember(list, current) {
            current != null && (list?.trackIds?.contains(current) ?: tracks.any { it.id == current })
        }
        val scroll = rememberLazyListState()
        val pinned by remember { derivedStateOf { scroll.firstVisibleItemIndex > 0 } }
        val hasNext = list != null && visible.size < list.totalTracks
        LaunchedEffect(visible.size, hasNext, status) {
            if (hasNext && status.isEmpty()) {
                snapshotFlow { scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.first { it >= visible.size - 3 }
                visit.wanted += pageSize
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val gutter = t.gutter
            val line = Modifier.widthIn(max = t.maxContent).fillMaxWidth()
            val wide = minOf(t.maxContent, maxWidth) - gutter * 2 >= 840.dp
            LazyColumn(Modifier.fillMaxSize().testTag("playlist-scroll"), state = scroll,
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(bottom = gutter + inset)) {
                item(key = "header") {
                    if (entry == null) HeaderBack(s)
                    else PlaylistHeader(s, entry, list, t, playing = contains && s.playing,
                        resume = contains, shuffleBusy = shuffleAt != null,
                        play = {
                            if (contains) s.togglePlayback()
                            else if (tracks.isNotEmpty()) {
                                s.play(tracks.first(), tracks, source)
                                s.expansionTarget = 1f
                            }
                        },
                        shuffle = { shuffleAt = s.selectionVersion })
                }
                if (list != null) stickyHeader(key = "index") {
                    val cs = MaterialTheme.colorScheme
                    Row((if (pinned) Modifier.fillMaxWidth() else line).background(cs.surface).height(56.dp)
                        .padding(start = if (pinned) DetailBackInset else gutter, end = gutter), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (pinned) DetailBack(s)
                        Label(if (pinned) list.summary.name else "曲目", MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f))
                        Label("${list.totalTracks} 首", MaterialTheme.typography.labelLarge, muted = true)
                    }
                }
                itemsIndexed(visible, key = { index, song -> "$index/${song.id}" }, contentType = { _, _ -> "song" }) { index, song ->
                    Box(line.padding(horizontal = gutter, vertical = 1.dp)) {
                        TrackRow(song, s, t, tracks, source, index == 0, index == list?.totalTracks?.minus(1),
                            wideColumns = wide, titleColumnWeight = .49f, ordinal = index + 1)
                    }
                }
                item(key = "footer-${visible.size}") {
                    Box(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp), contentAlignment = Alignment.Center) {
                        when {
                            list == null && status == "正在加载歌单" -> LoadingTracks(status)
                            status.isNotEmpty() -> StatusLine(status) { retry++ }
                            hasNext -> TextButton(onClick = { visit.wanted += pageSize }) { Text("加载更多曲目") }
                            tracks.isEmpty() -> Label("这张歌单还没有曲目", muted = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.PlaylistHeader(s: PlayerState, entry: PlaylistSummary, list: PlaylistDetail?,
    t: IeyDensityTokens, playing: Boolean, resume: Boolean, shuffleBusy: Boolean, play: () -> Unit, shuffle: () -> Unit) {
    val sleeve = Sleeve(entry.id, list?.coverUrl ?: entry.coverUrl)
    var sampled by remember(sleeve) { mutableStateOf<AmbientPalette?>(null) }
    val colors = sampled?.let { remember(it, s.dark) { ambientScheme(it, s.dark) } } ?: MaterialTheme.colorScheme
    val paper = lerp(colors.surfaceContainer, colors.secondaryContainer, .38f)
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 540.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val side = if (compact) (maxWidth * .25f).coerceAtMost(136.dp) else (maxWidth * .23f).coerceIn(142.dp, 204.dp)
            val cover: @Composable () -> Unit = {
                Artwork(sleeve, sharedArt("cover${entry.id}").size(side).testTag("playlist-cover"), radius = 12.dp,
                    decodePixels = 640, sampleFallback = false, onPalette = { sampled = it })
            }
            val heading: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.name, sharedArt("title${entry.id}").testTag("playlist-title"),
                        style = (if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge)
                            .copy(fontWeight = FontWeight.SemiBold), color = colors.onSurface)
                    list?.creatorName?.takeIf { it.isNotBlank() }?.let { curator ->
                        Label("$curator 创建", MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2)
                    }
                }
            }
            val actions: @Composable () -> Unit = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    if (list?.tracks?.isNotEmpty() == true) {
                        Button(onClick = play, modifier = Modifier.heightIn(min = 48.dp)
                            .semantics { contentDescription = if (playing) "暂停歌单" else "播放歌单" },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary)) {
                            Symbol(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(22.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (playing) "暂停" else if (resume) "继续播放" else "播放全部")
                        }
                        FilledTonalIconButton(onClick = shuffle, enabled = !shuffleBusy, modifier = Modifier.size(48.dp)
                            .semantics { contentDescription = "随机播放" },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = colors.tertiaryContainer,
                                contentColor = colors.onTertiaryContainer)) {
                            if (shuffleBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Symbol(Glyph.Shuffle, Modifier.size(22.dp))
                        }
                    }
                    if (list != null && !s.ownsPlaylist(entry)) {
                        val saved = s.isPlaylistSaved(entry)
                        val busy = s.changingPlaylist == entry.id
                        OutlinedButton(onClick = { scope.launch { s.savePlaylist(entry, !saved) } }, enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("save-playlist").semantics {
                                contentDescription = if (saved) "取消收藏歌单" else "收藏歌单"
                                stateDescription = if (saved) "已收藏" else "未收藏"
                            }, colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface)) {
                            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Symbol(Glyph.Bookmark, Modifier.size(18.dp), filled = saved)
                            Spacer(Modifier.width(6.dp))
                            Text(if (saved) "已收藏" else "收藏歌单")
                        }
                    }
                    MusicLinkButton(s, MusicLinkKind.Playlist, entry.id, entry.name, colors.onSurface)
                }
            }
            val description = list?.description?.trim().orEmpty()
            CollectionHero(s, t, colors, paper, cover) {
                heading()
                if (description.isNotEmpty()) PlaylistDescription(description, colors)
                Spacer(Modifier.height(14.dp))
                actions()
            }
    }
}

@Composable
internal fun CollectionHero(s: PlayerState, tokens: IeyDensityTokens, colors: ColorScheme,
    paper: androidx.compose.ui.graphics.Color, art: @Composable () -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.horizontalGradient(
        listOf(colors.secondaryContainer, paper, colors.surface)))) {
        val gutter = tokens.gutter
        val narrow = maxWidth < 580.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            HeaderBack(s)
            val body = Modifier.widthIn(max = tokens.maxContent).fillMaxWidth().padding(horizontal = gutter)
                .padding(bottom = if (narrow) 20.dp else 32.dp)
            Row(body, horizontalArrangement = Arrangement.spacedBy(if (narrow) 12.dp else 32.dp),
                verticalAlignment = if (narrow) Alignment.Top else Alignment.CenterVertically) {
                art()
                Column(Modifier.weight(1f)) { content() }
            }
        }
    }
}

@Composable
internal fun DetailBack(s: PlayerState) {
    Action(Glyph.Back, "返回", s::pop, ActionTone.Ghost, size = DetailBackSize)
}

@Composable
internal fun HeaderBack(s: PlayerState) {
    Box(Modifier.fillMaxWidth().padding(start = DetailBackInset, top = DetailBackInset, bottom = DetailBackInset)) {
        DetailBack(s)
    }
}

@Composable
private fun PlaylistDescription(description: String, colors: ColorScheme) {
    var expanded by remember(description) { mutableStateOf(false) }
    var clipped by remember(description) { mutableStateOf(false) }
    Text(description, Modifier.padding(top = 8.dp).testTag("playlist-description"), color = colors.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded) Int.MAX_VALUE else 2,
        overflow = TextOverflow.Ellipsis, onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow })
    if (clipped || expanded) TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 8.dp)) {
        Text(if (expanded) "收起简介" else "展开简介", color = colors.primary)
    }
}
