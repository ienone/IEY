@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.ui.input.key.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.navigation.PlayerSettings
import studio.iey.navigation.ListeningPane
import studio.iey.theme.*

internal const val OuterLyricAlpha = .69f
// Size the request from the fully opened window, before the dock starts moving.
internal fun playerCoverPixels(width: Dp, height: Dp, density: Density): Int = with(density) {
    val cover = if (width >= 600.dp && height <= 540.dp && width >= height * 1.35f)
        minOf(414.dp, height - 84.dp, (minOf(width - 48.dp, 1000.dp) - 28.dp) * .45f)
    else minOf(472.dp, width - 48.dp, height * .46f)
    ((cover.roundToPx() + 127) / 128).coerceAtLeast(1) * 128
}

@Composable
internal fun NowPlayingStage(
    s: PlayerState,
    t: IeyDensityTokens,
    palette: AmbientPalette,
    dock: PlayerDockLayout,
    transport: TransportMotion,
    progress: Float,
    onDrag: (Float) -> Unit,
    settle: (Float) -> Unit,
    coverPixels: Int,
    viewportWidth: Dp,
    viewportHeight: Dp,
    expandedWidth: Dp = viewportWidth,
    expandedHeight: Dp = viewportHeight,
    bottomInset: Dp = 0.dp,
    outerInsets: PaddingValues = PaddingValues(0.dp),
    pageBack: Float? = null,
) {
    val cs = MaterialTheme.colorScheme
    val compact = t.size == SizeClass.Compact
    val w = viewportWidth
    val h = viewportHeight
    val dockW = dock.width(w)
    val dockH = dock.height
    val dockY = h - dockH - dock.bottom
    val p = progress.coerceIn(0f, 1f)
    val x = lerp((w - dockW) / 2, 0.dp, p)
    val y = lerp(dockY, 0.dp, p)
    val width = lerp(dockW, expandedWidth, p)
    val height = lerp(dockH, expandedHeight, p)
    val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
    val top = outerInsets.calculateTopPadding()
    val safeTop = (WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() - top).coerceAtLeast(0.dp)
    val bleedStart = outerInsets.calculateStartPadding(direction) * p
    val bleedEnd = outerInsets.calculateEndPadding(direction) * p
    val bleedTop = top * p
    val bleedBottom = outerInsets.calculateBottomPadding() * p
    val spatial = MaterialTheme.motionScheme
    val morph = transport.morph
    val phase = transport.phase
    val shape = RoundedCornerShape(dock.corner * (1f - p))
    val dockColor =
        if (compact)
            selectionSurface(cs.surfaceContainerHigh, cs.primary)
        else cs.surfaceContainerHigh
    val travel = with(LocalDensity.current) { dockY.toPx().coerceAtLeast(1f) }
    val drag = rememberDraggableState { delta -> onDrag(-delta / travel) }
    val current = s.track ?: return
    val position = rememberTrackPosition(s, current.id)
    val fraction = remember(position, current.durationMs) {
        { (position().toFloat() / current.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) }
    }

    val singlePhone = !LocalSpaciousWindow.current
    val scope = rememberCoroutineScope()
    val swipe = if (singlePhone) remember(s, s.nav.detailHandoff) { PlayerSwipe(s, scope) } else null
    val pagePixels = with(LocalDensity.current) { expandedWidth.toPx() }
    val pager = swipe.takeIf { p == 1f }
    var touch by remember { mutableIntStateOf(0) }
    val phoneState = if (swipe != null) rememberSaveableStateHolder() else null
    if (swipe != null) {
        LaunchedEffect(s.nav.phonePage, p == 1f, pageBack) {
            if (pageBack != null && p == 1f && !s.settings.reduced) swipe.previewBack(s.nav.phonePage, pageBack)
            else swipe.show(s.nav.phonePage, p != 1f)
        }
        LaunchedEffect(current.id) { swipe.resetSong() }
    }
    // Extend only the backdrop under the cutout and system bars. The controls
    // keep the same safe bounds as the dock throughout the transition.
    StageSurface(s, palette, pager, p, PaddingValues(bleedStart, bleedTop, bleedEnd, bleedBottom),
        Modifier.offset(x - bleedStart, y - bleedTop)
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            .size(width + bleedStart + bleedEnd, height + bottomInset * p + bleedTop + bleedBottom)
            .semantics {
                if (p == 1f) dismiss { s.nav.expansionTarget = 0f; true }
            }
            .shadow(if (compact) 0.dp else 12.dp * (1f - 4f * p).coerceAtLeast(0f), shape, clip = true)
            .background(androidx.compose.ui.graphics.lerp(dockColor, cs.surfaceContainerHighest, p))
            // Keep the vertical pointer node attached when the first drag removes page gestures.
            .draggable(drag, Orientation.Vertical, enabled = !singlePhone || s.nav.expansionTarget == 0f, onDragStarted = {
                if (singlePhone && s.nav.expansionTarget == 0f) s.nav.phonePage = if (s.settings.openOnLyrics) 1 else 0
            }, onDragStopped = { settle(-it / travel) })
            .then(if (pager != null) Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    touch++
                }
            }.playerPages(s, pager) else Modifier)
    ) {
        val landscape = expandedWidth >= (if (singlePhone) 480.dp else 600.dp) &&
            expandedHeight <= 540.dp && expandedWidth >= expandedHeight * 1.35f
        val sidebarLyrics = LocalPaneDocked.current && s.nav.pane == ListeningPane.Lyrics
        val split = supportsSideLyrics() && !sidebarLyrics && !landscape && expandedWidth >= 780.dp &&
            s.settings.showSideLyrics
        val showFocusedLyrics = !sidebarLyrics && s.nav.lyrics
        val focus by animateFloatAsState(if (showFocusedLyrics) 1f else 0f,
            if (s.settings.reduced) snap() else spatial.defaultSpatialSpec(), label = "歌词视图")
        val focusProgress = if (pager == null) focus.coerceIn(0f, 1f) else 0f
        val showCover by remember(pager) { computedStateOf { pager == null || abs(pager.page) < 1f } }
        val showLyrics by remember(pager) { computedStateOf { pager != null && pager.page > 0f && pager.page < 2f } }
        val inRoom = s.together.room != null
        val roomSpace = if (singlePhone && inRoom && !landscape) 64.dp else 0.dp
        val stageHeight = expandedHeight - roomSpace
        val short = stageHeight < 660.dp
        val fontScale = LocalDensity.current.fontScale
        val compactLandscape = singlePhone && landscape && (stageHeight - safeTop < 320.dp || fontScale > 1.2f)
        val toolsBelow = s.settings.showPlayerTools && when {
            singlePhone && landscape -> stageHeight - safeTop >= 370.dp && !compactLandscape
            landscape -> stageHeight >= 350.dp
            else -> stageHeight >= 500.dp
        }
        // Keep the last measurement through resize and cover travel. A new key would
        // discard it even when the controls keep their size and emit no new callback.
        var measuredControls by remember { mutableIntStateOf(0) }
        val coverGap = if (short) 6.dp else 16.dp
        val estimate = (if (short) 263.dp else 298.dp) + 178.dp * (fontScale - 1f).coerceAtLeast(0f)
        val measured = with(LocalDensity.current) { measuredControls.toDp() }
        val controlBudget = when {
            measuredControls > 0 -> measured + coverGap
            else -> if (toolsBelow) estimate else estimate - 52.dp
        }
        val stageWidth = when {
            landscape -> minOf(expandedWidth - 48.dp, 1000.dp)
            split -> minOf(expandedWidth, 1240.dp)
            else -> expandedWidth
        }
        val gap = if (landscape) 28.dp else 64.dp
        val lane = when {
            landscape -> (stageWidth - gap) * .45f
            split -> (stageWidth - gap) / 2
            else -> expandedWidth
        }
        val stageLeft = (expandedWidth - stageWidth) / 2
        val topMargin = 48.dp
        val verticalReserve = safeTop + topMargin + 16.dp
        val artSize = if (landscape) minOf(lane, (expandedHeight - 84.dp).coerceAtLeast(48.dp), 414.dp) else
            minOf(lane - 48.dp, expandedHeight * .46f, (stageHeight - controlBudget - verticalReserve).coerceAtLeast(72.dp), if (split) 472.dp else 414.dp)
        // Use the existing space below the sleeve to clear the room chip without shrinking the artwork.
        val artTop = if (landscape) {
            val centered = (expandedHeight - artSize) / 2
            if (inRoom && (singlePhone || s.settings.showPlayerTools)) maxOf(centered, safeTop + 54.dp)
            else centered
        } else ((stageHeight + safeTop - artSize - controlBudget) / 2)
            .coerceAtLeast(safeTop + topMargin)
        val controlsWidth = if (landscape) minOf(stageWidth - lane - gap, 452.dp) else
            minOf(lane - 40.dp, maxOf(380.dp, artSize))
        // The cover is height-limited, while lyrics can fill their whole lane.
        // Balance the space around the actual columns, keeping them together on wide screens.
        val splitInset = if (split) {
            val free = expandedWidth - controlsWidth - lane
            val between = minOf(free / 3, 160.dp)
            (free - between) / 2
        } else 0.dp
        val artLeft = if (split) splitInset + (controlsWidth - artSize) / 2 else stageLeft + (lane - artSize) / 2
        val start = if (compact) 40.dp else 52.dp
        // The stage, dock and sleeve share one progress so their screen offsets
        // add up to a straight path, including when the gesture reverses.
        val artTravel = p
        val sleeve = lerp(start, artSize, p)
        val sleeveTop = lerp((dockH - start) / 2, artTop, p)
        val sleeveLeft = lerp(if (compact) 14.dp else 19.dp, artLeft, p)
        val expandedAlpha = ((p - .40f) / if (compact) .32f else .42f).ease()
        val dockAlpha = 1f - ((p - if (compact) .18f else .08f) / .20f).ease()
        val flight = if (!s.settings.reduced && p > 0f && expandedAlpha < 1f && !showFocusedLyrics)
            remember { TransportFlight() } else null
        val focusLyrics = showFocusedLyrics && expandedAlpha > 0f
        // Prepare the controls during cover travel, before the lyrics enter. Keep the
        // invisible controls out of hit testing and accessibility until the fade begins.
        if (pager != null) {
            SongTransition(s, pager, artSize, artTop, artLeft, coverGap,
                minOf(lane - 40.dp, maxOf(380.dp, artSize)), coverPixels, safeTop, landscape)
        }
        if (showCover && p > (if (compact) .38f else .28f) && focusProgress < 1f) {
            val center = sleeveLeft + sleeve / 2
            val controlTop = sleeveTop + sleeve + coverGap
            val scrollControls = landscape || p >= .999f && (fontScale > 1.25f || expandedHeight < 500.dp ||
                controlBudget + artSize + verticalReserve > stageHeight)
            val controlArea = if (landscape) {
                val controlsLeft = stageLeft + lane + gap + (stageWidth - lane - gap - controlsWidth) / 2
                Modifier.offset(x = controlsLeft * (width / expandedWidth)).width(controlsWidth * (width / expandedWidth))
                    .fillMaxHeight().padding(top = safeTop + 48.dp,
                        bottom = bottomInset + (if (compactLandscape) 4.dp else 12.dp))
            } else if (scrollControls) {
                // Scroll below the cover. Moving a tall control column upwards
                // would hide its title and seek bar behind the artwork.
                Modifier.offset(x = sleeveLeft + (sleeve - controlsWidth) / 2)
                    .width(controlsWidth).fillMaxHeight()
                    .padding(top = controlTop, bottom = 8.dp + bottomInset + roomSpace)
            } else {
                // Measure the title, slider and buttons at their final width throughout
                // the flight. Only the layer moves and scales with the cover.
                val scale = minOf(((height - roomSpace * p - controlTop) / (controlBudget - 12.dp)).coerceIn(.42f, 1f),
                    minOf(center, width - center) * 2 / controlsWidth)
                Modifier.offset(center - controlsWidth / 2, controlTop)
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .width(controlsWidth)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(.5f, 0f)
                        scaleX = scale
                        scaleY = scale
                        alpha = expandedAlpha
                    }
            }
            Box(controlArea.pageLayer(pager, 0, pagePixels).revealControls(expandedAlpha, scrollControls).graphicsLayer {
                alpha = 1f - focusProgress
                translationX = -size.width * .18f * focusProgress
            },
                contentAlignment = if (landscape) Alignment.Center else Alignment.TopCenter) {
                StageControls(s, current, morph.coerceIn(0f, 1f), phase, fraction, short, landscape, scrollControls, toolsBelow,
                    flight = flight,
                    onMeasured = if (!landscape && (!scrollControls || p >= .999f)) { size -> measuredControls = size } else null,
                    swipe = pager, compactLandscape = compactLandscape, deckBase = with(LocalDensity.current) { (if (landscape) expandedHeight - safeTop else controlTop - safeTop).toPx() })
            }
        }
        val coverInteractive = p == 1f && !sidebarLyrics && !focusLyrics && (s.settings.showPlayerTools || !split)
        // The paused cover is smaller and vertically centered on the record.
        val reveal = (.16f + .03f * artTravel) * (1f - morph.coerceIn(0f, 1f))
        val recordSize = sleeve * (1f - reveal)
        val sleeveInset = with(LocalDensity.current) { (artTop - safeTop).toPx() }
        Box(
            Modifier.offset(sleeveLeft, sleeveTop)
                .size(sleeve)
                .pageLayer(pager, 0, pagePixels)
                .songLayer(pager, sleeveInset)
                .graphicsLayer {
                    clip = true
                    translationX = -size.width * .18f * focusProgress * expandedAlpha
                    alpha = 1f - focusProgress * expandedAlpha
                },
            contentAlignment = Alignment.Center,
        ) {
            // Keep the current cover decoded while the lyrics-only view is visible.
            if (reveal > 0f) {
                Canvas(Modifier.align(Alignment.CenterEnd).size(recordSize)) {
                    val r = size.minDimension / 2f
                    drawCircle(Color(0xff252328), r)
                    drawCircle(cs.primary.copy(alpha = .32f), r - .5.dp.toPx(), style = Stroke(1.dp.toPx()))
                    for (groove in 1..9) {
                        drawCircle(cs.primary.copy(alpha = .24f), r * (.48f + groove * .05f),
                            style = Stroke(width = 1.dp.toPx()))
                    }
                    drawCircle(cs.primaryContainer, r * .37f)
                }
            }
            Artwork(
                current.sleeve,
                Modifier.align(Alignment.CenterStart).size(recordSize)
                .then(
                    if (coverInteractive && showCover)
                        Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                            ) {
                                if (pager != null) s.nav.phonePage = 1 else s.nav.lyrics = !s.nav.lyrics
                            }
                            .semantics { contentDescription = "点按封面查看歌词" }
                    else Modifier
                ),
                lerp(9.dp, 22.dp, artTravel),
                decodePixels = coverPixels,
                onPalette = { s.cacheTrackPalette(current.sleeve, it) },
            )
        }
        // Measure the side lyrics between mounting the transport and revealing
        // the toolbar. Their first text layout otherwise lands on the same frame.
        val prepareLyrics = split && p > .40f
        if (prepareLyrics || showLyrics || (pager == null && expandedAlpha > 0f && (focusProgress > 0f || focusLyrics))) {
            // Lay out the lyrics at their destination size. Reflowing each line while the
            // dock grows also restarts the scroll that keeps the current lyric in focus.
            val sideMargin = maxOf(64.dp, (expandedHeight * .075f).coerceAtMost(96.dp))
            // Mirror asymmetric system insets outside the room header
            // so the active cue stays on the screen center, clear of the camera and bars.
            val startInset = outerInsets.calculateStartPadding(direction)
            val endInset = outerInsets.calculateEndPadding(direction)
            val sideExtra = maxOf(startInset, endInset) - minOf(startInset, endInset)
            val insetTop = outerInsets.calculateTopPadding()
            val insetBottom = outerInsets.calculateBottomPadding() + bottomInset
            val verticalInset = maxOf(insetTop + safeTop, insetBottom)
            val top = when {
                landscape && inRoom -> safeTop + 48.dp
                landscape -> verticalInset - insetTop
                split -> sideMargin
                else -> safeTop + topMargin
            }
            val lyricWidth = when {
                landscape -> minOf(expandedWidth - sideExtra - 24.dp, 568.dp).coerceAtLeast(0.dp)
                split -> lane
                else -> minOf(expandedWidth - 24.dp, 568.dp)
            }
            val bottom = when {
                landscape -> stageHeight - (verticalInset - insetBottom)
                split -> expandedHeight - sideMargin
                else -> stageHeight - bottomInset - 16.dp
            }
            val lyricHeight = (bottom - top).coerceAtLeast(0.dp)
            val left = when {
                landscape -> (expandedWidth - lyricWidth + endInset - startInset) / 2
                split -> lerp(expandedWidth - splitInset - lyricWidth, (expandedWidth - lyricWidth) / 2, focusProgress)
                else -> (expandedWidth - lyricWidth) / 2
            }
            val scale = minOf(width / expandedWidth, height / expandedHeight)
            val center = (left + lyricWidth / 2) * (width / expandedWidth)
            Box(Modifier.offset(center - lyricWidth * scale / 2, top * scale)
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .size(lyricWidth, lyricHeight)
                .revealControls(expandedAlpha, needsFadeLayer = false)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    if (pager != null) translationX = pagePixels * (1f - pager.page)
                    else if (!split) translationX = size.width * .18f * (1f - focusProgress)
                    alpha = expandedAlpha * if (split || pager != null) 1f else focusProgress
                }, contentAlignment = Alignment.Center) {
                Lyrics(s, compact = !split, centerCue = split || landscape)
            }
        }
        if (pager != null) {
            PreparePhoneQueue(s, pager)
            val queueVisible by remember(pager) { computedStateOf { pager.page < 0f } }
            val detailVisible by remember(pager) { computedStateOf { pager.page > 1f } }
            val area = Modifier.fillMaxSize().padding(top = safeTop + 48.dp, bottom = bottomInset + roomSpace)
            if (queueVisible) phoneState?.SaveableStateProvider("queue") {
                QueueContent(s, area.pageLayer(pager, -1, pagePixels), phone = true)
            }
            if (detailVisible) phoneState?.SaveableStateProvider("details") {
                SongDetails(s, current, area.pageLayer(pager, 2, pagePixels), load = s.nav.phonePage == 2)
            }
        }
        if (swipe != null && p > .65f) {
            val motion = LocalRoomMotion.current
            val entry = inRoom && (s.nav.pane == null || motion != null)
            val header = Modifier.align(Alignment.TopCenter).padding(top = safeTop)
            if (!(entry && landscape) && s.nav.pane != ListeningPane.Room && s.nav.pane != ListeningPane.Comments) {
                PlayerHandle(s, swipe, p, touch, header)
            }
            if (entry && (landscape || p == 1f)) {
                val anchor = if (landscape) header else Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + 12.dp)
                RoomChip(s, anchor.graphicsLayer {
                        alpha = ((p - .65f) * 6f).coerceIn(0f, 1f) * (1f - (motion?.fraction ?: 0f) * 4f).coerceAtLeast(0f)
                    }, indicator = if (landscape) {
                        { PlayerHandle(s, swipe, p, touch, Modifier, joined = true) }
                    } else null)
            }
        }
        val topTools = showCover && !focusLyrics && !toolsBelow
        if (expandedAlpha > 0f && (topTools || (!singlePhone && inRoom))) {
            val startInset = 16.dp
            Row(Modifier.align(Alignment.TopEnd)
                .padding(start = startInset, top = safeTop, end = 8.dp)
                .alpha(expandedAlpha), verticalAlignment = Alignment.CenterVertically) {
                if (!singlePhone && inRoom) {
                    // Align with the sleeve, including asymmetrical lanes and pinned sidebars.
                    val center = artLeft + artSize / 2 - startInset
                    val placement = if (!s.settings.showPlayerTools) Modifier else Modifier.layout { measurable, bounds ->
                        val chip = measurable.measure(bounds)
                        val reserved = if (topTools) 100.dp.roundToPx() else 0
                        val limit = (bounds.maxWidth - chip.width - reserved).coerceAtLeast(0)
                        val x = (center.roundToPx() - chip.width / 2).coerceIn(0, limit)
                        layout(x + chip.width, chip.height) { chip.placeRelative(x, 0) }
                    }
                    RoomChip(s, Modifier.padding(end = 8.dp).then(placement))
                }
                if (s.settings.showPlayerTools) Spacer(Modifier.weight(1f))
                if (topTools) {
                    Box(Modifier.width(48.dp)) {
                        PlayerTools(s, current, short)
                    }
                }
            }
        }
        if (dockAlpha > 0f) {
            val swipe = remember(s) { MiniSwipe() }
            val release = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
            Box(Modifier.then(if (compact) Modifier.pointerInput(s) { swipe.track(this, s, release) } else Modifier)
                .offset(y = sleeveTop + (sleeve - dockH) / 2)
                .fillMaxWidth().height(dockH).alpha(dockAlpha)) {
                val controls =
                    Modifier.fillMaxSize()
                        .clickable(interactionSource = null, indication = null, onClickLabel = "展开播放器") { if (!split) s.nav.openPlayer() else s.nav.expansionTarget = 1f }
                        .padding(start = sleeveLeft + sleeve + 12.dp, end = if (compact) 7.dp else 12.dp)
                if (compact) MiniPlayer(s, morph, phase, fraction, controls, dockW, swipe, flight)
                else WidePlayerDock(s, morph, phase, fraction, controls, flight)
                Box(Modifier.offset(x = sleeveLeft).width(sleeve).fillMaxHeight()
                    .clickable(interactionSource = null, indication = null, onClickLabel = "展开封面") {
                        s.nav.openPlayer()
                    })
            }
        }
        if (flight != null) {
            val center = if (landscape) width * .74f else lerp(width * .76f, sleeveLeft + sleeve / 2, (p / .54f).ease())
            val baseline = if (landscape) height * .68f else height - dockH / 2 - (height - dockH) * .18f - roomSpace * p
            Transport(s.transportPlaying, morph.coerceIn(0f, 1f), phase, 48.dp,
                modifier = Modifier.offset(center - 24.dp, baseline - 24.dp)
                    .then(flight.travel(dockAlpha, ((p - .40f) / .15f).ease(), p)), toggle = null)
        }
    }
}

@Composable
private fun StageSurface(
    s: PlayerState,
    palette: AmbientPalette,
    swipe: PlayerSwipe?,
    p: Float,
    insets: PaddingValues,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier) {
        if (p > 0f) {
            val direction by remember(swipe) { derivedStateOf { swipe?.song?.sign?.toInt() ?: 0 } }
            val preview = if (direction != 0) s.adjacent(direction)?.let { s.artworkPalette(it.sleeve) } else null
            AmbientFlowBackground(palette, s.settings.dark, s.settings.style, s.settings.reduced, stage = true, playing = s.transportPlaying,
                preview = preview, previewFraction = { abs(swipe?.song ?: 0f) },
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    alpha = p
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
        Box(Modifier.fillMaxSize().padding(insets), content = content)
    }
}

private fun Modifier.revealControls(opacity: Float, needsFadeLayer: Boolean): Modifier =
    when {
        opacity <= 0f -> clearAndSetSemantics { hideFromAccessibility() }.layout { child, constraints ->
            val body = child.measure(constraints)
            layout(body.width, body.height) {}
        }
        needsFadeLayer -> alpha(opacity)
        else -> this
    }

@Composable
private fun StageTitle(s: PlayerState, current: TrackSummary, landscape: Boolean, largeText: Boolean, phone: Boolean) {
    val singleLine = landscape && !LocalSpaciousWindow.current
    MarqueeGroup {
        // Keep the hit target centered on the title, including when the marquee starts.
        Box(Modifier.fillMaxWidth().wrapContentWidth()
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClickLabel = "歌曲详情") {
                if (phone) s.nav.phonePage = 2 else s.nav.showPane(ListeningPane.Details, current)
            }.padding(horizontal = 10.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center) {
            TrackTitle(
                current.name,
                s.transportPlaying,
                style =
                    (if (landscape || largeText) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge)
                        .copy(textAlign = TextAlign.Center, fontWeight = FontWeight.Black),
                maxLines = if (singleLine) 1 else if (largeText) 3 else 2, auto = true,
            )
        }
        if (s.settings.showPlayerTools && s.settings.showPlayerCredits) Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            // Leave enough of the single-line row for the generally longer album title.
            Box(Modifier.weight(if (singleLine) .7f else 1f, fill = false)) {
                PlayerArtistLink(s, current, MaterialTheme.typography.bodySmall, singleLine = singleLine)
            }
            current.albumId?.let { albumId ->
                if (current.album.isNotBlank()) {
                    Box(Modifier.weight(1f, fill = false)) {
                        PlaybackCredit(current.album, Glyph.Cover, "查看专辑", current.sleeve, singleLine) {
                            s.nav.expansionTarget = 0f
                            s.nav.openAlbum(CatalogEntry(albumId, current.album, current.coverUrl))
                        }
                    }
                }
            }
        }
    }
}

// Move the original artwork and title, including the paused record. Clip only
// what passes the transport or header. The progress slider stays stationary.
private fun Modifier.songLayer(swipe: PlayerSwipe?, top: Float): Modifier =
    if (swipe == null) this else drawWithContent {
        val dy = -swipe.song * swipe.deckHeight
        if (dy == 0f) drawContent() else clipRect(top = -top, bottom = swipe.deckHeight - top) {
            translate(top = dy) { this@drawWithContent.drawContent() }
        }
    }.graphicsLayer()

@Composable
private fun BoxScope.SongTransition(s: PlayerState, swipe: PlayerSwipe, artSize: Dp, artTop: Dp,
    artLeft: Dp, gap: Dp, controlsWidth: Dp, coverPixels: Int, safeTop: Dp, landscape: Boolean) {
    val step by remember(swipe) { derivedStateOf { swipe.song.sign.toInt() } }
    if (step == 0) return
    val adjacent = s.adjacent(step) ?: return
    val height = with(LocalDensity.current) { swipe.deckHeight.toDp() }
    Box(Modifier.fillMaxWidth().padding(top = safeTop).height(height).clipToBounds().clearAndSetSemantics { }) {
        Column(Modifier.fillMaxWidth().graphicsLayer { translationY = (step - swipe.song) * swipe.deckHeight }
            .padding(top = (artTop - safeTop).coerceAtLeast(0.dp)), horizontalAlignment = Alignment.CenterHorizontally) {
            val position = if (landscape) Modifier.align(Alignment.Start).offset(x = artLeft) else Modifier
            Artwork(adjacent.sleeve, position.size(artSize), 22.dp, decodePixels = coverPixels,
                onPalette = { s.cacheTrackPalette(adjacent.sleeve, it) })
            if (!landscape) {
                Spacer(Modifier.height(gap))
                Column(Modifier.width(controlsWidth)) {
                    StageTitle(s, adjacent, false, LocalDensity.current.fontScale > 1.25f, true)
                }
            }
        }
    }
}

@Composable
private fun StageControls(s: PlayerState, current: TrackSummary, morph: Float, phase: () -> Float,
    fraction: () -> Float, short: Boolean, landscape: Boolean, scrollControls: Boolean, toolsBelow: Boolean,
    onMeasured: ((Int) -> Unit)?, swipe: PlayerSwipe? = null, deckBase: Float = 0f, compactLandscape: Boolean = false,
    flight: TransportFlight? = null) {
    val cs = MaterialTheme.colorScheme
    val largeText = LocalDensity.current.fontScale > 1.25f
    Column(
        modifier = (if (scrollControls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .then(if (onMeasured == null) Modifier else Modifier.onSizeChanged { onMeasured(it.height) }),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (swipe != null) SideEffect { swipe.deckBase = deckBase }
        Column(Modifier.then(if (swipe == null) Modifier else Modifier
            .onSizeChanged { swipe.titleHeight = if (landscape) 0 else it.height }
            .then(if (landscape) Modifier else Modifier.songLayer(swipe, deckBase)))) {
            StageTitle(s, current, landscape, largeText, swipe != null)
        }
        Spacer(Modifier.height(if (short) 2.dp else 10.dp))
        val preview = remember(current.id) { mutableStateOf<Float?>(null) }
        @Composable fun Seek(modifier: Modifier) {
            Wave(fraction, morph, phase, modifier.reserveSeek(swipe), preview = preview) {
                s.seekMs((it * current.durationMs).toLong())
            }
        }
        if (!compactLandscape) Seek(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (compactLandscape) Arrangement.spacedBy(8.dp) else Arrangement.SpaceBetween) {
            ElapsedTime(s, preview)
            if (compactLandscape) Seek(Modifier.weight(1f))
            TimeLabel(current.seconds)
        }
        val neighbor = transportNeighbor(s)
        val previousPress = remember { MutableInteractionSource() }
        val nextPress = remember { MutableInteractionSource() }
        val left by previousPress.collectIsPressedAsState()
        val right by nextPress.collectIsPressedAsState()
        val push by animateFloatAsState(when { left -> 1f; right -> -1f; else -> 0f },
            MaterialTheme.motionScheme.fastSpatialSpec(), label = "播放控制联动")
        Box {
            Row(
                Modifier.padding(top = if (short) 2.dp else 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Action(
                    Glyph.Previous,
                    "上一首",
                    { s.skip(-1) },
                    tone = ActionTone.Tonal,
                    shape = ButtonGroupDefaults.connectedLeadingButtonShape,
                    size = 56.dp,
                    interaction = previousPress,
                    modifier = neighbor.graphicsLayer {
                        scaleX = 1f + .20f * push.coerceAtLeast(0f)
                        transformOrigin = TransformOrigin(0f, .5f)
                    },
                    iconSize = 28.dp,
                )
                val keySize = if (compactLandscape) 64.dp else 80.dp
                if (flight != null) Spacer(flight.stage.size(keySize))
                else Transport(s.transportPlaying, morph, phase, keySize,
                    modifier = Modifier.graphicsLayer {
                        scaleX = 1f - .14f * abs(push)
                        translationX = 5.6.dp.toPx() * push
                    }) {
                    s.togglePlayback()
                }
                Action(
                    Glyph.Next,
                    "下一首",
                    { s.skip(1) },
                    tone = ActionTone.Tonal,
                    shape = ButtonGroupDefaults.connectedTrailingButtonShape,
                    size = 56.dp,
                    interaction = nextPress,
                    modifier = neighbor.graphicsLayer {
                        scaleX = 1f + .20f * (-push).coerceAtLeast(0f)
                        transformOrigin = TransformOrigin(1f, .5f)
                    },
                    iconSize = 28.dp,
                )
            }
        }
        if (toolsBelow) PlayerTools(s, current, short)
    }
}

private class ToolAction(val icon: Glyph, val label: String, val click: () -> Unit)

@Composable
private fun PlayerTools(s: PlayerState, current: TrackSummary, short: Boolean) {
    val scope = rememberCoroutineScope()
    var more by remember { mutableStateOf(false) }
    var quality by remember(current.id) { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var timer by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(false) }
    val remaining = sleepTimerRemaining(s.sleepTimer)
    var editing by remember { mutableStateOf(false) }
    var timing by remember(current.id) { mutableStateOf(false) }
    val liked = s.library.isLiked(current.id)
    val id = current.id
    val hearts = if (!id.isDeviceSong && s.nav.expansionTarget > 0f) rememberHearts(s, id) else null
    val comments = if (!id.isDeviceSong && s.nav.expansionTarget > 0f) rememberCommentCount(s, id) else null
    val phoneQueue = !LocalSpaciousWindow.current
    val actions = buildMap {
        if (!current.id.isDeviceSong) put(PlayerTool.Favorite, ToolAction(Glyph.Heart, if (liked) "取消喜欢" else "喜欢这首歌") { scope.launch { s.library.favorite() } })
        put(PlayerTool.Queue, ToolAction(Glyph.Queue, "待播队列") {
            if (phoneQueue) s.nav.phonePage = -1 else s.nav.queue = true
        })
        if (!current.id.isDeviceSong) put(PlayerTool.Comments, ToolAction(Glyph.Comment, "歌曲评论") { s.nav.inspected = null; s.nav.showPane(ListeningPane.Comments) })
        put(PlayerTool.Info, ToolAction(Glyph.Quality, "音质") { quality = true })
        s.together.takeIf { it.room == null }?.let {
            put(PlayerTool.Together, ToolAction(Glyph.Together, "一起听", it::open))
        }
        put(PlayerTool.Timer, ToolAction(Glyph.Timer, remaining?.let { "定时停止播放，$it" } ?: "定时停止播放") { timer = true })
        put(PlayerTool.Volume, ToolAction(if (s.volume == 0f) Glyph.Muted else Glyph.Volume, "调节音量") { volume = true })
        put(PlayerTool.Settings, ToolAction(Glyph.Settings, "播放器显示选项") { options = true })
    }
    Box {
        BoxWithConstraints(if (s.settings.showPlayerTools) Modifier.fillMaxWidth().padding(top = if (short) 2.dp else 12.dp) else Modifier,
            contentAlignment = Alignment.Center) {
            val pinned = s.settings.playerTools.filter { it in actions }
            val slots = if (s.settings.showPlayerTools) (((maxWidth + 4.dp) / 52.dp).toInt() - 1).coerceAtLeast(0) else 0
            val visible = pinned.take(slots)
            val levels = if (more || quality) rememberQualities(s, current.id) else null
            val overflow = pinned.drop(slots) + actions.keys.filterNot { it in pinned }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                visible.forEach { tool -> key(tool) {
                    val item = actions.getValue(tool)
                    if (tool == PlayerTool.Favorite) {
                        SongMetric(item.icon, hearts, "喜欢这首歌", item.click, checked = liked, player = true, trackId = current.id)
                    } else if (tool == PlayerTool.Comments) {
                        SongMetric(item.icon, comments, item.label, item.click, player = true)
                    } else Box {
                        Action(item.icon, item.label, item.click, ActionTone.Ghost, size = 48.dp)
                        if (tool == PlayerTool.Info && quality && levels == null)
                            BusyIndicator(Modifier.align(Alignment.BottomCenter).size(12.dp))
                        if (tool == PlayerTool.Info && quality && levels != null) IeyMenu(true, { quality = false }, Modifier.width(SongMenuWidth)) {
                            AudioMenu(s, current, levels) { quality = false }
                        }
                        if (tool == PlayerTool.Settings && options) PlayerDisplayOptions(s.settings) { options = false }
                        if (tool == PlayerTool.Timer && timer) SleepTimerOptions(s) { timer = false }
                        if (tool == PlayerTool.Volume && volume) VolumePopup(s) { volume = false }
                    }
                } }
                Box {
                    BadgedBox(badge = {
                        if (remaining != null && PlayerTool.Timer in overflow) Badge()
                    }) {
                        Action(Glyph.More, "更多播放操作", { more = true }, ActionTone.Ghost, size = 48.dp)
                    }
                    val child = quality && PlayerTool.Info !in visible
                    val page = if (child && levels != null) SongMenuPage.Quality else SongMenuPage.Actions
                    val back: (() -> Unit)? = if (child) ({ quality = false }) else null
                    SongMenuPopup(more, { more = false; quality = false }, back, page, s.settings.reduced) { visiblePage ->
                        if (visiblePage == SongMenuPage.Quality) {
                            AudioMenu(s, current, levels.orEmpty()) { quality = false }
                            return@SongMenuPopup
                        }
                        overflow.forEach { tool ->
                            val item = actions.getValue(tool)
                            val count = when (tool) {
                                PlayerTool.Favorite -> hearts
                                PlayerTool.Comments -> comments
                                else -> null
                            }
                            IeyMenuItem(text = { Text(item.label) }, trailingIcon = count?.let { { MenuCount(it) } }, leadingIcon = {
                                if (tool == PlayerTool.Info && quality && levels == null) BusyIndicator(Modifier.size(20.dp))
                                else Symbol(item.icon, filled = tool != PlayerTool.Favorite || liked)
                            }, onClick = { if (tool != PlayerTool.Info) { more = false; quality = false }; item.click() })
                        }
                        if (!s.verses?.lines.isNullOrEmpty()) {
                            val pick = LocalImportLyrics.current
                            if (current.id.isDeviceSong && pick != null) {
                                IeyMenuItem(text = { Text("更换 LRC") }, leadingIcon = { Symbol(Glyph.Lyrics) },
                                    onClick = { more = false; pick(current.id) })
                            }
                            IeyMenuItem(text = { Text("校准歌词") }, leadingIcon = { Symbol(Glyph.Lyrics) },
                                onClick = { more = false; timing = true })
                        }
                        if (overflow.isNotEmpty()) HorizontalDivider()
                        IeyMenuItem(text = { Text("编辑快捷按钮") }, leadingIcon = { Symbol(Glyph.Sort) },
                            onClick = { more = false; editing = true })
                    }
                    IeyMenu(timing, { timing = false }) {
                        val offset = s.lyricOffset
                        val value = when {
                            offset < 0 -> "提前 ${-offset} ms"
                            offset > 0 -> "延后 $offset ms"
                            else -> "原始时间"
                        }
                        Text(value, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
                            style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.padding(horizontal = 8.dp)) {
                            TextButton({ s.lyricOffset -= 200 }, enabled = offset > -15000) { Text("提前") }
                            TextButton({ s.lyricOffset = 0 }, enabled = offset != 0L) { Text("重置") }
                            TextButton({ s.lyricOffset += 200 }, enabled = offset < 15000) { Text("延后") }
                        }
                    }
                    if (options && PlayerTool.Settings !in visible) PlayerDisplayOptions(s.settings) { options = false }
                    if (editing) PlayerToolEditor(s.settings) { editing = false }
                    if (timer && PlayerTool.Timer !in visible) SleepTimerOptions(s) { timer = false }
                    if (volume && PlayerTool.Volume !in visible) VolumePopup(s) { volume = false }
                }
            }
        }
    }
}

@Composable
private fun PlayerDisplayOptions(settings: PlayerSettings, close: () -> Unit) {
    DetailOptions("播放器显示", "完成", close) {
        LyricPreview(settings)
        SegmentedSettings("歌词") { lyricChoices(settings) }
        val wide = supportsSideLyrics()
        SegmentedSettings("布局") { playerLayoutChoices(settings, wide) }
    }
}

@Composable
private fun PlayerHandle(s: PlayerState, swipe: PlayerSwipe, p: Float, touch: Int, modifier: Modifier, joined: Boolean = false) {
    var awake by remember { mutableStateOf(true) }
    if (!joined) LaunchedEffect(s.nav.phonePage, p == 1f, touch) {
        awake = true
        kotlinx.coroutines.delay(2200)
        awake = false
    }
    val opacity by animateFloatAsState(if (joined || awake || p < 1f) 1f else 0f,
        if (s.settings.reduced) snap() else MaterialTheme.motionScheme.fastEffectsSpec())
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    Canvas(modifier.size(if (joined) 68.dp else 88.dp, 48.dp).semantics { contentDescription = "收起播放器" }
        .clickable(interactionSource = interactions, indication = null, role = Role.Button) { s.nav.expansionTarget = 0f }
        .padding(horizontal = if (joined) 6.dp else 12.dp, vertical = if (joined) 4.dp else 10.dp)
        .clip(RoundedCornerShape(50)).indication(interactions, ripple(bounded = false))) {
        val morph = ((1f - p) * 9f).coerceIn(0f, 1f)
        val visibility = if (joined) 1f else opacity * ((p - .65f) * 6f).coerceIn(0f, 1f)
        val page = swipe.page
        var x = center.x - 21.dp.toPx()
        for (i in -1..2) {
            val weight = (1f - abs(page - i)).coerceIn(0f, 1f)
            val end = x + weight * 12.dp.toPx()
            val left = (i + 1) * 5f - 10f
            fun point(from: Float, to: Float) = Offset(
                from + (center.x + to.dp.toPx() - from) * morph,
                center.y + (3f - abs(to) * .6f).dp.toPx() * morph)
            val color = androidx.compose.ui.graphics.lerp(colors.onSurface.copy(alpha = .32f), colors.primary,
                weight + (1 - weight) * morph)
            drawLine(color, point(x, left), point(end, left + 5f), (5f - morph * 1.6f).dp.toPx(),
                cap = StrokeCap.Round, alpha = visibility)
            x = end + 10.dp.toPx()
        }
    }
}
