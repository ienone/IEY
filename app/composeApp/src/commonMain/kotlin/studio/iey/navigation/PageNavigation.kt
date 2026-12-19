@file:OptIn(
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package studio.iey.navigation

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateDp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import kotlin.math.roundToInt
import androidx.navigationevent.NavigationEvent
import studio.iey.feature.LocalMobileUi
import studio.iey.feature.LocalPageTop
import studio.iey.feature.pageTopInsets
import studio.iey.feature.Pages
import studio.iey.feature.SongDetails
import studio.iey.theme.AmbientFlowBackground
import studio.iey.theme.PlaybackTheme
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

internal enum class PageMotion(val arriving: Float, val leaving: Float) {
    Open(1f, -.33f), Back(-.33f, 1f), NextTab(.5f, -.17f), PreviousTab(-.5f, .17f),
}

// Navigation seeks the entire transition timeline during back. Keep phone transforms
// on one linear clock so small gestures and direction changes preserve intermediate frames.
internal const val RouteTravelMillis = 300
internal const val RouteReleaseMillis = 54
internal const val RoutePreviewFraction = 1f - RouteReleaseMillis.toFloat() / RouteTravelMillis
internal val LocalInteractiveRoute = compositionLocalOf { false }

internal const val TabTravelMillis = 240
internal fun pageEnter() = fadeIn(tween(145, delayMillis = 65, easing = LinearOutSlowInEasing))
internal fun pageExit() = fadeOut(tween(80, easing = FastOutLinearInEasing))

internal val LocalShortTabMotion = compositionLocalOf { false }

@Composable
internal fun SharedTransitionScope.PageNavigation(s: PlayerState, density: State<IeyDensityTokens>, inset: State<Dp>) {
    val reduced = s.reduced
    val scheme = MaterialTheme.motionScheme
    val interactive = LocalMobileUi.current || density.value.size == SizeClass.Compact
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val distance = with(LocalDensity.current) {
        (if (density.value.size == SizeClass.Compact) 36.dp else 24.dp).roundToPx() * direction
    }
    val page: (PageVisit) -> NavEntry<PageVisit> = { visit ->
        NavEntry(visit, contentKey = visit.id) {
            val route = visit.route
            val visibility = LocalNavAnimatedContentScope.current
            val motion = MaterialTheme.motionScheme
            val surface = MaterialTheme.colorScheme.surface
            // Settle wide tab transitions promptly so outgoing grids can be released.
            val changingTab = s.pageMotion == PageMotion.NextTab || s.pageMotion == PageMotion.PreviousTab
            val shortTabMotion = changingTab && (s.tab == Tab.Home || density.value.size != SizeClass.Compact)
            // Let Home finish its normal corner spring when leaving. A quick
            // reversal can then reuse the carousel, while shared artwork still
            // settles promptly and does not hold the next destination open.
            val shortPageMotion = shortTabMotion && (route != Tab.Home.name || s.tab == Tab.Home)
            val phone = density.value.size == SizeClass.Compact
            val corners = visibility.transition.animateDp(
                transitionSpec = {
                    if (interactive) tween(RouteTravelMillis, easing = LinearEasing)
                    else if (shortPageMotion) tween(TabTravelMillis, easing = LinearOutSlowInEasing) else motion.defaultSpatialSpec()
                }, label = "详情圆角",
            ) { if (it == EnterExitState.Visible || s.reduced) 0.dp else 24.dp }
            // Desktop pages already have an opaque surface during navigation. Fade
            // through that color directly instead of compositing two window-sized
            // textures. Finish the exit before drawing the destination, also on pop.
            val reveal = if (interactive || reduced) null else visibility.transition.animateFloat(
                transitionSpec = {
                    if (targetState == EnterExitState.Visible) tween(145, delayMillis = 80, easing = LinearOutSlowInEasing)
                    else tween(80, easing = FastOutLinearInEasing)
                }, label = "页面显现",
            ) { if (it == EnterExitState.Visible) 1f else 0f }
            val shift = if (interactive || s.reduced) null else visibility.transition.animateFloat(
                transitionSpec = {
                    if (shortPageMotion) tween(TabTravelMillis, easing = LinearOutSlowInEasing) else motion.fastSpatialSpec()
                }, label = "页面位移",
            ) {
                when (it) {
                    EnterExitState.Visible -> 0f
                    EnterExitState.PreEnter -> s.pageMotion.arriving
                    EnterExitState.PostExit -> s.pageMotion.leaving
                }
            }
            // Wide layouts already inset the workspace. Artwork headers draw under
            // the status bar themselves and apply the same inset inside the header.
            val topInsets = if (phone) pageTopInsets() else WindowInsets(0)
            val origin = if (phone && visit != s.currentVisit) s.currentVisit.listeningReturn?.takeIf {
                it.fromDetails && s.tabStacks.getValue(s.tab).let { stack -> stack.getOrNull(stack.lastIndex - 1) == visit }
            } else null
            val artworkHeader = origin != null || visit is PageVisit.Artist || visit is PageVisit.Album || visit is PageVisit.Playlist
            Box(Modifier.fillMaxSize().behindPanel(s.currentVisit != visit).offset {
                IntOffset((distance * (shift?.value ?: 0f)).roundToInt(), 0)
            }.testTag("route-$route")
                .graphicsLayer {
                    val radius = corners.value.coerceIn(0.dp, 24.dp)
                    clip = radius > 0.dp
                    if (clip) shape = RoundedCornerShape(radius)
                }
                .drawWithContent {
                    val amount = reveal?.value ?: 1f
                    if (amount > 0f) {
                        if (route.startsWith("settings") || amount < 1f || corners.value > 0.dp || visibility.transition.isRunning) drawRect(surface)
                        drawContent()
                        if (amount < 1f) drawRect(surface, alpha = 1f - amount)
                    }
                }
                .then(if (artworkHeader) Modifier else Modifier.windowInsetsPadding(topInsets)),
                contentAlignment = Alignment.TopCenter) {
                CompositionLocalProvider(LocalPageTop provides topInsets,
                    LocalShortTabMotion provides shortTabMotion, LocalInteractiveRoute provides (interactive && !s.reduced)) {
                    if (origin == null) Pages(visit, s, density.value, inset.value)
                    else PlaybackTheme { palette ->
                        AmbientFlowBackground(palette, s.dark, s.style, s.reduced, stage = true, playing = false,
                            modifier = Modifier.fillMaxSize())
                        SongDetails(s, requireNotNull(origin.song), Modifier.fillMaxSize().windowInsetsPadding(topInsets)
                            .padding(top = 48.dp), load = false, preview = origin)
                    }
                }
            }
        }
    }
    val tabEntries = s.tabStacks.mapValues { (owner, visits) ->
        key(owner) {
            val retained = (visits + s.retainedVisits(owner)).distinct()
            rememberDecoratedNavEntries(backStack = retained,
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()), entryProvider = page).take(visits.size)
        }
    }
    fun pageChange(): ContentTransform {
        if (reduced) return fadeIn(scheme.fastEffectsSpec()) togetherWith fadeOut(scheme.fastEffectsSpec())
        if (!interactive) return EnterTransition.None togetherWith ExitTransition.None
        val motion = s.pageMotion
        return (pageEnter() + slideInHorizontally(tween(210, easing = LinearOutSlowInEasing)) {
            (distance * motion.arriving).roundToInt()
        }) togetherWith (pageExit() + slideOutHorizontally(tween(210, easing = LinearOutSlowInEasing)) {
            (distance * motion.leaving).roundToInt()
        })
    }
    NavDisplay(
        entries = tabEntries.getValue(s.tab),
        sharedTransitionScope = this, onBack = s::pop,
        transitionSpec = { pageChange() },
        popTransitionSpec = { pageChange() },
        predictivePopTransitionSpec = { edge ->
            if (reduced) fadeIn(scheme.fastEffectsSpec()) togetherWith fadeOut(scheme.fastEffectsSpec())
            else {
                val sign = if (edge == NavigationEvent.EDGE_RIGHT) -1 else 1
                (slideInHorizontally(tween(RouteTravelMillis, easing = LinearEasing)) { sign * -it / 7 } +
                    fadeIn(tween(RouteTravelMillis, easing = LinearEasing), initialAlpha = .78f)) togetherWith
                    (scaleOut(tween(RouteTravelMillis, easing = LinearEasing), targetScale = .91f) +
                        slideOutHorizontally(tween(RouteTravelMillis, easing = LinearEasing)) { sign * it } +
                        fadeOut(tween(RouteReleaseMillis, delayMillis = RouteTravelMillis - RouteReleaseMillis, easing = LinearEasing)))
            }
        },
    )
}
