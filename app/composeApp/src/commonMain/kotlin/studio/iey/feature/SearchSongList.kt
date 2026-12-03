package studio.iey.feature

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import studio.iey.data.CatalogEntry
import studio.iey.data.TrackSummary
import studio.iey.data.artist
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyDensityTokens

@Composable
internal fun SearchSongList(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    val lyrics = s.facet == 5
    val search = if (lyrics) s.search.lyricSongs else s.search.songs
    val tracks = search.items
    val list = if (lyrics) s.search.lyricScroll else s.search.songScroll
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 780.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        LazyColumn(Modifier.fillMaxSize().testTag("search-results"), state = list,
            contentPadding = PaddingValues(top = 4.dp, bottom = dockInset + t.gutter),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (wide && tracks.isNotEmpty()) stickyHeader(key = "headings") { SearchSongHeadings() }
            itemsIndexed(tracks, key = { _, song -> song.id.toString() }, contentType = { _, _ -> "song" }) { index, song ->
                TrackRow(song, s, t, tracks, if (lyrics) "lyric-search/${s.search.query}" else "search/${s.search.query}", first = index == 0,
                    last = index == tracks.lastIndex, wideColumns = wide, onChoose = s::rememberSearch,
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
        Spacer(Modifier.width(48.dp))
    }
}

@Composable
private fun SearchSongMetadata(s: PlayerState, song: TrackSummary) {
    SearchSongColumns({ TrackTitle(song.name, s.track?.id == song.id) }, {
        ArtistReferenceLink(song, navigate = { ref -> s.rememberSearch(); s.open("artist/${ref.id}") }) { open ->
            SearchMetadataLink(song.artist, "查看歌手主页", "search-artist-${song.id}", open)
        }
    }, {
        val open: (() -> Unit)? = song.albumId?.let { id ->
            { s.rememberSearch(); s.openAlbum(CatalogEntry(id, song.album, song.coverUrl, song.artists)) }
        }
        SearchMetadataLink(song.album.ifBlank { "—" }, "查看专辑", "search-album-${song.id}", open)
    })
}

@Composable
private fun SearchMetadataLink(label: String, action: String, tag: String, open: (() -> Unit)?) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val modifier = if (open == null) Modifier else Modifier.clip(RoundedCornerShape(10.dp))
        .pointerHoverIcon(PointerIcon.Hand).clickable(interactionSource = source, role = Role.Button, onClickLabel = action, onClick = open)
    Box(modifier.testTag(tag).heightIn(min = 48.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
        Label(label, MaterialTheme.typography.bodyMedium.copy(textDecoration = if (hovered) TextDecoration.Underline else null),
            muted = true, color = if (hovered) MaterialTheme.colorScheme.primary else null)
    }
}
