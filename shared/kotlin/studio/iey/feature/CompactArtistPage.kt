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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import studio.iey.data.CatalogDetail
import studio.iey.navigation.ArtistSection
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
    select: (ArtistSection) -> Unit, photoUrl: String?, tokens: IeyDensityTokens, dockInset: Dp, photoColors: ArtistPhotoColors?, onPalette: (AmbientPalette) -> Unit) {
    val density = LocalDensity.current
    val status = pageTopInsets().asPaddingValues().calculateTopPadding()
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val toolbar = status + maxOf(56.dp, with(density) { 26.sp.toDp() } + 16.dp)
        val hasPhoto = !photoUrl.isNullOrBlank()
        val photo = status + if (hasPhoto) {
            (maxWidth * .64f).coerceAtMost(maxHeight * .39f).coerceIn(118.dp, 328.dp)
        } else 108.dp
        val titleStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 34.sp, lineHeight = 44.sp,
            fontWeight = FontWeight.SemiBold)
        val titleWidth = with(density) { (maxWidth - tokens.gutter * 2).roundToPx().coerceAtLeast(1) }
        val titleHeight = rememberTextMeasurer().measure(detail.entry.name, titleStyle,
            constraints = Constraints(maxWidth = titleWidth), maxLines = 2).size.height
        val expanded = photo + with(density) { titleHeight.toDp() } - 20.dp
        ArtistSections(s, detail, browser, select, tokens, dockInset, toolbar, stacked = true) {
            Spacer(Modifier.height(expanded))
            Column(Modifier.widthIn(max = tokens.maxContent).fillMaxWidth().padding(horizontal = tokens.gutter),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!detail.biography.isNullOrBlank()) Column { ArtistBiography(detail.biography, compact = true) }
                ArtistActions(s, detail, "artist/${detail.entry.id}")
            }
        }
        ArtistToolbar(detail, photoUrl, browser, browser.pager.currentValue, select, maxWidth, photo, expanded, toolbar, status, tokens.gutter,
            photoColors, onPalette, s::pop)
    }
}

@Composable
private fun ArtistToolbar(
    detail: CatalogDetail, photoUrl: String?, browser: ArtistBrowse, section: ArtistSection, select: (ArtistSection) -> Unit, width: Dp, photo: Dp, expanded: Dp,
    toolbar: Dp, status: Dp, gutter: Dp, photoColors: ArtistPhotoColors?, onPalette: (AmbientPalette) -> Unit, back: () -> Unit,
) {
    val density = LocalDensity.current
    val scroll = browser.lists.getValue(section)
    val scope = rememberCoroutineScope()
    val distance = with(density) { (expanded - toolbar).toPx().coerceAtLeast(1f) }
    val p by remember(browser, distance) {
        derivedStateOf { (-browser.header.heightOffset / distance).coerceIn(0f, 1f) }
    }
    val height = lerp(expanded, toolbar, p)
    val bar = toolbar - status
    val avatar = 38.dp
    val desktop = LocalToolbarNavigation.current
    val avatarStart = if (desktop) gutter else 56.dp
    val menuInset = if (desktop) gutter else 0.dp
    // Keep the portrait wide through the first part of the gesture. Its lower edge and the
    // title travel together until there is enough room for the title beside the avatar.
    val shrink = smoothFraction(p, .12f, .97f)
    val dock = smoothFraction(p, .73f, 1f)
    val imageWidth = lerp(width, avatar, shrink)
    val imageTop = (status + (bar - avatar) / 2) * shrink
    val colors = MaterialTheme.colorScheme
    val toolbarColor = photoColors?.toolbar ?: colors.surfaceContainer
    val photoBackground = lerpColor(photoColors?.panel ?: colors.surface, toolbarColor, dock)
    val titleHeight = lerp(expanded - photo + 20.dp, with(density) { 26.sp.toDp() }, shrink)
    val expandedTitleTop = height - titleHeight - (bar - titleHeight) / 2 * p
    val overlap = lerp(20.dp, (-6).dp, smoothFraction(p, .12f, .38f))
    val imageBottom = lerp(expandedTitleTop + overlap, status + (bar + avatar) / 2, dock)
    val imageHeight = imageBottom - imageTop
    val placeholder = photoUrl.isNullOrBlank()
    val placeholderProgress = smoothFraction(p, 0f, .55f)
    val titleX = lerp(gutter, avatarStart + avatar + 10.dp, if (placeholder) placeholderProgress else smoothFraction(p, .26f, .84f))
    // Once the portrait clears the title horizontally, bring the text onto the avatar axis.
    val titleTop = lerp(expandedTitleTop, status + (bar - titleHeight) / 2, smoothFraction(dock, .42f, .86f))
    val iconOnly = width < 300.dp * density.fontScale
    val menuWidth = if (iconOnly) 64.dp else with(density) { 56.sp.toDp() } + 40.dp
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
        val entry = detail.entry
        if (!photoUrl.isNullOrBlank()) {
            val picture = Modifier.offset(x = avatarStart * shrink, y = imageTop).size(imageWidth, imageHeight)
                .clip(RoundedCornerShape(avatar / 2 * shrink)).testTag("catalog-portrait")
            // Keep one decoded portrait and one shader throughout the gesture. Its soft bottom
            // edge falls outside the shrinking viewport, leaving the final avatar sharp.
            val decodePixels = with(density) { ((width.roundToPx() + 127) / 128) * 128 }
            Artwork(Sleeve(entry.id, photoUrl),
                picture.artworkFade(ArtworkFade.PortraitBottom, photoBackground.copy(alpha = 1f - dock), DpSize(width, photo)),
                radius = 0.dp, decodePixels = decodePixels, cropArtistMatte = true, previewUrl = entry.coverUrl, onPalette = onPalette)
        } else {
            val banner = lerpColor(colors.secondaryContainer, photoBackground, placeholderProgress)
            if (placeholderProgress < 1f) Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to banner, .65f to banner, 1f to photoBackground
            )))
            // Move the fallback icon beside the title before the banner gets too short.
            val side = lerp(68.dp, avatar, placeholderProgress)
            val centerX = lerp(width / 2, avatarStart + avatar / 2, placeholderProgress)
            val centerY = status + lerp(40.dp, bar / 2, placeholderProgress)
            Box(Modifier.offset(centerX - side / 2, centerY - side / 2).size(side)
                .background(colors.secondaryContainer, CircleShape).testTag("catalog-portrait"),
                contentAlignment = Alignment.Center) {
                Symbol(Glyph.Profile, Modifier.size(lerp(52.dp, 24.dp, placeholderProgress)), colors.onSecondaryContainer)
            }
        }
        // The title wash belongs to the expanded portrait. Fade it off the avatar as it docks.
        val surface = colors.surface
        if (!placeholder && dock < 1f) Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(
            .68f to surface.copy(alpha = 0f), 1f to surface.copy(alpha = 1f - dock)
        )))
        if (status > 0.dp && !photoUrl.isNullOrBlank()) Spacer(Modifier.fillMaxWidth().height(status + 20.dp).background(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = .48f * (1f - smoothFraction(p, 0f, .20f))), Color.Transparent))
        ))
        Box(
            Modifier.offset(x = titleX, y = titleTop)
                .width((width - titleX - gutter - menuWidth * smoothFraction(dock, 0f, .65f)).coerceAtLeast(0.dp))
                .height(titleHeight),
            contentAlignment = Alignment.CenterStart,
        ) {
            MovingLabel(entry.name, modifier = Modifier.testTag("artist-title"), enabled = dock >= .99f,
                maxLines = if (dock > 0f) 1 else 2,
                color = colors.onSurface, style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = lerp(34.sp, 20.sp, shrink), lineHeight = lerp(44.sp, 26.sp, shrink),
                    fontWeight = FontWeight.SemiBold))
        }
        if (dock >= .99f) {
            Spacer(Modifier.offset(x = avatarStart, y = status).width((width - avatarStart - menuInset - menuWidth).coerceAtLeast(0.dp))
                .height(bar).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "回到页首") {
                    scope.launch { browser.returnToTop(section) }
                }.semantics { contentDescription = "${entry.name}，回到页首" })
        }
        if (dock > .65f) {
            Box(Modifier.align(Alignment.TopEnd).offset(x = -menuInset, y = titleTop + (titleHeight - 48.dp) / 2)
                .alpha(smoothFraction(dock, .65f, 1f))) {
                ArtistSectionMenu(browser, section, select, iconOnly)
            }
        }
        if (!LocalToolbarNavigation.current) QuietIconButton(
            onClick = back,
            modifier = Modifier.offset(x = DetailBackInset, y = status + (bar - DetailBackSize) / 2)
                .size(DetailBackSize).semantics { contentDescription = "返回" },
            selectedColor = colors.surface.copy(alpha = 1f - dock),
        ) { Symbol(Glyph.Back, Modifier.size(22.dp), colors.onSurface) }
    }
}

private fun smoothFraction(value: Float, start: Float, end: Float): Float {
    val t = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
