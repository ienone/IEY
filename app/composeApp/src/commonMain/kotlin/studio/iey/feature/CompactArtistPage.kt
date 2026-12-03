package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import studio.iey.data.CatalogDetail
import studio.iey.navigation.ArtistBrowse
import studio.iey.theme.AmbientPalette
import studio.iey.navigation.PlayerState
import studio.iey.theme.ArtworkFade
import studio.iey.theme.DetailBackInset
import studio.iey.theme.DetailBackSize
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.artworkFade

internal val LocalPhotoStatusBar = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

@Composable
internal fun SharedTransitionScope.CompactArtistPage(s: PlayerState, detail: CatalogDetail, browser: ArtistBrowse,
    photoUrl: String?, tokens: IeyDensityTokens, dockInset: Dp, photoColors: ArtistPhotoColors?, onPalette: (AmbientPalette) -> Unit) {
    val density = LocalDensity.current
    val status = WindowInsets.safeDrawing.only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding()
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val toolbar = status + maxOf(56.dp, with(density) { 26.sp.toDp() } + 16.dp)
        val hasPhoto = !photoUrl.isNullOrBlank()
        val photo = status + if (hasPhoto) {
            (maxWidth * .64f).coerceAtMost(maxHeight * .39f).coerceIn(118.dp, 328.dp)
        } else 108.dp
        val expanded = photo + with(density) { 44.sp.toDp() } - 20.dp
        ArtistContent(s, detail, browser, tokens, dockInset, stacked = true, photoColors = photoColors) {
            Spacer(Modifier.height(expanded))
        }
        ArtistToolbar(detail, photoUrl, browser, maxWidth, photo, expanded, toolbar, status, tokens.gutter,
            photoColors?.panel, onPalette, s::pop)
    }
}

@Composable
private fun ArtistToolbar(
    detail: CatalogDetail, photoUrl: String?, browser: ArtistBrowse, width: Dp, photo: Dp, expanded: Dp,
    toolbar: Dp, status: Dp, gutter: Dp, panel: Color?, onPalette: (AmbientPalette) -> Unit, back: () -> Unit,
) {
    val density = LocalDensity.current
    val scroll = browser.list
    val scope = rememberCoroutineScope()
    val distance = with(density) { (expanded - toolbar).toPx().coerceAtLeast(1f) }
    val progress by remember(scroll, distance) {
        derivedStateOf {
            if (scroll.firstVisibleItemIndex > 0) 1f
            else (scroll.firstVisibleItemScrollOffset / distance).coerceIn(0f, 1f)
        }
    }
    val p = progress
    val height = lerp(expanded, toolbar, p)
    val bar = toolbar - status
    val avatar = 38.dp
    // Keep the portrait wide through the first part of the gesture. Its lower edge and the
    // title travel together until there is enough room for the title beside the avatar.
    val shrink = smoothFraction(p, .12f, .97f)
    val dock = smoothFraction(p, .73f, 1f)
    val imageWidth = lerp(width, avatar, shrink)
    val imageTop = (status + (bar - avatar) / 2) * shrink
    val colors = MaterialTheme.colorScheme
    val photoBackground = lerpColor(panel ?: colors.surface, colors.surface, dock)
    val titleHeight = with(density) { lerp(44.sp, 26.sp, shrink).toDp() }
    val titleTop = height - titleHeight - (bar - titleHeight) / 2 * p
    val overlap = lerp(20.dp, (-6).dp, smoothFraction(p, .12f, .38f))
    val imageBottom = lerp(titleTop + overlap, status + (bar + avatar) / 2, dock)
    val imageHeight = imageBottom - imageTop
    val titleX = lerp(gutter, 104.dp, smoothFraction(p, .26f, .84f))
    val menuWidth = with(density) { 56.sp.toDp() } + 40.dp
    val statusBar = LocalPhotoStatusBar.current
    val underIcons = status > 0.dp && !photoUrl.isNullOrBlank() && p < .20f
    DisposableEffect(statusBar, underIcons) {
        if (underIcons) statusBar(true)
        onDispose { if (underIcons) statusBar(false) }
    }
    Box(
        Modifier.fillMaxWidth().height(height).clipToBounds().background(photoBackground)
            .scrollable(scroll, Orientation.Vertical, reverseDirection = true).testTag("artist-header"),
    ) {
        val picture = Modifier.offset(x = 56.dp * shrink, y = imageTop).size(imageWidth, imageHeight)
            .clip(RoundedCornerShape(avatar / 2 * shrink)).testTag("catalog-portrait")
        val entry = detail.entry
        if (!photoUrl.isNullOrBlank()) {
            // Keep one decoded portrait and one shader throughout the gesture. Its soft bottom
            // edge falls outside the shrinking viewport, leaving the final avatar sharp.
            val decodePixels = with(density) { ((width.roundToPx() + 127) / 128) * 128 }
            Artwork(Sleeve(entry.id, photoUrl),
                picture.artworkFade(ArtworkFade.PortraitBottom, photoBackground.copy(alpha = 1f - dock), DpSize(width, photo)),
                radius = 0.dp, decodePixels = decodePixels, cropArtistMatte = true, previewUrl = entry.coverUrl, onPalette = onPalette)
        } else {
            val backdrop = Brush.verticalGradient(
                0f to colors.secondaryContainer, .35f to colors.secondaryContainer,
                1f to lerpColor(colors.surface, colors.secondaryContainer, shrink),
            )
            Box(picture.background(backdrop), contentAlignment = Alignment.Center) {
                Symbol(Glyph.Profile, Modifier.size(lerp(52.dp, 24.dp, shrink)), colors.onSecondaryContainer)
            }
        }
        // Fade the photo and its backing together across the title, including the image boundary.
        val surface = colors.surface
        Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(
            .68f to surface.copy(alpha = 0f), 1f to surface
        )))
        if (dock > 0f) Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(Dp.Hairline)
            .background(colors.outlineVariant.copy(alpha = .48f * dock)))
        if (status > 0.dp && !photoUrl.isNullOrBlank()) Spacer(Modifier.fillMaxWidth().height(status + 20.dp).background(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = .48f * (1f - smoothFraction(p, 0f, .20f))), Color.Transparent))
        ))
        Box(
            Modifier.offset(x = titleX, y = titleTop)
                .width((width - titleX - gutter - menuWidth * dock).coerceAtLeast(0.dp)).height(titleHeight),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(entry.name, Modifier.testTag("artist-title"), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = colors.onSurface, style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = lerp(34.sp, 20.sp, shrink), lineHeight = lerp(44.sp, 26.sp, shrink),
                    fontWeight = FontWeight.SemiBold))
        }
        if (dock >= .99f) {
            Spacer(Modifier.offset(x = gutter + 48.dp, y = status).width((width - gutter - 48.dp - menuWidth).coerceAtLeast(0.dp))
                .height(bar).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "回到页首") {
                    scope.launch { scroll.animateScrollToItem(0) }
                }.semantics { contentDescription = "${entry.name}，回到页首" })
            Box(Modifier.align(Alignment.TopEnd).offset(y = status + (bar - 48.dp) / 2)) {
                ArtistSectionMenu(browser, contentIndex = 3, barHeight = toolbar)
            }
        }
        if (!LocalToolbarNavigation.current) Box(
            Modifier.offset(x = DetailBackInset, y = status + (bar - DetailBackSize) / 2).size(DetailBackSize).clip(CircleShape)
                .clickable(role = Role.Button, onClick = back).semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(36.dp).background(colors.surface, CircleShape),
                contentAlignment = Alignment.Center) { Symbol(Glyph.Back, Modifier.size(22.dp), colors.onSurface) }
        }
    }
}

private fun smoothFraction(value: Float, start: Float, end: Float): Float {
    val t = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
