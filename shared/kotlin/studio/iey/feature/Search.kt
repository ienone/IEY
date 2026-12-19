@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import studio.iey.navigation.LocalPlaybackKeyboard
import studio.iey.navigation.LocalWindowDragArea
import studio.iey.navigation.PlayerState
import studio.iey.navigation.editingPlaybackText
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

internal val searchFacets = listOf("单曲", "歌单", "歌手", "专辑", "综合", "歌词")

internal val searchInputHeight: Dp
    @Composable get() = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() + 32.dp }.coerceAtLeast(56.dp)

@Composable
internal fun SearchInput(s: PlayerState, modifier: Modifier) {
    val prompt = if (s.facet == 4) "搜索音乐" else "搜索" + searchFacets[s.facet]
    val cs = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val manager = LocalFocusManager.current
    val api = s.repository as? studio.iey.data.SearchSuggestions
    var focused by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    var width by remember { mutableIntStateOf(0) }
    val input = remember(s) { TextFieldState(s.query) }
    // History chips and suggestion clicks can replace the query. Never write an
    // editor echo back into the field: that would commit the IME composing span.
    LaunchedEffect(s) {
        var previous = s.query
        snapshotFlow { s.query to input.text.toString() }.collect { (query, text) ->
            if (query != previous) {
                if (query != text) input.setTextAndPlaceCursorAtEnd(query)
            } else if (text != query) {
                s.query = text
                dismissed = false
            }
            previous = s.query
        }
    }
    val query = s.query.trim()
    var terms by remember(query, focused, api) { mutableStateOf(emptyList<String>()) }
    var selected by remember(terms) { mutableIntStateOf(-1) }
    LaunchedEffect(query, focused, api) {
        if (focused && query.isNotEmpty() && api != null && sharedMusic(query) == null) {
            kotlinx.coroutines.delay(250)
            studio.iey.navigation.request({ api.searchTerms(query) }, { words ->
                terms = words.map { it.trim() }.filter { it.isNotEmpty() && it != query }.distinct().take(6)
            }, {})
        }
    }
    fun submit(term: String) {
        s.query = term
        s.rememberSearch()
        dismissed = true
        keyboard?.hide()
        manager.clearFocus()
    }
    val expanded = focused && !dismissed && terms.isNotEmpty() && input.composition == null
    val fieldShape = if (expanded) RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp) else CircleShape
    Box(modifier.height(searchInputHeight).onSizeChanged { width = it.width }) {
        SearchBarDefaults.InputField(
            state = input,
            // Collapsing InputField clears focus. Dismissing suggestions must not.
            expanded = focused, onExpandedChange = { if (it) dismissed = false },
            onSearch = { text ->
                if (input.composition == null) submit(if (expanded) terms.getOrNull(selected) ?: text else text)
            },
            modifier = Modifier.fillMaxSize().clip(fieldShape).background(cs.surfaceContainerHigh).focusRequester(focus)
                .onFocusChanged { focused = it.isFocused; if (focused) dismissed = false }
                .onPreviewKeyEvent { event ->
                    if (input.composition != null || event.type != KeyEventType.KeyDown || event.isShiftPressed ||
                        event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return@onPreviewKeyEvent false
                    if (event.key == Key.Escape) {
                        if (expanded) dismissed = true else manager.clearFocus()
                        return@onPreviewKeyEvent true
                    }
                    if (!expanded) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> { selected = (selected + 1) % terms.size; true }
                        Key.DirectionUp -> { selected = if (selected <= 0) terms.lastIndex else selected - 1; true }
                        Key.Enter -> if (selected >= 0) { submit(terms[selected]); true } else false
                        else -> false
                    }
                }.editingPlaybackText().semantics { contentDescription = prompt },
            shape = fieldShape,
            textStyle = MaterialTheme.typography.bodyLarge,
            placeholder = { Label(prompt, MaterialTheme.typography.bodyLarge, muted = true) },
            leadingIcon = { Symbol(Glyph.Search, Modifier.size(20.dp), cs.primary) },
            trailingIcon = if (input.text.isEmpty()) null else {
                { QuietIconButton(onClick = {
                    input.setTextAndPlaceCursorAtEnd("")
                    focus.requestFocus()
                }, modifier = Modifier.semantics { contentDescription = "清除搜索词" }) { Symbol(Glyph.Close, Modifier.size(20.dp)) } }
            },
        )
        DropdownMenu(expanded, onDismissRequest = { dismissed = true },
            modifier = Modifier.width(with(LocalDensity.current) { width.toDp() }).heightIn(max = 336.dp)
                .testTag("search-suggestions"),
            properties = PopupProperties(focusable = false),
            shape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp), tonalElevation = 0.dp, shadowElevation = 0.dp,
            containerColor = cs.surfaceContainerHigh) {
            terms.forEachIndexed { index, term ->
                val active = selected == index
                val ink = if (active) cs.onSecondaryContainer else cs.onSurface
                val reveal = remember { BringIntoViewRequester() }
                LaunchedEffect(active) { if (active) reveal.bringIntoView() }
                Row(Modifier.fillMaxWidth().bringIntoViewRequester(reveal).semantics { this.selected = active }
                    .padding(horizontal = 6.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (active) cs.secondaryContainer else cs.surfaceContainerHigh)
                    .clickable { submit(term) }.heightIn(min = 48.dp).padding(start = 10.dp, end = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Symbol(Glyph.Search, Modifier.size(20.dp), if (active) ink else cs.onSurfaceVariant)
                    Label(term, MaterialTheme.typography.bodyLarge, color = ink)
                }
            }
        }
    }
    val desktop = LocalPlaybackKeyboard.current != null
    LaunchedEffect(s.searchFocusRequest) {
        if (s.searchFocusRequest > 0) {
            focus.requestFocus()
            if (desktop && input.composition == null) {
                input.edit { selectAll() }
                selected = -1
            }
            keyboard?.show()
            s.consumeSearchFocus()
        }
    }
}

@Composable
internal fun SharedTransitionScope.SearchPage(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    val compact = t.size == SizeClass.Compact
    val link = remember(s.query) { sharedMusic(s.query) }
    Column(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        // Wide phones keep the facets alongside the global field, leaving the
        // space below it for matches even while the landscape keyboard is open.
        if (compact || !LocalMobileUi.current || LocalSpaciousWindow.current) Row(Modifier.fillMaxWidth().padding(top = if (compact) 8.dp else 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.stack.size > 1) DetailBack(s)
            if (compact && LocalWindowDragArea.current == null) SearchInput(s, sharedArt("search-surface").weight(1f).testTag("search-input"))
            else if (!compact) Box(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                SearchFacetTabs(s)
            }
        }
        if (compact) Box(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            SearchFacetTabs(s)
        }
        if (link != null && (link.kind != MusicLinkKind.Song || s.repository is studio.iey.data.TrackCollections)) {
            FilledTonalButton(onClick = { s.open(link.route) }, modifier = Modifier.testTag("open-music-link")) {
                Text("打开分享的${link.kind.label}")
            }
            return@Column
        }
        if (s.query.isNotBlank()) {
            key(s.search, s.facet) {
                if (s.facet == 4) CombinedSearch(s, t, dockInset)
                else if (s.facet == 0 || s.facet == 5) SearchSongList(s, t, dockInset)
                else CatalogSearchGrid(s, t, dockInset)
            }
            return@Column
        }
        key(s.facet) { SearchResults(s, dockInset + t.gutter) }
    }
}

// Facet IDs are also used by saved playback origins.
@Composable
internal fun SearchFacetTabs(s: PlayerState) {
    val order = if (s.repository is studio.iey.data.MoreDiscovery) listOf(4, 0, 1, 2, 3, 5) else listOf(4, 0, 1, 2, 3)
    val active = order.indexOf(s.facet).coerceAtLeast(0)
    PrimaryScrollableTabRow(active, edgePadding = 0.dp, minTabWidth = 64.dp,
        containerColor = Color.Transparent, divider = {}) {
        order.forEachIndexed { index, facet ->
            Tab(selected = index == active, onClick = { s.facet = facet },
                text = { Text(searchFacets[facet], maxLines = 1) })
        }
    }
}
