@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*
import studio.iey.navigation.LocalWindowDragArea
import studio.iey.navigation.PlayerState
import studio.iey.navigation.editingPlaybackText
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

internal val searchFacets = listOf("单曲", "歌单", "歌手", "专辑")

@Composable
internal fun SearchInput(s: PlayerState, modifier: Modifier) {
    val prompt = "搜索" + searchFacets[s.facet]
    val cs = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val manager = LocalFocusManager.current
    BasicTextField(
        value = s.query, onValueChange = { s.query = it },
        modifier = modifier.clip(CircleShape).background(cs.surfaceContainerHigh).focusRequester(focus).editingPlaybackText()
            .semantics { contentDescription = prompt },
        singleLine = true, cursorBrush = SolidColor(cs.primary),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            s.rememberSearch()
            keyboard?.hide()
            manager.clearFocus()
        }),
        decorationBox = { input ->
            Row(Modifier.fillMaxSize().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Symbol(Glyph.Search, Modifier.size(20.dp), cs.primary)
                Box(Modifier.weight(1f)) {
                    if (s.query.isEmpty()) Label(prompt, muted = true)
                    input()
                }
                if (s.query.isNotEmpty()) IconButton(onClick = {
                    s.query = ""
                    focus.requestFocus()
                }, modifier = Modifier.semantics { contentDescription = "清除搜索词" }) { Symbol(Glyph.Close, Modifier.size(20.dp)) }
            }
        },
    )
    LaunchedEffect(s.searchFocusRequest) {
        if (s.searchFocusRequest > 0) {
            focus.requestFocus()
            keyboard?.show()
            s.consumeSearchFocus()
        }
    }
}

@Composable
internal fun SharedTransitionScope.SearchPage(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    val compact = t.size == SizeClass.Compact
    Column(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        Row(Modifier.fillMaxWidth().padding(top = if (compact) 8.dp else 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.stack.size > 1) Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Ghost, size = 48.dp)
            if (compact && LocalWindowDragArea.current == null) SearchInput(s, sharedArt("search-surface").weight(1f).height(50.dp).testTag("search-input"))
            else if (!compact) Box(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                ConnectedButtonGroup(searchFacets, s.facet) { s.facet = it }
            }
        }
        if (compact) Box(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            ConnectedButtonGroup(searchFacets, s.facet) { s.facet = it }
        }
        if (s.query.isNotBlank()) {
            key(s.search, s.facet) {
                if (s.facet == 0) SearchSongList(s, t, dockInset)
                else CatalogSearchGrid(s, t, dockInset)
            }
            return@Column
        }
        val scroll = key(s.facet, s.query.trim()) { rememberScrollState() }
        Column(Modifier.fillMaxSize().testTag("search-results").verticalScroll(scroll)
            .padding(top = 8.dp, bottom = dockInset + t.gutter),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SearchResults(s, t)
        }
    }
}
