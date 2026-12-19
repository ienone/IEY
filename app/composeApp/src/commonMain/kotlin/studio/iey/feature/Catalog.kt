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
internal fun SharedTransitionScope.SearchResults(s: PlayerState, bottom: Dp) {
    val terms = s.searchHistory.terms
    val recent = s.recent
    val overview = s.facet == 4 && LocalSpaciousWindow.current
    val artists = remember(recent, overview, s.facet) {
        if (overview || s.facet == 2) recent.flatMap { it.artistRefs }.distinctBy { it.id }.take(6)
        else emptyList()
    }
    val albums = remember(recent, overview, s.facet) {
        if (overview || s.facet == 3) recent.filter { it.albumId != null && it.album.isNotBlank() }
            .distinctBy { it.albumId }.take(6)
            .map { CatalogEntry(checkNotNull(it.albumId), it.album, it.coverUrl, it.artists) }
        else emptyList()
    }
    val area = Modifier.fillMaxSize().testTag("search-results")
    if (terms.isEmpty() && artists.isEmpty() && albums.isEmpty()) {
        Column(area.padding(bottom = bottom), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            Symbol(Glyph.Search, Modifier.size(40.dp), MaterialTheme.colorScheme.primary)
            Label(if (s.facet == 4) "搜索歌曲、歌手或专辑" else "输入关键词搜索" + searchFacets[s.facet], muted = true)
        }
        return
    }
    Column(area.verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = bottom),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (terms.isNotEmpty()) {
            Label("最近搜索", MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                terms.forEach { term ->
                    SuggestionChip(onClick = { s.query = term; s.rememberSearch() }, label = { Label(term) },
                        icon = { Symbol(Glyph.History, Modifier.size(16.dp)) })
                }
            }
        }
        if (artists.isNotEmpty()) {
            Label("最近听过的歌手", MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                artists.forEach { artist ->
                    FilledTonalButton(onClick = { s.open("artist/${artist.id}") }) { Text(artist.name) }
                }
            }
        }
        if (albums.isNotEmpty()) {
            Label("最近听过的专辑", MaterialTheme.typography.titleLarge)
            AlbumGallery(albums, showArtists = true, minTileWidth = 140.dp, open = s::openAlbum)
        }
    }
}

@Composable
internal fun SearchResultRow(
    title: String,
    subtitle: String,
    sleeve: Sleeve,
    index: Int, last: Int, round: Boolean = false,
    open: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(groupedRowShape(index == 0, index == last))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(if (open == null) Modifier else Modifier.artClickable(sleeve, onClick = open))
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
            HoverLabel(title, MaterialTheme.typography.titleSmall, maxLines = 2)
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
internal fun PlayerArtistLink(state: PlayerState, song: TrackSummary?, style: TextStyle, inDock: Boolean = false,
    singleLine: Boolean = false) {
    val label = song?.artist.orEmpty()
    ArtistReferenceLink(song, navigate = { artist ->
        state.expansionTarget = 0f
        state.open("artist/${artist.id}")
    }) { open ->
        if (open == null) MovingLabel(label, style, muted = true)
        else if (inDock) {
            Box(Modifier.widthIn(min = 48.dp).heightIn(min = 32.dp).clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "查看歌手主页", onClick = open)
                .testTag("dock-artist").padding(horizontal = 9.dp), contentAlignment = Alignment.CenterStart) {
                MovingLabel(label, style, color = MaterialTheme.colorScheme.primary)
            }
        } else {
            val artist = song?.artistRefs?.firstOrNull()
            val url by produceState<String?>(null, state.repository, artist?.id) {
                value = null
                if (artist != null) value = state.artistPortrait(artist.id)
            }
            PlaybackCredit(label, Glyph.Profile, "查看歌手主页", artist?.let { Sleeve(it.id, url) }, singleLine, open)
        }
    }
}

@Composable
internal fun PlaybackCredit(label: String, icon: Glyph, action: String, sleeve: Sleeve? = null,
    singleLine: Boolean = false, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    InlineAction(open, Modifier.widthIn(min = 48.dp), actionLabel = action) {
        if (sleeve?.url != null) Artwork(sleeve, Modifier.size(26.dp),
            radius = if (icon == Glyph.Profile) 13.dp else 5.dp, decodePixels = 96)
        else Symbol(icon, Modifier.size(17.dp), colors.primary)
        Spacer(Modifier.width(6.dp))
        MovingLabel(label, MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
            maxLines = if (singleLine) 1 else 2, auto = singleLine)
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
                IeyMenuItem(text = { Text(artist.name) }, onClick = { choose = false; navigate(artist) })
            }
        }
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
    val sections = pages.indices.filter { !pages[it].complete || pages[it].items.isNotEmpty() || pages[it].failed }
    LocateSong(search.overviewScroll, search.songs.items.take(4), 0, 4)
    LazyColumn(Modifier.fillMaxSize().testTag("search-overview"), state = search.overviewScroll,
        contentPadding = PaddingValues(bottom = inset + t.gutter),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (sections.isEmpty()) item { Label("没有匹配结果", muted = true) }
        itemsIndexed(sections, key = { _, index -> index }) { _, index ->
            val page = pages[index]
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label(searchFacets[index], MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    val limit = if (index == 0) 4 else 3
                    if (page.items.isNotEmpty() && (!page.complete || page.items.size > limit)) {
                        TextButton(onClick = { s.facet = index }) { Text("查看全部") }
                    }
                }
                when {
                    page.failed && page.items.isEmpty() -> StatusLine("加载失败") { scope.launch { page.loadMore() } }
                    page.items.isEmpty() && !page.complete -> LoadingTracks("正在搜索${searchFacets[index]}", if (index == 0) 4 else 3)
                    else -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        when (index) {
                            0 -> TrackRows(search.songs.items.take(4), s, t, sequence = search.songs.items,
                                source = "combined-search/${search.query}", segmented = true, onChoose = s::rememberSearch)
                            1 -> search.playlists.items.take(3).forEach { list ->
                                key(list.id) { PlaylistSearchResult(s, search, list) }
                            }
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
