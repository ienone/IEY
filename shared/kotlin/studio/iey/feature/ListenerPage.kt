@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.theme.AmbientPalette
import studio.iey.theme.LocalPaletteStyle
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

internal val LocalGlobalSearchVisible = staticCompositionLocalOf { false }
internal val LocalNavigationRailVisible = staticCompositionLocalOf { false }

@Composable
internal fun SharedTransitionScope.ListenerPage(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    val compact = t.size == SizeClass.Compact
    val gap = if (LocalSpaciousWindow.current) 16.dp else 24.dp
    val guest = s.isGuest
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val dock = remember(list) { DockedImage(list) }
    var tint by remember(s.listenerDetails?.backgroundUrl, s.dark, LocalPaletteStyle.current) { mutableStateOf<Color?>(null) }
    Box(Modifier.widthIn(max = t.maxContent).fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().testTag("listener-page"), state = list,
            contentPadding = PaddingValues(start = t.gutter, end = t.gutter, top = minOf(t.gutter, gap), bottom = t.gutter + dockInset),
            verticalArrangement = Arrangement.spacedBy(gap)) {
            if (!guest) item("identity") { ProfileCover(s, compact, dock) { tint = it } }
            item("library") { LibraryCollections(s, guest) }
            if (guest) {
                if (s.recent.isNotEmpty()) item("recent") { RecentPanel(s, t) }
            } else item("saved") { LibrarySavedMedia(s) }
        }
        val p = if (guest) list.headerProgress else dock.progress
        val cs = MaterialTheme.colorScheme
        val bar = tint ?: lerp(cs.surfaceContainer, cs.secondaryContainer, .32f)
        Row(Modifier.fillMaxWidth().topBarBackground(bar.copy(alpha = (p * 2f).ease()))
            .padding(horizontal = t.gutter).testTag("listener-toolbar")) {
            Row(Modifier.weight(1f).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!guest) dock.Slot { AccountAvatar(s.account?.avatarUrl, it, if (compact) 28.dp else 37.dp) }
                if (p > .16f) Label(if (guest) "我的" else s.account?.nickname ?: s.nickname ?: "我的音乐空间",
                    MaterialTheme.typography.titleMedium, modifier = Modifier
                        .padding(start = if (guest) 0.dp else dock.titleInset() + 10.dp)
                        .arrive(((p - .16f) / .72f).ease()))
            }
            if (LocalGlobalSearchVisible.current && LocalNavigationRailVisible.current) return@Row
            val button = Modifier.background(cs.surfaceContainerHighest.copy(alpha = .88f * (1f - p)), CircleShape)
            Row(Modifier.padding(top = 6.dp + t.gutter * (1f - p), end = 8.dp * (1f - p), bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!LocalGlobalSearchVisible.current) Action(Glyph.Search, "搜索音乐", s::openSearch,
                    ActionTone.Ghost, modifier = button)
                if (!LocalNavigationRailVisible.current) Action(Glyph.Settings, "设置", s::showSettings, ActionTone.Ghost,
                    modifier = button.testTag("profile-settings-button"))
            }
        }
    }
}

@Composable
private fun ProfileCover(s: PlayerState, compact: Boolean, dock: DockedImage, onTint: (Color) -> Unit) {
    val details = s.listenerDetails
    val colors = MaterialTheme.colorScheme
    val cover = details?.backgroundUrl
    val photo = LocalRemoteArtwork.current && cover != null
    val ink = if (compact && photo) Color.White else if (compact) colors.onSecondaryContainer else colors.onSurface
    val type = MaterialTheme.typography
    val pad = if (compact || LocalSpaciousWindow.current) 16.dp else 28.dp
    val panel = if (compact) colors.secondaryContainer else colors.surfaceContainerHigh
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
        .background(panel).testTag("listener-cover")) {
        val gutter = pad
        // Leave room for the identity and its actions even on a narrow desktop or with enlarged type.
        val photoWidth = if (photo && !compact)
            minOf(maxWidth * .49f, (maxWidth - gutter - 284.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).coerceAtLeast(0.dp))
        else 0.dp
        val cache = LocalArtworkPalettes.current
        var painter by remember(cover) { mutableStateOf<Painter?>(null) }
        var palette by remember(cover) { mutableStateOf<AmbientPalette?>(null) }
        val source = Sleeve(s.account?.id ?: 0uL, cover)
        LaunchedEffect(cache, source, painter) {
            painter?.let { palette = cache.sample(source, it) }
        }
        val style = LocalPaletteStyle.current
        LaunchedEffect(palette, s.dark, style) {
            palette?.let { onTint(artistPhotoColors(it, s.dark, style).toolbar) }
        }
        if (photo && compact) {
            val context = LocalPlatformContext.current
            val request = remember(context, cover) { profileImage(context, requireNotNull(cover), true) }
            AsyncImage(request, null, Modifier.matchParentSize().testTag("listener-background"), contentScale = ContentScale.Crop, onSuccess = { painter = it.painter })
            Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .58f)))))
        } else if (photoWidth > 0.dp) {
            val context = LocalPlatformContext.current
            val request = remember(context, cover) {
                profileImage(context, requireNotNull(cover), true)
            }
            val tint = palette?.let { artistPhotoColors(it, s.dark, LocalPaletteStyle.current).seed } ?: panel
            val bridge = lerp(panel, tint, if (s.dark) .35f else .38f)
            FeatheredHeaderCover(photoWidth, panel, bridge) { image ->
                AsyncImage(request, null, image.testTag("listener-background"), contentScale = ContentScale.Crop,
                    onSuccess = { painter = it.painter })
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = gutter, end = if (compact) pad else maxOf(112.dp, photoWidth))
            .heightIn(min = if (compact) 144.dp else 112.dp)
            .padding(top = if (compact) 56.dp else pad, bottom = pad), verticalArrangement = if (compact) Arrangement.Bottom else Arrangement.Center) {
            val me = s.account
            Row(Modifier.clip(RoundedCornerShape(18.dp)).then(if (me == null) Modifier else Modifier
                .clickable(onClickLabel = "我的主页") { s.openPerson(Correspondent(me.id, me.nickname, me.avatarUrl)) }
                .testTag("my-profile")), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp)) {
                val avatar = if (compact) 62.dp else 76.dp
                AccountAvatar(s.account?.avatarUrl, dock.origin(Modifier.size(avatar)).border(2.dp, ink.copy(alpha = .72f), CircleShape),
                    avatar * .45f)
                Column(Modifier.weight(1f).graphicsLayer { alpha = 1f - (dock.progress * 2f).ease() }) {
                    Label(s.account?.nickname ?: s.nickname ?: "我的音乐空间",
                        (if (compact) type.headlineMedium else type.displaySmall).copy(fontWeight = FontWeight.Bold),
                        color = ink, maxLines = 2, modifier = Modifier.semantics { heading() })
                    if (details != null) ListenerFacts(details, ink)
                }
                if (me != null) Symbol(Glyph.Forward, Modifier.size(18.dp), ink)
            }
            details?.signature?.let {
                Spacer(Modifier.height(9.dp))
                var expanded by remember(s.account?.id) { mutableStateOf(false) }
                Text(it, Modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(6.dp)).clickable { expanded = !expanded },
                    color = ink, style = type.bodyMedium, maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }

    }
}
