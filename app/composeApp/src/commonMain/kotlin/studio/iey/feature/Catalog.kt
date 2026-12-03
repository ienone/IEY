package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun SharedTransitionScope.SearchResults(s: PlayerState, t: IeyDensityTokens) {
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
        (s.facet == 0 || s.facet == 4) && recent.isNotEmpty() -> {
            Label("最近播放", MaterialTheme.typography.titleLarge)
            TonalGroup { TrackRows(recent.take(6), s, t, sequence = recent, source = "recent") }
        }
        s.facet == 1 && s.playlists.isNotEmpty() -> {
            Label("推荐歌单", MaterialTheme.typography.titleLarge)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { PlaylistResults(s.playlists, s) }
        }
        s.facet == 2 && recent.any { it.artistRefs.isNotEmpty() } -> {
            Label("最近听过的歌手", MaterialTheme.typography.titleLarge)
            val artists = remember(recent) { recent.flatMap { it.artistRefs }.distinctBy { it.id }.take(6) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                artists.forEach { artist ->
                    FilledTonalButton(onClick = { s.open("artist/${artist.id}") }) {
                        Text(artist.name)
                        Spacer(Modifier.width(6.dp))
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
        terms.isEmpty() -> Label(if (s.facet == 4) "输入关键词搜索音乐" else "输入关键词搜索" + searchFacets[s.facet], muted = true)
    }
}

@Composable
private fun PlaylistResults(lists: List<PlaylistSummary>, s: PlayerState) {
    lists.forEachIndexed { index, list ->
        val detail = listOfNotNull("${list.trackCount} 首", list.creatorName?.takeIf(String::isNotBlank)).joinToString("　")
        SearchResultRow(list.name, detail, list.sleeve, index, lists.lastIndex) {
            s.rememberSearch()
            s.openPlaylist(list)
        }
    }
}

@Composable
private fun SearchResultRow(
    title: String,
    subtitle: String,
    sleeve: Sleeve,
    index: Int, last: Int, round: Boolean = false,
    open: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(groupedRowShape(index == 0, index == last))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .artClickable(sleeve, onClick = open)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            sleeve,
            Modifier.size(40.dp),
            shape = if (round) CircleShape else RoundedCornerShape(8.dp), listTint = true,
        )
        Column(Modifier.weight(1f)) {
            Label(title, MaterialTheme.typography.titleMedium)
            if (subtitle.isNotBlank())
                Label(subtitle, MaterialTheme.typography.bodySmall, muted = true)
        }
    }
}

@Composable
internal fun SharedTransitionScope.ArtistDetailPage(s: PlayerState, t: IeyDensityTokens, browser: ArtistBrowse, dockInset: Dp) {
    key(browser) {
        var retry by remember { mutableIntStateOf(0) }
        LaunchedEffect(browser, retry) { browser.load() }
        val loaded = browser.detail
        if (loaded != null) ArtistPage(s, loaded, browser, t, dockInset)
        else Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DetailBack(s)
            StatusLine(if (browser.failed) "歌手加载失败" else "正在加载") { retry++ }
        }
    }
}

@Composable
internal fun PlayerArtistLink(state: PlayerState, song: TrackSummary?, style: TextStyle, inDock: Boolean = false) {
    val label = song?.artist.orEmpty()
    ArtistReferenceLink(song, navigate = { artist ->
        state.expansionTarget = 0f
        state.open("artist/${artist.id}")
    }) { open ->
        if (open == null) Label(label, style, muted = true)
        else if (inDock) {
            Box(Modifier.widthIn(min = 48.dp).heightIn(min = 32.dp).clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "查看歌手主页", onClick = open)
                .testTag("dock-artist").padding(horizontal = 9.dp), contentAlignment = Alignment.CenterStart) {
                Label(label, style, color = MaterialTheme.colorScheme.primary)
            }
        } else {
            val artist = song?.artistRefs?.firstOrNull()
            val url by produceState<String?>(null, state.repository, artist?.id) {
                value = null
                if (artist != null) value = state.artistPortrait(artist.id)
            }
            PlaybackCredit(label, Glyph.Profile, "查看歌手主页", artist?.let { Sleeve(it.id, url) }, open)
        }
    }
}

@Composable
internal fun PlaybackCredit(label: String, icon: Glyph, action: String, sleeve: Sleeve? = null, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
        .clickable(role = Role.Button, onClickLabel = action, onClick = open)
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (sleeve?.url != null) Artwork(sleeve, Modifier.size(26.dp),
            radius = if (icon == Glyph.Profile) 13.dp else 5.dp, decodePixels = 96)
        else Symbol(icon, Modifier.size(17.dp), colors.primary)
        Label(label, MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2)
    }
}

@Composable
internal fun ArtistReferenceLink(song: TrackSummary?, navigate: (ArtistRef) -> Unit,
    content: @Composable (open: (() -> Unit)?) -> Unit) {
    val refs = song?.artistRefs.orEmpty()
    var choose by remember(song?.id) { mutableStateOf(false) }
    Box {
        content(if (refs.isEmpty()) null else {
            { if (refs.size == 1) navigate(refs.single()) else choose = true }
        })
        if (choose) IeyMenu(expanded = true, onDismissRequest = { choose = false }) {
            refs.forEach { artist ->
                DropdownMenuItem(text = { Text(artist.name) }, onClick = { choose = false; navigate(artist) })
            }
        }
    }
}

@Composable
internal fun HotSearchTerms(s: PlayerState) {
    val api = s.repository as? SearchSuggestions ?: return
    if (s.query.isNotBlank()) return
    var terms by remember(api) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(api) {
        request({ api.searchTerms("") }, { terms = it.filter(String::isNotBlank).distinct() }, {})
    }
    if (terms.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Label("热搜", MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
        terms.forEach { term -> SuggestionChip(onClick = { s.query = term; s.rememberSearch() }, label = { Text(term) }) }
    }
}

@Composable
internal fun CombinedSearch(s: PlayerState, t: IeyDensityTokens, inset: Dp) {
    val search = s.search
    val pages = listOf(search.songs, search.playlists, search.artists, search.albums)
    LaunchedEffect(search) {
        kotlinx.coroutines.delay(220)
        pages.filter { it.items.isEmpty() && !it.complete }.forEach { launch { it.loadMore() } }
    }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize().testTag("search-overview"), state = search.overviewScroll,
        contentPadding = PaddingValues(bottom = inset + t.gutter),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(pages) { index, page ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label(searchFacets[index], MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { s.facet = index }) { Text("查看全部") }
                }
                when {
                    page.failed -> StatusLine("加载失败") { scope.launch { page.loadMore() } }
                    page.items.isEmpty() && !page.complete -> LoadingTracks("正在搜索${searchFacets[index]}", if (index == 0) 4 else 3)
                    page.items.isEmpty() -> Label("没有匹配结果", muted = true)
                    else -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        when (index) {
                            0 -> TrackRows(search.songs.items.take(4), s, t, sequence = search.songs.items,
                                source = "search/${search.query}", segmented = true, onChoose = s::rememberSearch)
                            1 -> PlaylistResults(search.playlists.items.take(3), s)
                            else -> {
                                val entries = (if (index == 2) search.artists else search.albums).items.take(3)
                                entries.forEachIndexed { position, item ->
                                    SearchResultRow(item.name, item.artists.joinToString(" / "), Sleeve(item.id, item.coverUrl), position, entries.lastIndex, round = index == 2) {
                                        s.rememberSearch()
                                        if (index == 2) s.open("artist/${item.id}") else s.openAlbum(item)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
