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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.*
import androidx.navigationevent.compose.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.feature.*
import studio.iey.theme.*

@Composable
fun IeyApp(s: PlayerState = remember { PlayerState() }, runClock: Boolean = true) {
    LaunchedEffect(s, s.resumeOwner, s.rememberPosition) { s.observePlaybackSession() }
    LaunchedEffect(s, s.retry) { s.loadDaily() }
    LaunchedEffect(s, s.retry) { s.loadPlaylists() }
    LaunchedEffect(s, s.retry) { s.loadLibrary() }
    LaunchedEffect(s, s.date, s.retry) { s.loadStats() }
    LaunchedEffect(s, runClock) {
        while (runClock) {
            s.refreshDate()
            delay(60_000)
        }
    }
    LaunchedEffect(s, s.queueSource, s.playlistQueueVersion) {
        s.queueSource?.substringAfter("playlist/", "")?.toULongOrNull()?.let {
            s.completePreviewQueue(it)
        }
    }
    val song = s.track
    LaunchedEffect(s, song?.id, s.playing, runClock) {
        if (song != null && s.playing) {
            s.listened(song)
            while (runClock) {
                delay(1000)
                s.countSecond()
            }
        }
    }
    LaunchedEffect(s, song?.id) { song?.let { s.loadLyrics(it.id) } }
    if (s.audio != null) {
        LaunchedEffect(s) { s.audio.synchronize(s) }
    } else {
        LaunchedEffect(s, song?.id) { song?.let { s.loadStream(it.id) } }
        LaunchedEffect(s, s.playing, song?.id, runClock) {
            if (s.playing && runClock)
                while (true) {
                    delay(1000)
                    s.tick()
                }
        }
    }
    LaunchedEffect(s, s.pendingFmNext) { s.finishFmStep() }
    IeyTheme(s.appPalette.palette, s.dark, s.reduced) { palette ->
        val scheme = MaterialTheme.motionScheme
        val cs = MaterialTheme.colorScheme
        val transport = rememberTransportMotion(s)
        CompositionLocalProvider(
            LocalArtworkPalettes provides remember(s) { ArtworkPaletteCache() }
        ) {
            if (s.loginVisible) LoginDialog(s)
            s.commentsTrack?.let { track -> SongCommentsDialog(track, s.repository) { s.commentsTrack = null } }
            SharedTransitionLayout {
                val shared = this
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    AmbientFlowBackground(
                        palette,
                        s.dark,
                        s.style,
                        reducedMotion = s.reduced,
                        stage = false,
                        playing = s.style == BackgroundStyle.FullAmbientFlow,
                        modifier = Modifier.fillMaxSize(),
                    )
                    val portraitUnderStatusBar = maxWidth < 600.dp && s.stack.last().startsWith("artist/") &&
                        s.expansionTarget == 0f
                    val pageInsets = if (portraitUnderStatusBar) {
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                    } else WindowInsets.safeDrawing
                    BoxWithConstraints(
                        Modifier.fillMaxSize().windowInsetsPadding(pageInsets)
                    ) {
                        val t = IeyDensityTokens.at(maxWidth)
                        val compact = t.size == SizeClass.Compact
                        val roomy = maxWidth >= 960.dp
                        val scope = rememberCoroutineScope()
                        val host = remember { SnackbarHostState() }
                        val slide = remember { Animatable(s.expansionTarget) }
                        var finger by remember { mutableStateOf<Float?>(null) }
                        val stageEvent = rememberNavigationEventState(NavigationEventInfo.None)
                        val queueEvent = rememberNavigationEventState(NavigationEventInfo.None)
                        val active =
                            (stageEvent.transitionState
                                    as? NavigationEventTransitionState.InProgress)
                                ?.latestEvent
                                ?.progress
                        val queueGesture =
                            (queueEvent.transitionState
                                    as? NavigationEventTransitionState.InProgress)
                                ?.latestEvent
                                ?.progress
                        val back = remember { Animatable(0f) }
                        LaunchedEffect(active, scheme) {
                            if (active != null) back.snapTo(active)
                            else back.animateTo(0f, scheme.defaultSpatialSpec())
                        }
                        val gesture = (active ?: back.value).coerceIn(0f, 1f)
                        LaunchedEffect(s.expansionTarget, finger == null, scheme) {
                            if (finger == null)
                                slide.animateTo(s.expansionTarget, scheme.slowSpatialSpec())
                        }
                        val expansionProgress =
                            ((finger ?: slide.value) * (1f - .19f * gesture)).coerceIn(0f, 1f)
                        val travel = with(LocalDensity.current) { CompactTabsHeight.toPx() }
                        val barScroll = key(s, compact, s.stack.last(), travel) {
                            BottomAppBarDefaults.exitAlwaysScrollBehavior(
                                state = rememberBottomAppBarState(initialHeightOffsetLimit = -travel),
                                snapAnimationSpec = scheme.defaultSpatialSpec(),
                                flingAnimationSpec = null,
                            )
                        }
                        val collapseProgress = if (compact) barScroll.state.collapsedFraction.coerceIn(0f, 1f) else 0f
                        val dock = PlayerDockLayout(compact, collapseProgress, LocalDensity.current.fontScale)
                        val typing = compact && s.stack.last() == Tab.Search.name &&
                            WindowInsets.ime.getBottom(LocalDensity.current) > 0 && expansionProgress == 0f
                        val reserved = if (typing) 0.dp else dock.contentBottom(song != null)
                        val viewportBottom = reserved * (1f - collapseProgress)
                        val edge = if (compact) 0.dp else 14.dp
                        val railWidth =
                            when {
                                compact -> 0.dp
                                roomy -> 200.dp
                                else -> 84.dp
                            }
                        val header = if (compact) 0.dp else 62.dp
                        val stageCoversPage = expansionProgress >= 1f && song != null
                        val panelOpen = s.queue || s.audioInfo
                        if (!compact && !stageCoversPage) {
                            Rail(
                                s,
                                roomy,
                                Modifier.behindPanel(panelOpen).width(railWidth)
                                    .padding(top = header)
                                    .testTag("navigation-rail"),
                            )
                            val contentInset = if (roomy) {
                                ((maxWidth - railWidth - edge - t.maxContent) / 2).coerceAtLeast(0.dp) + t.gutter
                            } else 0.dp
                            Box(
                                Modifier.behindPanel(panelOpen).padding(start = railWidth + contentInset, end = edge)
                                    .height(header)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                SearchHeader(s, compact = false)
                            }
                        }
                        // Keep the dock and the full-screen stage in one gesture hierarchy.
                        val inset = 1f - expansionProgress
                        BoxWithConstraints(
                            Modifier.behindPanel(panelOpen).fillMaxSize()
                                .padding(
                                    start = railWidth * inset,
                                    top = header * inset,
                                    end = edge * inset,
                                    bottom = edge * inset,
                                )
                                .clip(RoundedCornerShape(if (compact) 0.dp else 28.dp * inset))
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
                                    .then(if (stageCoversPage) Modifier.layout { child, constraints ->
                                        // Keep the scroll state and composition for the return gesture.
                                        val page = child.measure(constraints)
                                        layout(page.width, page.height) { }
                                    } else Modifier)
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
                                            !s.queue &&
                                                !s.audioInfo &&
                                                s.expansionTarget == 0f
                                    )
                                CompositionLocalProvider(
                                    LocalNavigationEventDispatcherOwner provides pageDispatcher
                                ) {
                                    NavDisplay(
                                        backStack = s.stack,
                                        onBack = s::pop,
                                        sharedTransitionScope = shared,
                                        transitionSpec = {
                                            fadeIn(scheme.defaultEffectsSpec()) togetherWith
                                                fadeOut(scheme.defaultEffectsSpec())
                                        },
                                        popTransitionSpec = {
                                            fadeIn(scheme.defaultEffectsSpec()) togetherWith
                                                fadeOut(scheme.defaultEffectsSpec())
                                        },
                                        predictivePopTransitionSpec = {
                                            (slideInHorizontally(scheme.defaultSpatialSpec()) {
                                                -it / 7
                                            } +
                                                fadeIn(
                                                    scheme.defaultEffectsSpec(),
                                                    initialAlpha = .68f,
                                                )) togetherWith
                                                (scaleOut(
                                                    scheme.defaultSpatialSpec(),
                                                    targetScale = .9f,
                                                ) +
                                                    slideOutHorizontally(
                                                        scheme.defaultSpatialSpec()
                                                    ) {
                                                        it / 4
                                                    })
                                        },
                                        entryProvider = { route ->
                                            NavEntry(route) {
                                                val visibility =
                                                    androidx.navigation3.ui
                                                        .LocalNavAnimatedContentScope
                                                        .current
                                                val corners by
                                                    visibility.transition.animateDp(
                                                        transitionSpec = { scheme.defaultSpatialSpec() },
                                                        label = "详情圆角"
                                                    ) {
                                                        if (it == EnterExitState.Visible) 0.dp
                                                        else 30.dp
                                                    }
                                                val transitionTint =
                                                    if (corners > 0.5.dp)
                                                        cs.surface.copy(alpha = 0.36f)
                                                    else Color.Transparent
                                                Box(
                                                    Modifier.fillMaxSize()
                                                        .clip(
                                                            RoundedCornerShape(
                                                                corners.coerceAtLeast(0.dp)
                                                            )
                                                        )
                                                        .background(transitionTint),
                                                    contentAlignment = Alignment.TopCenter,
                                                ) {
                                                    with(shared) {
                                                        Pages(
                                                            route,
                                                            s,
                                                            t,
                                                            reserved - viewportBottom,
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                    )
                                }
                            }

                            if (compact && !typing && collapseProgress < 1f && expansionProgress < .16f) {
                                Box(
                                    Modifier.align(Alignment.BottomCenter)
                                        .offset(y = CompactTabsHeight * collapseProgress)
                                        .alpha(1f - expansionProgress / .16f)
                                        .background(cs.surfaceContainer)
                                ) {
                                    BottomTabs(s)
                                }
                            }

                            if (song != null && !typing) IeyTheme(
                                if (s.style == BackgroundStyle.PureTheme) s.appPalette.palette else s.ambientPalette,
                                s.dark,
                                s.reduced,
                            ) { playerPalette ->
                                NowPlayingStage(
                                    s,
                                    t,
                                    playerPalette,
                                    dock,
                                    transport,
                                    expansionProgress,
                                    gesture,
                                    onDrag = { delta ->
                                        finger = ((finger ?: slide.value) + delta).coerceIn(0f, 1f)
                                    },
                                    settle = { velocity ->
                                        val from = finger ?: slide.value
                                        val target =
                                            if (velocity > .5f || velocity >= -.5f && from > .5f) 1f
                                            else 0f
                                        scope.launch {
                                            slide.snapTo(from)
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
                                !s.audioInfo &&
                                    !s.queue &&
                                    s.expansionTarget > .5f,
                            onBackCompleted = { s.expansionTarget = 0f },
                        )
                        val queueOpen by
                            animateFloatAsState(
                                if (s.queue) 1f else 0f,
                                scheme.defaultSpatialSpec(),
                            )
                        val queueBack by
                            animateFloatAsState(queueGesture ?: 0f, scheme.fastSpatialSpec())
                        val reveal =
                            (queueOpen * (1f - (queueGesture ?: queueBack) * .9f)).coerceIn(0f, 1f)
                        if (reveal > 0f) {
                            Box(
                                Modifier.fillMaxSize()
                                    .background(Color.Black.copy(alpha = .42f * reveal))
                                    .clickable(interactionSource = null, indication = null, onClickLabel = "关闭队列") { s.queue = false }
                            )
                            val panelW = if (compact) maxWidth else minOf(maxWidth, 420.dp)
                            val panelH = if (compact) minOf(maxHeight * .84f, 660.dp) else maxHeight
                            QueuePanel(s, compact,
                                Modifier.align(
                                        if (compact) Alignment.BottomCenter else Alignment.CenterEnd
                                    )
                                    .offset(
                                        if (compact) 0.dp else panelW * (1 - reveal),
                                        if (compact) panelH * (1 - reveal) else 0.dp,
                                    )
                                    .size(panelW, panelH),
                            )
                        }
                        NavigationBackHandler(
                            queueEvent,
                            isBackEnabled = s.queue,
                            onBackCompleted = { s.queue = false },
                        )
                        AudioInfoOverlay(s, compact)
                        LaunchedEffect(s.notice) {
                            s.notice?.let { notice ->
                                val result = host.showSnackbar(notice.message,
                                    actionLabel = if (notice.openQueue) "查看队列" else null,
                                    duration = if (notice.openQueue) SnackbarDuration.Long else SnackbarDuration.Short)
                                if (notice.openQueue && result == SnackbarResult.ActionPerformed) s.queue = true
                                s.notice = null
                            }
                        }
                        LaunchedEffect(s.playbackError) {
                            s.playbackError?.let { host.showSnackbar(it) }
                        }
                        SnackbarHost(
                            host,
                            Modifier.align(Alignment.BottomCenter)
                                .padding(
                                    bottom = if (expansionProgress < .1f) reserved + 4.dp else 12.dp
                                ),
                        )
                    }
                }
            }
        }
    }
}

private fun Modifier.behindPanel(covered: Boolean): Modifier =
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
private fun Rail(s: PlayerState, roomy: Boolean, modifier: Modifier) {
    val tabs = listOf(Tab.Home, Tab.Discover, Tab.Library)
    val lists = if (s.userLists.isEmpty() && s.nickname == null) s.playlists else s.libraryPlaylists
    if (!roomy) {
        Column(
            modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            tabs.forEach { tab ->
                WideNavigationRailItem(
                    selected = s.stack.last() == tab.name,
                    onClick = { s.selectTab(tab) },
                    icon = { Symbol(tab.icon) },
                    label = { Text(if (tab == Tab.Library) "音乐库" else tab.label) },
                    railExpanded = false,
                )
            }
            RailHeading("我的", compact = true) { s.open(Tab.Profile.name) }
            libraryLinks.forEach { item ->
                WideNavigationRailItem(
                    selected = s.stack.last() == item.route,
                    onClick = { s.open(item.route) },
                    icon = { Symbol(item.icon) },
                    label = { Text(if (item.route == "liked") "喜欢" else item.title) },
                    railExpanded = false,
                )
            }
            val playlistRoute = if (s.nickname == null && s.userLists.isEmpty()) "playlists" else "userplaylists"
            WideNavigationRailItem(
                selected = s.stack.last() == playlistRoute,
                onClick = { s.open(playlistRoute) },
                icon = { Symbol(Glyph.Queue) },
                label = { Text("歌单") },
                railExpanded = false,
            )
        }
        return
    }
    Column(modifier.fillMaxHeight().padding(bottom = 12.dp)) {
        tabs.forEach { tab ->
            RailLink(
                if (tab == Tab.Library) "音乐库" else tab.label,
                tab.icon,
                s.stack.last() == tab.name,
            ) {
                s.selectTab(tab)
            }
        }
        RailHeading("我的") { s.open(Tab.Profile.name) }
        libraryLinks.forEach { item ->
            RailLink(item.title, item.icon, s.stack.last() == item.route) { s.open(item.route) }
        }
        RailHeading(if (s.userLists.isEmpty() && s.nickname == null) "推荐歌单" else "我的歌单")
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)
        ) {
            lists.forEach { list ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { s.openPlaylist(list) }
                            .heightIn(min = 48.dp)
                            .padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Artwork(
                            list.sleeve,
                            Modifier.size(32.dp).testTag("rail-art-${list.id}"),
                            radius = 6.dp,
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
    }
}

@Composable
private fun RailHeading(title: String, compact: Boolean = false, action: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    HorizontalDivider(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 17.dp),
        color = cs.outlineVariant,
    )
    if (action == null) {
        Label(title, MaterialTheme.typography.labelMedium, muted = true,
            modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 7.dp, bottom = 7.dp))
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = action).heightIn(min = 44.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (compact) Arrangement.Center else Arrangement.SpaceBetween,
    ) {
        Label(title, MaterialTheme.typography.labelMedium, muted = true)
        if (!compact) Symbol(Glyph.Forward, Modifier.size(16.dp), cs.onSurfaceVariant)
    }
}

@Composable
private fun RailLink(title: String, icon: Glyph, selected: Boolean, action: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.padding(horizontal = 10.dp, vertical = 1.dp)
            .fillMaxWidth()
            .height(40.dp)
            .clip(CircleShape)
            .background(if (selected) cs.primaryContainer else Color.Transparent)
            .clickable(role = Role.Tab, onClick = action)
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
            MaterialTheme.typography.labelLarge,
            color = if (selected) cs.onPrimaryContainer else cs.onSurface,
        )
    }
}

@Composable
private fun BottomTabs(s: PlayerState) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .height(CompactTabsHeight)
            .testTag("bottom-tabs")
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(Tab.Home, Tab.Discover, Tab.Library, Tab.Profile).forEach { t ->
            val selected = s.tab == t
            val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable(
                    interactionSource = interactions, indication = null, role = Role.Tab,
                ) { s.selectTab(t) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
            ) {
                Box(
                    Modifier.size(52.dp, 30.dp)
                        .clip(CircleShape)
                        .background(if (selected) cs.primaryContainer else Color.Transparent)
                        .indication(interactions, LocalIndication.current),
                    contentAlignment = Alignment.Center,
                ) {
                    Symbol(
                        t.icon,
                        Modifier.size(20.dp),
                        color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        filled = selected,
                    )
                }
                Label(
                    t.label,
                    MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                    ),
                    color = if (selected) cs.primary else cs.onSurfaceVariant,
                )
            }
        }
    }
}
