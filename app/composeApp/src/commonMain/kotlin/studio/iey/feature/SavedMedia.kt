package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.CatalogPage
import studio.iey.navigation.Feed
import studio.iey.navigation.PlayerNotice
import studio.iey.navigation.PlayerState
import studio.iey.navigation.request
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

private val SavedMedia.title get() = "收藏的$label"
private fun SavedMedia.count(number: Int) = "$number " + if (this == SavedMedia.Artists) "位" else "张"

@Composable
internal fun SaveCatalogButton(s: PlayerState, kind: SavedMedia, item: CatalogEntry, color: Color = MaterialTheme.colorScheme.onSurface, iconOnly: Boolean = false) {
    if (s.repository !is SavedCatalogRepository) return
    val library = s.savedCatalog
    val id = item.id
    val saved = library?.isSaved(kind, id)
    val editing = library?.isEditing(kind, id) == true
    val guest = s.nickname == null
    var attempt by remember(library, kind, id) { mutableIntStateOf(0) }
    var failed by remember(library, kind, id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(library, kind, id, attempt, saved == null, editing) {
        if (library != null && saved == null && !editing) {
            failed = false
            request({ library.readMembership(kind, id) }, {}, { failed = true })
        }
    }
    val retryAccount = library == null && s.feedStatus[Feed.Account] == "加载失败"
    val retry = !guest && saved == null && (failed || retryAccount)
    val waiting = editing || (!guest && saved == null && !retry)
    val action = when {
        retry -> "重新读取收藏状态"
        saved == true -> "取消收藏${kind.label}"
        else -> "收藏${kind.label}"
    }
    ControlHint(action) {
        OutlinedButton(onClick = {
            when {
                guest -> s.requestLogin()
                retryAccount -> s.retryFeed(Feed.Account)
                retry -> attempt++
                library != null && saved != null -> scope.launch {
                    request({ library.setSaved(kind, id, !saved) }, {
                        if (s.savedCatalog === library) s.notice = PlayerNotice(if (saved) "已取消收藏《${item.name}》" else "已收藏《${item.name}》")
                    }, {
                        if (s.savedCatalog === library) s.notice = PlayerNotice("收藏更新失败，请重试")
                        attempt++
                    })
                }
            }
        }, enabled = !waiting, colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
            modifier = (if (iconOnly) Modifier.size(48.dp) else Modifier.heightIn(min = 48.dp)).testTag("save-${kind.route}-$id").semantics {
                contentDescription = action
                stateDescription = when {
                    editing -> "正在更新"
                    saved == true -> "已收藏"
                    waiting -> "正在读取"
                    retry -> "读取失败"
                    else -> "未收藏"
                }
            }, contentPadding = if (iconOnly) PaddingValues(0.dp) else PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
            if (waiting) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
            else Symbol(Glyph.Bookmark, Modifier.size(if (iconOnly) 22.dp else 18.dp), filled = saved == true)
            if (!iconOnly) {
                Spacer(Modifier.width(6.dp))
                Text(when { retry -> "重试"; saved == true -> "已收藏"; else -> "收藏${kind.label}" })
            }
        }
    }
}

@Composable
internal fun SharedTransitionScope.LibrarySavedMedia(s: PlayerState) {
    val library = s.savedCatalog ?: return
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (kind in listOf(SavedMedia.Artists, SavedMedia.Albums)) {
            val page = library.pages.getValue(kind)
            LaunchedEffect(page) { if (page.items.isEmpty() && !page.failed) page.loadMore() }
            val hint = page.total ?: page.items.size.takeIf { page.complete }
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(kind.title, modifier = Modifier.testTag("library-${kind.route}")) { s.open(kind.route) }
                    Spacer(Modifier.weight(1f))
                    if (page.complete && page.items.isEmpty()) {
                        TextButton(onClick = { s.findMedia(kind) }) { Text("查找${kind.label}") }
                    } else if (hint != null) {
                        TextButton(onClick = { s.open(kind.route) }) { Text("全部 ${kind.count(hint)}") }
                    }
                }
                if (page.items.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
                    val visible = page.items.take(8)
                    val fitWidth = (maxWidth - 8.dp * (visible.size - 1)) / visible.size
                    val artistWidth = if (fitWidth >= 78.dp * scale) minOf(96.dp * scale, fitWidth)
                        else ((maxWidth - 24.dp) / 3.55f).coerceIn(78.dp, 96.dp) * scale
                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(visible, key = { it.id.toString() }) { item ->
                            if (kind == SavedMedia.Artists) SavedArtist(s, item, Modifier.width(artistWidth), small = true)
                            else AlbumTile(item, Modifier.width(120.dp * scale), 1, showArtists = true, open = s::openAlbum)
                        }
                    }
                } else if (page.failed) {
                    StatusLine("收藏加载失败") { scope.launch { page.loadMore() } }
                } else if (!page.complete) LoadingLine("正在读取收藏的${kind.label}")
            }
        }
    }
}

@Composable
private fun SavedArtist(s: PlayerState, item: CatalogEntry, modifier: Modifier, small: Boolean) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).artClickable(Sleeve(item.id, item.coverUrl)) { s.open("artist/${item.id}") }
        .testTag("saved-artist-${item.id}").padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AccountAvatar(item.coverUrl, Modifier.widthIn(max = if (small) 74.dp else 152.dp).fillMaxWidth().aspectRatio(1f),
            if (small) 28.dp else 46.dp, Sleeve(item.id, item.coverUrl))
        Text(item.name, style = if (small) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SharedTransitionScope.SavedMediaPage(s: PlayerState, kind: SavedMedia, t: IeyDensityTokens, inset: Dp) {
    val library = s.savedCatalog
    val page = library?.pages?.get(kind)
    val compact = t.size == SizeClass.Compact
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DetailBack(s)
            Label(kind.title, if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge,
                modifier = Modifier.weight(1f, fill = compact), maxLines = 2)
            page?.total?.takeIf { it > 0 }?.let { Label(kind.count(it), MaterialTheme.typography.labelLarge, muted = true) }
        }
        if (library == null || page == null) {
            if (s.nickname == null) FilledTonalButton(onClick = s::requestLogin) { Text("登录后查看") }
            else StatusLine(s.feedStatus[Feed.Account] ?: "正在读取收藏") { s.retryFeed(Feed.Account) }
            return@Column
        }
        val artists = kind == SavedMedia.Artists
        val empty = page.complete && page.items.isEmpty()
        val recent = if (empty && !artists) s.recent else emptyList()
        val heard = remember(recent) {
            recent.mapNotNull { song ->
                song.albumId?.takeIf { it > 0uL && song.album.isNotBlank() }?.let {
                    CatalogEntry(it, song.album, song.coverUrl)
                }
            }.distinctBy { it.id }.take(6)
        }
        val cell = if (compact) { if (artists) 104.dp else 145.dp } else 152.dp
        LazyVerticalGrid(GridCells.Adaptive(cell * scale), state = library.scrolls.getValue(kind),
            modifier = Modifier.fillMaxSize().testTag("saved-media-grid"),
            contentPadding = PaddingValues(top = 4.dp, bottom = inset + t.gutter),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (empty) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    EmptyCollection(kind, compact) { s.findMedia(kind) }
                }
                if (heard.isNotEmpty()) {
                    item(key = "recent", span = { GridItemSpan(maxLineSpan) }) {
                        Label("最近听过的专辑", MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
                    }
                    items(heard, key = { "recent/${it.id}" }) { item ->
                        AlbumTile(item, Modifier.fillMaxWidth(), 1, showArtists = false, open = s::openAlbum)
                    }
                }
            }
            items(page.items, key = { it.id.toString() }) { item ->
                if (artists) SavedArtist(s, item, Modifier.fillMaxWidth(), small = false)
                else AlbumTile(item, Modifier.fillMaxWidth(), 1, showArtists = true, open = s::openAlbum)
            }
            item(key = "more-${page.offset}", span = { GridItemSpan(maxLineSpan) }) {
                SavedMediaFooter(page)
            }
        }
    }
}

private fun PlayerState.findMedia(kind: SavedMedia) {
    facet = kind.facet
    query = ""
    openSearch()
}

@Composable
private fun EmptyCollection(kind: SavedMedia, compact: Boolean, search: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val artists = kind == SavedMedia.Artists
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceContainer)
        .padding(horizontal = if (compact) 12.dp else 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 16.dp)) {
        Box(Modifier.size(if (compact) 42.dp else 52.dp)
            .background(if (artists) colors.secondaryContainer else colors.tertiaryContainer,
                if (artists) CircleShape else RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            Symbol(if (artists) Glyph.Profile else Glyph.Cover, Modifier.size(24.dp),
                if (artists) colors.onSecondaryContainer else colors.onTertiaryContainer)
        }
        Label("还没有收藏${kind.label}", MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 3)
        FilledTonalButton(onClick = search, modifier = Modifier.heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) { Text("查找${kind.label}") }
    }
}

@Composable
private fun SavedMediaFooter(page: CatalogPage<CatalogEntry>) {
    if (page.complete) return
    val scope = rememberCoroutineScope()
    LaunchedEffect(page, page.offset) { if (!page.failed) page.loadMore() }
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        if (page.failed) StatusLine("收藏加载失败") { scope.launch { page.loadMore() } }
        else CircularProgressIndicator(Modifier.size(24.dp))
    }
}
