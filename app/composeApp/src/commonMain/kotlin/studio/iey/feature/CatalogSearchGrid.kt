@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import studio.iey.data.CatalogEntry
import studio.iey.data.PlaylistSummary
import studio.iey.data.artist
import studio.iey.navigation.PlayerState
import studio.iey.navigation.CatalogPage
import studio.iey.navigation.CatalogSearch
import studio.iey.navigation.request
import studio.iey.theme.IeyDensityTokens

@Composable
internal fun SharedTransitionScope.CatalogSearchGrid(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    val album = s.facet == 3
    val artist = s.facet == 2
    val results = s.search
    val exact = results.exactArtist
    val artists = remember(results.artists.items, exact) {
        if (exact == null) results.artists.items else listOf(exact) + results.artists.items.filter { it.id != exact.id }
    }
    val page = when {
        album -> results.albums
        artist -> results.artists
        else -> results.playlists
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val gap = if (album || artist) 14.dp else 8.dp
        val columns = if (album) ((maxWidth + gap) / (160.dp * scale + gap)).toInt().coerceIn(1, 5)
            else if (artist) ((maxWidth + gap) / (146.dp * scale + gap)).toInt().coerceIn(1, 6)
            else if (maxWidth > 575.dp * scale) 2 else 1
        val padding = PaddingValues(top = 6.dp, bottom = dockInset + t.gutter)
        if (!artist && !album) {
            LazyVerticalStaggeredGrid(columns = StaggeredGridCells.Fixed(columns), state = results.playlistScroll,
                modifier = Modifier.fillMaxSize().testTag("search-results"), contentPadding = padding,
                horizontalArrangement = Arrangement.spacedBy(gap), verticalItemSpacing = 4.dp) {
                items(results.playlists.items, key = { it.id.toString() }, contentType = { "playlist" }) { list ->
                    PlaylistSearchResult(s, results, list, list.id in results.openSamples, show = { open ->
                        if (open) results.openSamples.add(list.id) else results.openSamples.remove(list.id)
                    }) {
                        s.rememberSearch()
                        s.openPlaylist(list)
                    }
                }
                item(key = "footer-${page.offset}", span = StaggeredGridItemSpan.FullLine) {
                    SearchPageFooter(results.playlists, "歌单")
                }
            }
            return@BoxWithConstraints
        }
        LazyVerticalGrid(GridCells.Fixed(columns), state = if (album) results.albumScroll else results.artistScroll,
            modifier = Modifier.fillMaxSize().testTag("search-results"), contentPadding = padding,
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            when {
                album -> items(results.albums.items, key = { it.id.toString() }, contentType = { "album" }) { entry ->
                    AlbumTile(entry, Modifier.fillMaxWidth(), titleLines = 2, showArtists = true) {
                        s.rememberSearch()
                        s.openAlbum(it)
                    }
                }
                artist -> items(artists, key = { it.id.toString() },
                    span = { GridItemSpan(if (it.id == exact?.id) maxLineSpan else 1) },
                    contentType = { if (it.id == exact?.id) "lead" else "artist" }) { entry ->
                    val lead = entry.id == exact?.id
                    if (lead) LaunchedEffect(results, entry.id) {
                        if (results.exactArtistSongs == null) request({ s.artistDetail(entry.id) },
                            { result -> results.exactArtistSongs = result.tracks.take(2).map { it.name } }, {})
                    }
                    ArtistSearchResult(entry, lead, results.exactArtistSongs.orEmpty()) {
                        s.rememberSearch()
                        s.open("artist/${entry.id}")
                    }
                }
            }
            item(key = "footer-${page.offset}", span = { GridItemSpan(maxLineSpan) }) {
                SearchPageFooter(page, searchFacets[s.facet])
            }
        }
    }
}

@Composable
internal fun <T> SearchPageFooter(page: CatalogPage<T>, name: String) {
    val scope = rememberCoroutineScope()
    if (page.complete && page.items.isNotEmpty()) return
    LaunchedEffect(page, page.offset) {
        if (page.items.isEmpty()) delay(180)
        if (!page.failed) page.loadMore()
    }
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        when {
            page.failed -> StatusLine("搜索失败") { scope.launch { page.loadMore() } }
            page.complete -> Label("没有找到匹配的结果", muted = true)
            page.items.isEmpty() && name == "歌曲" -> LoadingTracks("正在搜索歌曲")
            page.loading || page.items.isEmpty() -> LoadingLine(if (page.items.isEmpty()) "正在搜索" else "正在加载更多$name")
            else -> TextButton(onClick = { scope.launch { page.loadMore() } }) { Text("加载更多$name") }
        }
    }
}

@Composable
private fun ArtistSearchResult(artist: CatalogEntry, lead: Boolean, songNames: List<String>, open: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val sleeve = Sleeve(artist.id, artist.coverUrl)
    val tile = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .testTag("search-artist-result-${artist.id}")
    if (!lead) {
        Column(tile.background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(
            cs.secondaryContainer.copy(alpha = .46f), cs.surfaceContainer)))
            .artClickable(sleeve, onClick = open).padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val portrait = Modifier.widthIn(max = 144.dp).fillMaxWidth().aspectRatio(1f)
            if (artist.coverUrl.isNullOrBlank()) {
                Box(portrait.background(cs.secondaryContainer, androidx.compose.foundation.shape.CircleShape),
                    contentAlignment = Alignment.Center) {
                    Text(artist.name.take(1), style = MaterialTheme.typography.displaySmall, color = cs.onSecondaryContainer)
                }
            } else AccountAvatar(artist.coverUrl, portrait, 36.dp, sleeve)
            Text(artist.name, style = MaterialTheme.typography.titleMedium, color = cs.onSurface,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        return
    }
    Row(tile.background(cs.primaryContainer).artClickable(sleeve, onClick = open).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        AccountAvatar(artist.coverUrl, Modifier.size(82.dp), 38.dp, sleeve)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Label("同名歌手", MaterialTheme.typography.labelMedium, color = cs.onTertiary,
                modifier = Modifier.background(cs.tertiary, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp))
            Label(artist.name, MaterialTheme.typography.headlineSmall,
                color = cs.onPrimaryContainer, maxLines = 2)
            if (songNames.isNotEmpty()) Label(songNames.joinToString("、") { "《$it》" }, MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("matched-artist-songs"), color = cs.onPrimaryContainer, maxLines = 2)
        }
    }
}

@Composable
private fun PlaylistSearchResult(s: PlayerState, results: CatalogSearch, list: PlaylistSummary, expanded: Boolean,
    show: (Boolean) -> Unit, open: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(cs.surfaceContainer)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clip(shape).artClickable(list.sleeve, onClickLabel = "打开歌单", onClick = open)
                .testTag("search-playlist-result-${list.id}").padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(list.sleeve, Modifier.size(64.dp), radius = 10.dp, listTint = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Label(list.name, MaterialTheme.typography.titleMedium, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
                    }
                    val detail = listOfNotNull(list.trackCount.takeIf { it > 0 }?.let { "$it 首" },
                        list.creatorName?.takeIf(String::isNotBlank)).joinToString("　")
                    if (detail.isNotEmpty()) Label(detail, MaterialTheme.typography.bodySmall, muted = true)
                }
            }
            val turn = animateFloatAsState(if (expanded) 180f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
            val label = if (expanded) "收起曲目" else "展开前三首曲目"
            ControlHint(label) {
                IconButton(onClick = { show(!expanded) }, modifier = Modifier.padding(end = 4.dp)
                    .testTag("preview-playlist-${list.id}").semantics {
                        contentDescription = label
                        stateDescription = if (expanded) "已展开" else "已收起"
                    }) {
                    Symbol(Glyph.Down, Modifier.size(22.dp).graphicsLayer { rotationZ = turn.value },
                        if (expanded) cs.primary else cs.onSurfaceVariant)
                }
            }
        }
        AnimatedVisibility(expanded) {
            PlaylistSamples(s, results, list)
        }
    }
}

@Composable
private fun PlaylistSamples(s: PlayerState, results: CatalogSearch, list: PlaylistSummary) {
    val songs = results.playlistSamples[list.id]
    var failed by remember(list.id) { mutableStateOf(false) }
    var attempt by remember(list.id) { mutableIntStateOf(0) }
    LaunchedEffect(results, list.id, attempt) {
        if (songs == null) {
            failed = false
            request({ s.repository.playlistDetail(list.id, 0, 3) },
                { results.playlistSamples[list.id] = it.tracks.take(3) }, { failed = true })
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        when {
            failed -> StatusLine("曲目加载失败") { attempt++ }
            songs.isNullOrEmpty() -> Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                if (songs == null) LoadingLine("正在读取曲目") else Label("暂无曲目", muted = true)
            }
            else -> songs.forEach { track ->
                val source = "playlist/${list.id}"
                val active = s.track?.id == track.id && s.queueSource == source
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .then(if (active) Modifier.background(currentSongColor()) else Modifier)
                    .artClickable(track.sleeve, onClickLabel = if (active && s.playing) "暂停" else "播放") {
                        if (active) s.togglePlayback() else s.play(track, songs, source)
                    }.testTag("playlist-sample-${track.id}").heightIn(min = 50.dp).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SongCover(s, track.sleeve, Modifier.size(36.dp), source)
                    Column {
                        TrackTitle(track.name, active, style = MaterialTheme.typography.titleSmall)
                        Label(track.artist, MaterialTheme.typography.bodySmall, muted = true)
                    }
                }
            }
        }
    }
}
