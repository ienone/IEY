package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import studio.iey.data.CatalogEntry
import studio.iey.data.PlaylistSummary
import studio.iey.navigation.PlayerState
import studio.iey.navigation.CatalogPage
import studio.iey.theme.IeyDensityTokens

@Composable
internal fun SharedTransitionScope.CatalogSearchGrid(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    val album = s.facet == 3
    val artist = s.facet == 2
    val results = s.search
    val page = when {
        album -> results.albums
        artist -> results.artists
        else -> results.playlists
    }
    val scroll = when {
        album -> results.albumScroll
        artist -> results.artistScroll
        else -> results.playlistScroll
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val gap = if (album) 14.dp else 8.dp
        val columns = if (album) ((maxWidth + gap) / (160.dp * scale + gap)).toInt().coerceIn(1, 5)
            else if (maxWidth > 575.dp * scale) 2 else 1
        LazyVerticalGrid(GridCells.Fixed(columns), state = scroll, modifier = Modifier.fillMaxSize().testTag("search-results"),
            contentPadding = PaddingValues(top = 6.dp, bottom = dockInset + t.gutter),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(if (album) 18.dp else 4.dp)) {
            when {
                album -> items(results.albums.items, key = { it.id.toString() }, contentType = { "album" }) { entry ->
                    AlbumTile(entry, Modifier.fillMaxWidth(), titleLines = 2, showArtists = true) {
                        s.rememberSearch()
                        s.openAlbum(it)
                    }
                }
                artist -> itemsIndexed(results.artists.items, key = { _, entry -> entry.id.toString() },
                    span = { index, _ -> GridItemSpan(if (index == 0) maxLineSpan else 1) },
                    contentType = { index, _ -> if (index == 0) "lead" else "artist" }) { index, entry ->
                    ArtistSearchResult(entry, index == 0) {
                        s.rememberSearch()
                        s.open("artist/${entry.id}")
                    }
                }
                else -> items(results.playlists.items, key = { it.id.toString() }, contentType = { "playlist" }) { list ->
                    PlaylistSearchResult(list) { s.rememberSearch(); s.openPlaylist(list) }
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
            page.loading || page.items.isEmpty() -> Label(if (page.items.isEmpty()) "正在搜索" else "正在加载更多$name", muted = true)
            else -> TextButton(onClick = { scope.launch { page.loadMore() } }) { Text("加载更多$name") }
        }
    }
}

@Composable
private fun ArtistSearchResult(artist: CatalogEntry, lead: Boolean, open: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (lead) 26.dp else 12.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(if (lead) cs.secondaryContainer else cs.surfaceContainer)
        .clickable(role = Role.Button, onClick = open).testTag("search-artist-result-${artist.id}")
        .padding(horizontal = if (lead) 16.dp else 12.dp, vertical = if (lead) 14.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(if (lead) 16.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(Sleeve(artist.id, artist.coverUrl), Modifier.size(if (lead) 82.dp else 48.dp), shape = CircleShape)
        Label(artist.name, if (lead) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f), color = if (lead) cs.onSecondaryContainer else cs.onSurface, maxLines = 2)
        Symbol(Glyph.Forward, Modifier.size(18.dp), if (lead) cs.onSecondaryContainer else cs.onSurfaceVariant)
    }
}

@Composable
private fun PlaylistSearchResult(list: PlaylistSummary, open: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainer)
        .clickable(role = Role.Button, onClick = open).testTag("search-playlist-result-${list.id}")
        .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(list.sleeve, Modifier.size(64.dp), radius = 10.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Label(list.name, MaterialTheme.typography.titleMedium, maxLines = 2)
            val detail = listOfNotNull(list.trackCount.takeIf { it > 0 }?.let { "$it 首" }, list.creatorName?.takeIf(String::isNotBlank))
                .joinToString(" · ")
            if (detail.isNotEmpty()) Label(detail, MaterialTheme.typography.bodySmall, muted = true)
        }
        Symbol(Glyph.Forward, Modifier.size(18.dp), cs.onSurfaceVariant)
    }
}
