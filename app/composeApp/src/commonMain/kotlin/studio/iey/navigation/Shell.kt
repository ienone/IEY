@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
)

package studio.iey.navigation

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.navigationevent.*
import androidx.navigationevent.compose.*
import coil3.compose.LocalPlatformContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.feature.*
import studio.iey.theme.*

internal val LocalWindowDragArea = staticCompositionLocalOf<(@Composable (Modifier) -> Unit)?> { null }
internal val LocalCaptionSize = staticCompositionLocalOf { DpSize.Zero }
internal val WindowControlsInset = 88.dp

@Composable
fun IeyApp(s: PlayerState = remember { PlayerState() }, runClock: Boolean = true, playbackHosted: Boolean = false, warmPlayer: Boolean = false) {
    val warmup = if (warmPlayer) remember(s) { PlayerWarmup() } else null
    if (!playbackHosted) LaunchedEffect(s, runClock) { s.followPlayback(runClock) }
    LaunchedEffect(s, runClock) {
        while (runClock) {
            s.refreshDate()
            delay(60_000)
        }
    }
    val owner = s.account?.id
    LaunchedEffect(s, owner, s.accountGeneration) { if (owner != null) s.loadListenerDetails(owner) }
    val song = s.track
    LaunchedEffect(s, song?.id) {
        if (song != null && s.verses == null) s.loadLyrics(song.id)
    }
    val artworkContext = LocalPlatformContext.current
    AppThemes(s) { palette ->
        val scheme = MaterialTheme.motionScheme
        val cs = MaterialTheme.colorScheme
        val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerDpSize
        CompositionLocalProvider(
            LocalSpaciousWindow provides (window.width >= 780.dp && window.height > 540.dp),
            LocalMotionClock provides rememberWindowMotionClock(),
            LocalDemoArtwork provides (s.repository === LocalIeyRepository),
            LocalArtworkPalettes provides remember(s, artworkContext) {
                ArtworkPaletteCache { loadPaletteCover(artworkContext, it) }
            }
        ) {
            val transport = rememberTransportMotion(s)
            val draft = s.playlistDraft
            if (draft != null) CreatePlaylistDialog(s, draft)
            else s.playlistDestination?.let { PlaylistDestinationDialog(s, it) }
            s.together?.takeIf { it.visible }?.let { session -> PlaybackTheme { TogetherDialog(s, session) } }
            if (s.loginVisible) LoginDialog(s)
            HoverTransitionLayout(s) {
                val shared = this
                ListeningWorkspace(s) { queueDocked, commentsDocked, togglePin ->
                    val docked = queueDocked || commentsDocked
                    // On phones the flow extends under the system bars, outside the inset page.
                    val mobile = LocalMobileUi.current
                    if (mobile) WorkspaceFlow(s, palette, Modifier.fillMaxSize())
                    // Each destination owns its top inset, including both pages during interactive back.
                    // imePadding already resizes the workspace. Counting the keyboard again
                    // as a bottom safe inset can shrink a filtered playlist to a single row.
                    val bars = WindowInsets.safeDrawing.exclude(WindowInsets.ime)
                    val pageInsets = if (maxWidth < 600.dp) bars.only(WindowInsetsSides.Horizontal) else bars
                    BoxWithConstraints(
                        Modifier.fillMaxSize().then(if (song != null) warmup?.input ?: Modifier else Modifier)
                            .imePadding().windowInsetsPadding(pageInsets)
                    ) {
                        val t = IeyDensityTokens.at(maxWidth)
                        val compact = t.size == SizeClass.Compact
                        val bottomInset = if (compact) bars.asPaddingValues().calculateBottomPadding() else 0.dp
                        val roomy = maxWidth >= 960.dp && !s.compactRail
                        val scope = rememberCoroutineScope()
                        val host = remember { SnackbarHostState() }
                        var finger by remember { mutableStateOf<Float?>(null) }
                        val stageEvent = rememberNavigationEventState(NavigationEventInfo.None)
                        val queueEvent = rememberNavigationEventState(NavigationEventInfo.None)
                        val active = stageEvent.transitionState.backEvent?.progress.takeUnless { mobile && s.lyrics }
                        val expansionProgress by interactiveFraction(
                            s.expansionTarget, finger ?: active?.let { 1f - it }, scheme.slowSpatialSpec()
                        )
                        val tabsHeight = compactTabsHeight(LocalDensity.current.fontScale)
                        val travel = with(LocalDensity.current) { tabsHeight.toPx() }
                        val visit = s.currentVisit
                        val barScroll = key(visit, compact, travel) {
                            BottomAppBarDefaults.exitAlwaysScrollBehavior(
                                state = rememberBottomAppBarState(initialHeightOffsetLimit = -travel,
                                    initialHeightOffset = -travel * visit.collapsedBar),
                                snapAnimationSpec = scheme.defaultSpatialSpec(),
                                flingAnimationSpec = null,
                            )
                        }
                        val collapseProgress = if (compact) {
                            val owner = LocalNavigationEventDispatcherOwner.current
                            val transition = owner?.navigationEventDispatcher?.transitionState?.collectAsState()?.value
                            val progress = transition.backEvent?.progress
                            val stack = s.tabStacks.getValue(s.tab)
                            val previous = stack.getOrNull(stack.lastIndex - 1)
                            val preview = if (previous != null && progress != null && s.expansionTarget == 0f &&
                                !s.queue && s.commentsTrack == null) {
                                androidx.compose.ui.util.lerp(visit.collapsedBar, previous.collapsedBar, progress)
                            } else null
                            navigationBarFraction(visit, barScroll.state.collapsedFraction.coerceIn(0f, 1f), preview)
                        } else 0f
                        val dock = PlayerDockLayout(compact, collapseProgress, LocalDensity.current.fontScale)
                        val typing = LocalMobileUi.current && expansionProgress == 0f &&
                            WindowInsets.ime.getBottom(LocalDensity.current) > 0
                        val reserved = if (typing) 0.dp else dock.contentBottom(song != null)
                        val windowDrag = LocalWindowDragArea.current
                        val desktop = !LocalMobileUi.current && (!compact || windowDrag != null)
                        SideEffect { s.desktopHistory = desktop }
                        // Clip at the navigation tabs only. Lists scroll behind the player and
                        // reserve its largest clearance at the end, independent of tab animation.
                        val viewportBottom = if (compact && !typing) dock.tabsVisibleHeight else 0.dp
                        val pageDockInset = rememberUpdatedState(when {
                            !compact -> reserved
                            typing || song == null -> 0.dp
                            else -> dock.height + 12.dp
                        })
                        // In landscape the keyboard can leave less than two rows below the search bar.
                        val shortIme = typing && !compact && maxHeight < 280.dp
                        val showHeader = (!compact || windowDrag != null) &&
                            (!shortIme || s.stack.lastOrNull() == Tab.Search.name)
                        val edge = if (compact || shortIme) 0.dp else DesktopContentEdge
                        val animatedRail by animateDpAsState(if (roomy) 200.dp else 84.dp,
                            if (s.reduced) snap() else scheme.defaultEffectsSpec(), label = "导航宽度")
                        val showRail = !compact && !shortIme
                        val railWidth = if (showRail) animatedRail else 0.dp
                        val header = if (!showHeader) 0.dp else if (compact) 56.dp else DesktopContentTop
                        val stageCoversPage = expansionProgress >= 1f && song != null
                        if (!mobile) WorkspaceFlow(s, palette, Modifier.fillMaxSize().placeUnlessCovered(stageCoversPage))
                        val panelOpen = (s.queue && !queueDocked) || (s.commentsTrack != null && !commentsDocked)
                        if (showRail) {
                            val resize = maxWidth >= 960.dp
                            val scroll = maxHeight - header < 560.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                            Crossfade(roomy, modifier = Modifier.behindPanel(panelOpen || stageCoversPage)
                                .placeUnlessCovered(stageCoversPage).width(railWidth).fillMaxHeight().padding(top = header)
                                .clipToBounds().testTag("navigation-rail"),
                                animationSpec = if (s.reduced) snap() else scheme.fastEffectsSpec(), label = "导航布局") { wide ->
                                // Keep labels at their final width while the viewport slides over them.
                                Rail(s, wide, resize, scroll, Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                                    .width(if (wide) 200.dp else 84.dp))
                            }
                        }
                        if (showHeader) {
                            if (!stageCoversPage) windowDrag?.invoke(Modifier.fillMaxWidth().height(header))
                            val navStart = maxOf(railWidth + 4.dp, if (windowDrag != null) WindowControlsInset else 0.dp)
                            if (desktop) Box(Modifier.behindPanel(panelOpen || stageCoversPage)
                                .placeUnlessCovered(stageCoversPage).padding(start = navStart).height(header),
                                contentAlignment = Alignment.CenterStart) {
                                HistoryControls(s)
                            }
                            Box(
                                Modifier.behindPanel(panelOpen || stageCoversPage).placeUnlessCovered(stageCoversPage)
                                    .padding(start = if (desktop) navStart + 112.dp else railWidth, end = (if (compact) 12.dp else edge) + if (docked) 0.dp else LocalCaptionSize.current.width)
                                    .height(header)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (compact && s.stack.last() == Tab.Search.name)
                                    SearchInput(s, Modifier.fillMaxWidth().height(48.dp).testTag("search-input"))
                                else if (mobile && LocalSpaciousWindow.current) {
                                    Box(Modifier.widthIn(max = t.maxContent).fillMaxWidth().padding(horizontal = t.gutter)) {
                                        SearchHeader(s, compact = false)
                                    }
                                } else SearchHeader(s, compact = false)
                            }
                        }
                        // Keep the dock and the full-screen stage in one gesture hierarchy.
                        val pageWidth = (maxWidth - railWidth - edge).coerceAtLeast(0.dp)
                        val pageHeight = (maxHeight - bottomInset - header - edge).coerceAtLeast(0.dp)
                        // Compact navigation slides on scroll. Keep that changing inset
                        // out of page state so it only affects measurement.
                        val pageDensity = rememberUpdatedState(if (compact) t else t.copy(viewportHeight = pageHeight - reserved))
                        val expandedWidth = maxWidth
                        val expandedHeight = maxHeight - bottomInset
                        val coverPixels = playerCoverPixels(maxWidth, expandedHeight, LocalDensity.current)
                        PreloadArtwork(s, coverPixels)
                        val inset = 1f - expansionProgress
                        // The insets already determine the stage bounds. Avoid a second
                        // subcomposition on every frame as the canvas expands.
                        val stageWidth = expandedWidth - railWidth - edge
                        val stageHeight = expandedHeight - header - edge
                        val canvasBounds = Modifier.behindPanel(panelOpen).fillMaxSize().padding(
                            start = railWidth * inset,
                            top = header * inset,
                            end = edge * inset,
                            bottom = edge * inset,
                        )
                        val canvasShape = RoundedCornerShape(if (compact) 0.dp else ContentCornerRadius * inset)
                        Box(
                            canvasBounds.clip(canvasShape)
                                .background(
                                    when {
                                        s.style != BackgroundStyle.FullAmbientFlow ->
                                            cs.surface.copy(alpha = inset)
                                        compact -> Color.Transparent
                                        else -> cs.surfaceContainerLow.copy(alpha = .76f * inset)
                                    }
                                )
                                .testTag("content-canvas")
                        ) {
                            Column(
                                Modifier.fillMaxSize()
                                    .layout { child, constraints ->
                                        // Only the player grows. Keep the page at its resting width so grids,
                                        // wrapped text and image requests stay stable throughout the gesture.
                                        val page = child.measure(Constraints.fixed(pageWidth.roundToPx(), pageHeight.roundToPx()))
                                        layout(constraints.maxWidth, constraints.maxHeight) {
                                            if (!stageCoversPage) page.placeRelative(
                                                (railWidth * expansionProgress).roundToPx(),
                                                (header * expansionProgress).roundToPx(),
                                            )
                                        }
                                    }
                                    .padding(bottom = viewportBottom)
                                    .clipToBounds()
                                    .then(
                                        if (compact) compactScrollObserver(barScroll)
                                        else Modifier
                                    )
                                    .testTag("page-viewport"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                val pageDispatcher =
                                    rememberNavigationEventDispatcherOwner(
                                        enabled =
                                            !panelOpen &&
                                                s.expansionTarget == 0f
                                    )
                                CompositionLocalProvider(
                                    LocalNavigationEventDispatcherOwner provides pageDispatcher,
                                    LocalToolbarNavigation provides desktop,
                                    LocalNavigationRailVisible provides showRail,
                                    LocalGlobalSearchVisible provides showHeader,
                                    LocalPageWidth provides pageWidth,
                                    LocalVisualActivity provides (LocalVisualActivity.current && s.expansionTarget == 0f),
                                ) {
                                    shared.PageNavigation(s, pageDensity, pageDockInset)
                                }
                            }

                            if (desktop && !compact && song != null && expansionProgress < 1f) {
                                Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(reserved + 32.dp)
                                    .background(Brush.verticalGradient(
                                        0f to cs.surface.copy(alpha = 0f),
                                        .48f to cs.surface.copy(alpha = .55f * inset),
                                        1f to cs.surface.copy(alpha = .96f * inset),
                                    )))
                            }

                            if (compact && !typing && collapseProgress < 1f && expansionProgress < .38f) {
                                Box(
                                    Modifier.align(Alignment.BottomCenter)
                                        .offset(y = tabsHeight * collapseProgress)
                                        .alpha(1f - expansionProgress / .38f)
                                        .background(cs.surfaceContainer).padding(bottom = bottomInset)
                                ) {
                                    BottomTabs(s)
                                }
                            }
                        }

                        // The mobile backdrop extends past the page clip into the system bars.
                        if (song != null && !typing) PlaybackTheme { playerPalette ->
                            Box(if (desktop) canvasBounds.clip(canvasShape) else canvasBounds) {
                                NowPlayingStage(
                                    s,
                                    t,
                                    playerPalette,
                                    dock,
                                    transport,
                                    expansionProgress,
                                    warmup = warmup,
                                    coverPixels = coverPixels,
                                    viewportWidth = stageWidth,
                                    viewportHeight = stageHeight,
                                    bottomInset = bottomInset,
                                    outerInsets = pageInsets.asPaddingValues(),
                                    expandedWidth = expandedWidth,
                                    expandedHeight = expandedHeight,
                                    onDrag = { delta ->
                                        finger = ((finger ?: expansionProgress) + delta).coerceIn(0f, 1f)
                                    },
                                    settle = { velocity ->
                                        val from = finger ?: expansionProgress
                                        val target =
                                            if (velocity > .5f || velocity >= -.5f && from > .5f) 1f
                                            else 0f
                                        scope.launch {
                                            s.expansionTarget = target
                                            finger = null
                                        }
                                    },
                                )
                            }
                        }
                        NavigationBackHandler(
                            stageEvent,
                            isBackEnabled =
                                !panelOpen &&
                                    s.expansionTarget > .5f,
                            onBackCompleted = { if (mobile && s.lyrics) s.lyrics = false else s.expansionTarget = 0f },
                        )
                        val reveal = key(queueDocked) { panelVisibility(s.queue && !queueDocked, queueEvent.transitionState.backEvent) }
                        var sheetHeight by remember { mutableIntStateOf(0) }
                        val safeTop = bars.asPaddingValues().calculateTopPadding()
                        if (!queueDocked && (s.queue || reveal.visible)) {
                            reveal.Scrim("关闭队列") { s.queue = false }
                            val wideQueue = LocalMobileUi.current && !compact && maxHeight <= 540.dp
                            val panelW = when {
                                compact -> maxWidth
                                wideQueue -> minOf(maxWidth - 56.dp, 820.dp)
                                else -> minOf(maxWidth, 420.dp)
                            }
                            val panel = if (compact) {
                                val limit = minOf(maxHeight * .84f, 660.dp,
                                    maxHeight - safeTop - bottomInset)
                                Modifier.align(Alignment.BottomCenter)
                                    .onSizeChanged { sheetHeight = it.height }
                                    .slidePanel(reveal, compact)
                                    .width(panelW).heightIn(max = limit.coerceAtLeast(0.dp)).padding(bottom = bottomInset)
                                    .then(if (s.reduced) Modifier else Modifier.animateContentSize(scheme.fastSpatialSpec()))
                            } else Modifier.align(Alignment.CenterEnd)
                                .padding(top = LocalCaptionSize.current.height).slidePanel(reveal, compact).width(panelW).fillMaxHeight()
                            PlaybackTheme {
                                QueuePanel(s, compact, panel, togglePin, wide = wideQueue)
                            }
                        }
                        NavigationBackHandler(
                            queueEvent,
                            isBackEnabled = s.queue,
                            onBackCompleted = { s.queue = false },
                        )
                        LaunchedEffect(s.notice) {
                            s.notice?.let { notice ->
                                val result = host.showSnackbar(notice.message,
                                    actionLabel = if (notice.openQueue) "查看队列" else if (notice.undo != null) "撤销" else null,
                                    duration = if (notice.openQueue) SnackbarDuration.Long else SnackbarDuration.Short)
                                if (notice.openQueue && result == SnackbarResult.ActionPerformed) s.queue = true
                                if (result == SnackbarResult.ActionPerformed) notice.undo?.invoke()
                                if (s.notice === notice) s.notice = null
                            }
                        }
                        LaunchedEffect(s.playbackError) {
                            s.playbackError?.let { host.showSnackbar(it) }
                        }
                        val notice = if (compact && s.queue && !queueDocked) {
                            // Follow the sheet while it shrinks on removal. Keep Undo below the status bar.
                            Modifier.layout { measurable, constraints ->
                                val child = measurable.measure(constraints)
                                val room = (constraints.maxHeight - safeTop.roundToPx() - child.height).coerceAtLeast(0)
                                layout(child.width, child.height) { child.place(0, -minOf(sheetHeight, room)) }
                            }
                        } else Modifier.padding(bottom = bottomInset + if (expansionProgress < .1f) reserved + 4.dp else 12.dp)
                        SnackbarHost(host, Modifier.align(Alignment.BottomCenter).then(notice)) { data ->
                            Snackbar(data, containerColor = cs.surfaceContainerHighest, contentColor = cs.onSurface,
                                actionColor = cs.primary, actionContentColor = cs.primary, dismissActionContentColor = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppThemes(s: PlayerState, content: @Composable (AmbientPalette) -> Unit) {
    IeyTheme(s.basePalette, s.dark, s.reduced, s.paletteStyle, s.highContrastDark, s.systemColors) { palette ->
        ProvidePlayback(s.playbackPalette, s.dark) { content(palette) }
    }
}

// Keep scrolling direct. Only override the bar while previewing a different page or
// settling back to the scroll position of the page that won the gesture.
@Composable
private fun navigationBarFraction(visit: PageVisit, scrolled: Float, preview: Float?): Float {
    var override by remember { mutableStateOf<Float?>(null) }
    val motion = MaterialTheme.motionScheme
    SideEffect {
        visit.collapsedBar = scrolled
        if (preview != null) override = preview
    }
    // Only a released back gesture needs a settling coroutine. Ordinary scroll
    // samples already follow the finger and the bottom bar's own snap animation.
    if (preview == null && override != null) LaunchedEffect(visit, scrolled) {
        animate(override ?: scrolled, scrolled, animationSpec = motion.fastSpatialSpec()) { value, _ -> override = value }
        override = null
    }
    return (preview ?: override ?: scrolled).coerceIn(0f, 1f)
}

internal val NavigationEventTransitionState?.backEvent: NavigationEvent?
    get() = (this as? NavigationEventTransitionState.InProgress)?.latestEvent

// Composition only needs to know when an exiting panel can be removed.
// Draw and layer callbacks follow the continuous fraction without rebuilding the page.
internal class PanelMotion(progress: State<Float>) {
    val fraction by progress
    val visible by derivedStateOf { fraction > 0f }

    @Composable
    fun Scrim(label: String, opacity: Float = .42f, close: () -> Unit) {
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Color.Black, alpha = opacity * fraction)
        }.clickable(interactionSource = null, indication = null, onClickLabel = label, onClick = close))
    }
}

@Composable
internal fun Modifier.slidePanel(motion: PanelMotion, compact: Boolean): Modifier {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    return graphicsLayer {
        val travel = 1f - motion.fraction
        translationY = if (compact) size.height * travel else 0f
        translationX = if (compact) 0f else size.width * travel * direction
    }
}

@Composable
internal fun panelVisibility(open: Boolean, gesture: NavigationEvent?): PanelMotion {
    val progress = interactiveFraction(if (open) 1f else 0f, gesture?.let { 1f - it.progress },
        MaterialTheme.motionScheme.defaultSpatialSpec())
    return remember(progress) { PanelMotion(progress) }
}

// Drag frames follow the pointer directly. On release both cancellation and completion
// settle the same value from the last sampled position, without a second rebound clock.
@Composable
private fun interactiveFraction(target: Float, dragged: Float?, settle: AnimationSpec<Float>): State<Float> {
    val position = remember { Animatable(target) }
    LaunchedEffect(dragged, target, settle) {
        if (dragged != null) position.snapTo(dragged) else position.animateTo(target, settle)
    }
    val input = rememberUpdatedState(dragged)
    return remember { derivedStateOf { (input.value ?: position.value).coerceIn(0f, 1f) } }
}

@Composable
private fun HoverTransitionLayout(s: PlayerState, content: @Composable SharedTransitionScope.() -> Unit) {
    HoverHost(s) { SharedTransitionLayout(content = content) }
}

@Composable
private fun WorkspaceFlow(s: PlayerState, palette: AmbientPalette, modifier: Modifier) {
    // ListeningWorkspace already paints the solid surface for both non-flow styles.
    if (s.style == BackgroundStyle.FullAmbientFlow) {
        AmbientFlowBackground(palette, s.dark, s.style, reducedMotion = s.reduced, stage = false,
            playing = s.expansionTarget < 1f, modifier = modifier)
    }
}

// Preserve the rail and search controls across a player gesture without painting or
// hit-testing them while the stage covers the window.
private fun Modifier.placeUnlessCovered(covered: Boolean): Modifier = layout { child, constraints ->
    val body = child.measure(constraints)
    layout(body.width, body.height) {
        if (!covered) body.placeRelative(0, 0)
    }
}

internal fun Modifier.behindPanel(covered: Boolean): Modifier =
    if (covered) clearAndSetSemantics { hideFromAccessibility() }
        .focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()
    else this

@Composable
private fun compactScrollObserver(behavior: BottomAppBarScrollBehavior): Modifier {
    val connection = remember(behavior) {
        object : NestedScrollConnection by behavior.nestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val used = behavior.nestedScrollConnection.onPostScroll(consumed, available, source)
                // A pull towards the top can reveal the tabs even after the list runs out of content.
                if (available.y > 0f && source == NestedScrollSource.UserInput) {
                    behavior.state.heightOffset += available.y
                }
                return used
            }
        }
    }
    return Modifier.nestedScroll(connection)
}

@Composable
private fun HistoryControls(s: PlayerState) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.testTag("history-controls"), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (back in listOf(true, false)) {
            val label = if (back) "返回" else "前进"
            val shape = if (back) RoundedCornerShape(24.dp, 8.dp, 8.dp, 24.dp)
                else RoundedCornerShape(8.dp, 24.dp, 24.dp, 8.dp)
            ControlHint(label) {
                FilledTonalIconButton(onClick = { if (back) s.goBack() else s.goForward() },
                    enabled = if (back) s.canGoBack else s.canGoForward,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = label },
                    shape = shape, colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = cs.secondaryContainer, contentColor = cs.onSecondaryContainer,
                        disabledContainerColor = cs.surfaceContainerHigh, disabledContentColor = cs.onSurface.copy(alpha = .38f))) {
                    Symbol(Glyph.Back, Modifier.size(22.dp).scale(if (back) 1f else -1f, 1f), LocalContentColor.current)
                }
            }
        }
    }
}

@Composable
private fun Rail(s: PlayerState, roomy: Boolean, canResize: Boolean, scrollEntireRail: Boolean, modifier: Modifier) {
    val lists = if (s.userLists.isEmpty() && s.nickname == null) s.playlists else s.orderedPlaylists
    val playlistRoute = if (s.nickname == null && s.userLists.isEmpty()) "playlists" else "userplaylists"
    val destinations = remember(lists, playlistRoute, roomy) {
        buildSet {
            Tab.entries.forEach { add(it.name) }
            if (roomy) lists.forEach { add("list/${it.id}") } else add(playlistRoute)
        }
    }
    val selectedRoute = s.stack.lastOrNull { it in destinations }
    if (!roomy) {
        Column(
            modifier.fillMaxHeight().padding(bottom = DesktopContentEdge),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Tab.destinations.forEach { tab ->
                    WideNavigationRailItem(
                        selected = selectedRoute == tab.name,
                        onClick = { s.selectTab(tab) },
                        icon = { Symbol(tab.icon, filled = selectedRoute == tab.name) },
                        label = { Text(tab.label) },
                        railExpanded = false,
                    )
                }
                WideNavigationRailItem(
                    selected = selectedRoute == playlistRoute,
                    onClick = { s.open(playlistRoute) },
                    icon = { Symbol(Glyph.Playlist, filled = selectedRoute == playlistRoute) },
                    label = { Text("歌单") },
                    railExpanded = false,
                )
            }
            Action(Glyph.Settings, "设置", { s.open("settings") }, ActionTone.Ghost, size = 48.dp,
                filled = s.stack.last().startsWith("settings"), modifier = Modifier.testTag("profile-settings-button"))
            if (canResize) RailToggle(false, Modifier.padding(vertical = 1.dp)) { s.compactRail = false }
        }
        return
    }
    val navigation: @Composable () -> Unit = {
        Tab.destinations.forEach { tab ->
            RailLink(
                tab.label,
                tab.icon,
                selectedRoute == tab.name,
            ) {
                s.selectTab(tab)
            }
        }
        RailHeading(if (s.userLists.isEmpty() && s.nickname == null) "推荐歌单" else "我的歌单")
    }
    Column(modifier.fillMaxHeight().padding(bottom = DesktopContentEdge)) {
        if (!scrollEntireRail) navigation()
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (scrollEntireRail) item(key = "destinations") { Column { navigation() } }
            items(lists, key = { it.id.toString() }) { list ->
                val selected = selectedRoute == "list/${list.id}"
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) selectionSurface(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.colorScheme.primary) else Color.Transparent)
                        .artHover(list.sleeve)
                        .selectable(selected, interactionSource = rememberWithoutHoverIndication(
                            remember { androidx.compose.foundation.interaction.MutableInteractionSource() }),
                            indication = artRipple(list.sleeve), role = Role.Tab) { s.openPlaylist(list) }
                        .heightIn(min = 48.dp)
                        .padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Artwork(
                        list.sleeve,
                        Modifier.size(32.dp).testTag("rail-art-${list.id}"),
                        radius = 6.dp, listTint = true,
                    )
                    Label(
                        list.name,
                        MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            RailLink("设置", Glyph.Settings, s.stack.last().startsWith("settings"),
                Modifier.weight(1f).testTag("profile-settings-button")) { s.open("settings") }
            RailToggle(true, Modifier.padding(end = 10.dp)) { s.compactRail = true }
        }
    }
}

@Composable
private fun RailToggle(expanded: Boolean, modifier: Modifier = Modifier, toggle: () -> Unit) {
    val label = if (expanded) "收起导航" else "展开导航"
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    ControlHint(label) {
        QuietIconButton(toggle, modifier.size(48.dp).semantics { contentDescription = label }) {
            Canvas(Modifier.size(20.dp)) {
                val unit = size.width / 20f
                val stroke = 1.6f * unit
                drawRoundRect(ink, Offset(unit, 2.5f * unit), androidx.compose.ui.geometry.Size(18 * unit, 15 * unit),
                    androidx.compose.ui.geometry.CornerRadius(3 * unit), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                drawLine(ink, Offset(7 * unit, 3 * unit), Offset(7 * unit, 17 * unit), stroke)
                val tip = Offset((if (expanded) 11.5f else 14.5f) * unit, 10 * unit)
                val end = (if (expanded) 14.5f else 11.5f) * unit
                drawLine(ink, tip, Offset(end, 7 * unit), stroke, StrokeCap.Round)
                drawLine(ink, tip, Offset(end, 13 * unit), stroke, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun RailHeading(title: String) {
    Label(title, MaterialTheme.typography.labelMedium, muted = true,
        modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 24.dp, bottom = 8.dp))
}

@Composable
private fun RailLink(title: String, icon: Glyph, selected: Boolean, modifier: Modifier = Modifier, action: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.padding(horizontal = 10.dp, vertical = 1.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(if (selected) selectionSurface(cs.surfaceContainerLow, cs.primary) else Color.Transparent)
            .selectable(selected, role = Role.Tab, onClick = action)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(
            icon,
            Modifier.size(19.dp),
            if (selected) cs.primary else cs.onSurfaceVariant,
            filled = selected,
        )
        Label(
            title,
            MaterialTheme.typography.labelLarge.let { if (selected) it.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) else it },
            color = if (selected) cs.primary else cs.onSurface,
        )
    }
}

@Composable
private fun BottomTabs(s: PlayerState) {
    ShortNavigationBar(
        modifier = Modifier.height(compactTabsHeight(LocalDensity.current.fontScale)).testTag("bottom-tabs"),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        windowInsets = WindowInsets(0),
    ) {
        Tab.destinations.forEach { tab ->
            val selected = s.tab == tab
            ShortNavigationBarItem(selected = selected, onClick = { s.selectTab(tab) },
                icon = { Symbol(tab.icon, Modifier.size(24.dp), filled = selected) },
                label = { Text(tab.label) })
        }
    }
}
