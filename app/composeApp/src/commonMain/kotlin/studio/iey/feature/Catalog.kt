package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun SharedTransitionScope.SearchResults(s: PlayerState, t: IeyDensityTokens) {
    val query = s.query.trim()
    if (query.isEmpty()) {
        val terms = s.searchHistory.terms
        if (terms.isNotEmpty()) {
            Label("最近搜索", MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                terms.forEach { term ->
                    SuggestionChip(onClick = { s.query = term; s.rememberSearch() }, label = { Label(term) },
                        icon = { Symbol(Glyph.History, Modifier.size(16.dp)) })
                }
            }
        }
        val recent = s.recent
        when {
            s.facet == 0 && recent.isNotEmpty() -> {
                Label("最近播放", MaterialTheme.typography.titleLarge)
                TonalGroup { TrackRows(recent.take(6), s, t, sequence = recent, source = "recent") }
            }
            s.facet == 1 && s.playlists.isNotEmpty() -> {
                Label("推荐歌单", MaterialTheme.typography.titleLarge)
                TonalGroup { PlaylistResults(s.playlists, s) }
            }
            s.facet == 2 && recent.any { it.artistRefs.isNotEmpty() } -> {
                Label("最近听过的歌手", MaterialTheme.typography.titleLarge)
                val artists = remember(recent) { recent.flatMap { it.artistRefs }.distinctBy { it.id }.take(6) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    artists.forEach { artist ->
                        FilledTonalButton(onClick = { s.open("artist/${artist.id}") }) {
                            Text(artist.name)
                            Spacer(Modifier.width(6.dp))
                            Symbol(Glyph.Forward, Modifier.size(14.dp))
                        }
                    }
                }
            }
            s.facet == 3 && recent.any { it.albumId != null && it.album.isNotBlank() } -> {
                Label("最近听过的专辑", MaterialTheme.typography.titleLarge)
                val albums = remember(recent) {
                    recent.filter { it.albumId != null && it.album.isNotBlank() }.distinctBy { it.albumId }.take(6)
                        .map { CatalogEntry(checkNotNull(it.albumId), it.album, it.coverUrl, it.artists) }
                }
                AlbumGallery(albums, showArtists = true, minTileWidth = 140.dp, open = s::openAlbum)
            }
            terms.isEmpty() -> Label("输入关键词搜索" + searchFacets[s.facet], muted = true)
        }
        return
    }
    key(s.repository, query, s.facet) {
        when (s.facet) {
            0 ->
                CatalogResults(
                    load = { offset, limit -> s.repository.searchTracks(query, offset, limit) },
                    id = TrackSummary::id,
                ) { tracks ->
                    GroupedTracks(tracks, s, t, "search/$query", onChoose = s::rememberSearch)
                }
            1 ->
                CatalogResults(
                    load = { offset, limit -> s.repository.searchPlaylists(query, offset, limit) },
                    id = PlaylistSummary::id,
                ) { playlists ->
                    TonalGroup { PlaylistResults(playlists, s) }
                }
            2,
            3 -> {
                val artist = s.facet == 2
                CatalogResults(
                    load = { offset, limit ->
                        if (artist) s.repository.searchArtists(query, offset, limit)
                        else s.repository.searchAlbums(query, offset, limit)
                    },
                    id = CatalogEntry::id,
                ) { entries ->
                    CatalogEntries(entries, artist, s)
                }
            }
        }
    }
}

@Composable
private fun PlaylistResults(lists: List<PlaylistSummary>, s: PlayerState) {
    lists.forEach { list ->
        SearchResultRow(list.name, "${list.trackCount} 首", list.sleeve) {
            s.rememberSearch()
            s.open("list/${list.id}")
        }
    }
}

@Composable
private fun SharedTransitionScope.CatalogEntries(entries: List<CatalogEntry>, artist: Boolean, s: PlayerState) {
    val open: (CatalogEntry) -> Unit = { entry ->
        s.rememberSearch()
        if (artist) s.open("artist/${entry.id}") else s.openAlbum(entry)
    }
    if (!artist) {
        AlbumGallery(entries, showArtists = true, open = open)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 600.dp) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            entries.chunked(columns).forEachIndexed { index, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { entry ->
                        val last = index == (entries.size - 1) / columns
                        val top = if (index == 0) 20.dp else 4.dp
                        val bottom = if (last) 20.dp else 4.dp
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(top, top, bottom, bottom))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .clickable(role = Role.Button) { open(entry) }
                            .heightIn(min = 72.dp).padding(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Artwork(Sleeve(entry.id, entry.coverUrl), Modifier.size(48.dp), shape = CircleShape)
                            Label(entry.name, MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 2)
                            Symbol(Glyph.Forward, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun <T> CatalogResults(
    load: suspend (offset: Int, limit: Int) -> List<T>,
    id: (T) -> ULong,
    searching: Boolean = true,
    content: @Composable (List<T>) -> Unit,
) {
    val pageSize = 24
    var items by remember { mutableStateOf(emptyList<T>()) }
    var offset by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("正在加载") }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(offset, retry) {
        status = if (searching && offset == 0) "正在搜索" else "正在加载"
        if (searching && offset == 0) delay(180)
        request(
            { load(offset, pageSize) },
            { page ->
                items = (items + page).distinctBy(id)
                more = page.size == pageSize
                status = ""
            },
            { status = if (searching) "搜索失败" else "加载失败" },
        )
    }
    if (items.isNotEmpty()) content(items)
    when {
        status.isNotEmpty() -> StatusLine(status) { retry++ }
        items.isEmpty() -> Label(if (searching) "没有找到匹配的结果" else "暂无专辑", muted = true)
        more ->
            TextButton(
                onClick = {
                    if (status.isEmpty()) {
                        status = "正在加载"
                        offset += pageSize
                    }
                }
            ) {
                Text("加载更多")
            }
    }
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
            if (subtitle.isNotBlank())
                Label(subtitle, MaterialTheme.typography.bodySmall, muted = true)
        }
        Symbol(Glyph.Forward, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SharedTransitionScope.ArtistDetailPage(s: PlayerState, t: IeyDensityTokens, id: ULong, dockInset: Dp) {
    key(s.repository, id) {
        var detail by remember { mutableStateOf<CatalogDetail?>(null) }
        var status by remember { mutableStateOf("正在加载") }
        var retry by remember { mutableIntStateOf(0) }
        LaunchedEffect(retry) {
            status = "正在加载"
            request({ s.repository.artistTopSongs(id) }, { detail = it }, { status = "歌手加载失败" })
        }
        val loaded = detail
        if (loaded != null) ArtistPage(s, loaded, t, dockInset)
        else Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface, size = 48.dp)
            StatusLine(status) { retry++ }
        }
    }
}

@Composable
internal fun PlayerArtistLink(state: PlayerState, song: TrackSummary?, style: TextStyle, inMiniPlayer: Boolean = false) {
    val refs = song?.artistRefs.orEmpty()
    val label = song?.artist.orEmpty()
    if (refs.isEmpty()) {
        Label(label, style, muted = true)
        return
    }
    var choose by remember(song?.id) { mutableStateOf(false) }
    val open: (ArtistRef) -> Unit = { artist ->
        choose = false
        state.expansionTarget = 0f
        state.open("artist/${artist.id}")
    }
    Box {
        Label(
            label,
            style,
            color = MaterialTheme.colorScheme.primary,
            modifier =
                Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = "查看歌手主页") {
                        if (refs.size == 1) open(refs.first()) else choose = true
                    }
                    .padding(horizontal = 8.dp, vertical = if (inMiniPlayer) 2.dp else 6.dp),
        )
        DropdownMenu(expanded = choose, onDismissRequest = { choose = false }) {
            refs.forEach { artist ->
                DropdownMenuItem(text = { Text(artist.name) }, onClick = { open(artist) })
            }
        }
    }
}
