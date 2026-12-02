@file:OptIn(
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package studio.iey.navigation

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateDp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
import studio.iey.feature.Pages
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

internal enum class PageMotion(val arriving: Float, val leaving: Float) {
    Open(1f, -.33f), Back(-.33f, 1f), NextTab(.5f, -.17f), PreviousTab(-.5f, .17f),
}

@Composable
internal fun SharedTransitionScope.PageNavigation(s: PlayerState, density: State<IeyDensityTokens>, inset: State<Dp>) {
    val reduced = s.reduced
    val scheme = MaterialTheme.motionScheme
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
            val corners = visibility.transition.animateDp(
                transitionSpec = { motion.defaultSpatialSpec() }, label = "详情圆角",
            ) { if (it == EnterExitState.Visible || s.reduced) 0.dp else 24.dp }
            val shift = visibility.transition.animateFloat(transitionSpec = { motion.fastSpatialSpec() }, label = "页面位移") {
                when (it) {
                    EnterExitState.Visible -> 0f
                    EnterExitState.PreEnter -> s.pageMotion.arriving
                    EnterExitState.PostExit -> s.pageMotion.leaving
                }
            }
            Box(Modifier.fillMaxSize().behindPanel(s.currentVisit != visit).offset {
                IntOffset(if (s.reduced) 0 else (distance * shift.value).roundToInt(), 0)
            }.testTag("route-$route")
                .graphicsLayer {
                    val radius = corners.value.coerceIn(0.dp, 24.dp)
                    clip = radius > 0.dp
                    if (clip) shape = RoundedCornerShape(radius)
                }
                .drawBehind {
                    val tint = (corners.value / 24.dp).coerceIn(0f, 1f) * .36f
                    if (tint > 0f) drawRect(surface.copy(alpha = tint))
                }, contentAlignment = Alignment.TopCenter) {
                Pages(visit, s, density.value, inset.value)
            }
        }
    }
    val tabEntries = s.tabStacks.mapValues { (owner, visits) ->
        key(owner) {
            rememberDecoratedNavEntries(backStack = visits,
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()), entryProvider = page)
        }
    }
    NavDisplay(
        entries = tabEntries.getValue(s.tab),
        sharedTransitionScope = this, onBack = s::pop,
        transitionSpec = { routeFade(scheme, reduced) },
        popTransitionSpec = { routeFade(scheme, reduced) },
        predictivePopTransitionSpec = { edge ->
            if (reduced) fadeIn(scheme.fastEffectsSpec()) togetherWith fadeOut(scheme.fastEffectsSpec())
            else {
                val sign = if (edge == NavigationEvent.EDGE_RIGHT) -1 else 1
                (slideInHorizontally(scheme.defaultSpatialSpec()) { sign * -it / 7 } +
                    fadeIn(scheme.defaultEffectsSpec(), initialAlpha = .68f)) togetherWith
                    (scaleOut(scheme.defaultSpatialSpec(), targetScale = .94f) +
                        slideOutHorizontally(scheme.defaultSpatialSpec()) { sign * it / 4 })
            }
        },
    )
}

private fun routeFade(motion: MotionScheme, reduced: Boolean): ContentTransform {
    if (reduced) return fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
    // Stagger opacity so the departing text clears before the next page becomes readable.
    return fadeIn(tween(145, delayMillis = 65, easing = LinearOutSlowInEasing)) togetherWith
        fadeOut(tween(80, easing = FastOutLinearInEasing))
}
