package studio.iey.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import studio.iey.data.CatalogEntry
import studio.iey.data.TrackSummary
import studio.iey.data.artist
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyDensityTokens

@Composable
internal fun SearchSongList(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    val lyrics = s.nav.facet == 5
    val search = if (lyrics) s.nav.search.lyricSongs else s.nav.search.songs
    val tracks = search.items
    val list = if (lyrics) s.nav.search.lyricScroll else s.nav.search.songScroll
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 780.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        LocateSong(list, tracks, if (wide) 1 else 0, page = search)
        LazyColumn(Modifier.fillMaxSize(), state = list,
            contentPadding = PaddingValues(top = 4.dp, bottom = dockInset + t.gutter),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (wide && tracks.isNotEmpty()) stickyHeader(key = "headings") { SearchSongHeadings() }
            itemsIndexed(tracks, key = { _, song -> song.id.toString() }, contentType = { _, _ -> "song" }) { index, song ->
                TrackRow(index, s, t, tracks, if (lyrics) "lyric-search/${s.nav.search.query}" else "search/${s.nav.search.query}",
                    wideColumns = wide, onChoose = s.nav::rememberSearch,
                    headline = if (wide) { { SearchSongMetadata(s, song) } } else null)
            }
            item(key = "footer-${search.offset}") { SearchPageFooter(search, "歌曲") }
        }
    }
}

@Composable
private fun SearchSongColumns(title: @Composable () -> Unit, artist: @Composable () -> Unit, album: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(.44f)) { title() }
        Box(Modifier.weight(.23f)) { artist() }
        Box(Modifier.weight(.33f)) { album() }
    }
}

@Composable
private fun SearchSongHeadings() {
    val style = MaterialTheme.typography.labelMedium
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).heightIn(min = 38.dp)
        .padding(start = 66.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            SearchSongColumns({ Label("歌曲", style, muted = true) },
                { Label("歌手", style, muted = true, modifier = Modifier.padding(start = 8.dp)) },
                { Label("专辑", style, muted = true, modifier = Modifier.padding(start = 8.dp)) })
        }
        Spacer(Modifier.width(16.dp))
        Text("时长", Modifier.width(56.dp), style = style, textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(TrackTimeGap + TrackActionsWidth))
    }
}

@Composable
private fun SearchSongMetadata(s: PlayerState, song: TrackSummary) {
    SearchSongColumns({ TrackTitle(song.name, s.track?.id == song.id) }, {
        ArtistReferenceLink(song, navigate = { ref -> s.nav.rememberSearch(); s.nav.open("artist/${ref.id}") }) { open ->
            SearchMetadataLink(song.artist, "查看歌手主页", open)
        }
    }, {
        val open: (() -> Unit)? = song.albumId?.let { id ->
            { s.nav.rememberSearch(); s.nav.openAlbum(CatalogEntry(id, song.album, song.coverUrl, song.artists)) }
        }
        SearchMetadataLink(song.album.ifBlank { "—" }, "查看专辑", open)
    })
}

@Composable
private fun SearchMetadataLink(label: String, action: String, open: (() -> Unit)?) {
    InlineAction(open, actionLabel = action) {
        Label(label, MaterialTheme.typography.bodyMedium, muted = true)
    }
}
