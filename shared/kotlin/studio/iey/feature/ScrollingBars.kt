package studio.iey.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyDensityTokens

internal fun Float.ease(): Float = coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

internal val LazyListState.headerProgress: Float
    get() {
        if (firstVisibleItemIndex > 0) return 1f
        val height = layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: return 0f
        return (firstVisibleItemScrollOffset / height.coerceAtLeast(1).toFloat()).ease()
    }

internal fun Modifier.arrive(progress: Float) = graphicsLayer {
    alpha = progress
    translationY = (1f - progress) * 10.dp.toPx()
}

// Both slots stay measured. Move one copy outside the lazy viewport so the image
// can cross its clipping edge, including when reversing a partially completed drag.
internal class DockedImage(private val list: LazyListState, private val fixed: Boolean = false) {
    private var source by mutableStateOf(Rect.Zero)
    private var target by mutableStateOf(Rect.Zero)
    val progress by derivedStateOf {
        when {
            fixed -> list.headerProgress
            list.firstVisibleItemIndex > 0 -> 1f
            !list.canScrollBackward || source.isEmpty || target.isEmpty -> 0f
            else -> ((target.bottom + target.width * .35f - source.top) / source.height).coerceIn(0f, 1f)
        }
    }

    @Composable
    fun titleInset(): Dp = with(LocalDensity.current) {
        if (fixed) return@with 0.dp
        ((source.right - target.right).coerceAtLeast(0f) * (1f - progress)).toDp()
    }

    fun origin(modifier: Modifier) = modifier.onGloballyPositioned {
        source = Rect(it.positionInRoot(), it.size.toSize())
    }.graphicsLayer { alpha = if (!fixed && progress > 0f) 0f else 1f }

    @Composable
    fun Slot(image: @Composable (Modifier) -> Unit) {
        Box(Modifier.size(34.dp).onGloballyPositioned {
            target = Rect(it.positionInRoot(), it.size.toSize())
        }) {
            if (fixed && progress > 0f) {
                // Keep moving artwork out of the playlist filter field.
                image(Modifier.size(34.dp).graphicsLayer { alpha = progress }.testTag("docked-image"))
            } else if (progress > 0f && !target.isEmpty) {
                val side = with(LocalDensity.current) { source.width.coerceAtLeast(target.width).toDp() }
                image(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(side).graphicsLayer {
                    val p = progress
                    transformOrigin = TransformOrigin(0f, 0f)
                    val scale = 1f + (target.width / size.width - 1f) * p
                    scaleX = scale
                    scaleY = scale
                    translationX = (source.left - target.left) * (1f - p)
                    // Interpolate from the crossing point, not the still-scrolling source.
                    translationY = target.width * 1.35f * (1f - p)
                }.testTag("docked-image"))
            }
        }
    }
}

internal val LocalDock = staticCompositionLocalOf<DockedImage> { error("Missing detail header") }

@Composable
internal fun CollectionFrame(s: PlayerState, tokens: IeyDensityTokens, list: LazyListState, sleeve: Sleeve?, title: String,
    subtitle: String = "", filtering: Boolean = false,
    filterBar: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.(Float) -> Unit = {}, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dock = remember(list, filtering) { DockedImage(list, fixed = filtering) }
    val p = dock.progress
    val joined = LocalMobileUi.current && !LocalSpaciousWindow.current
    val tint = lerp(cs.surfaceContainer, cs.secondaryContainer, .48f)
    val bar = if (filtering && filterBar != null) 68.dp else 56.dp
    val insets = pageTopInsets()
    val gradient = remember(cs, joined) { if (joined) collectionBrush(cs) else null }
    // The list below the toolbar paints its own opaque surface. Include the
    // status bar in the gradient, without shading the entire list underneath.
    Box(Modifier.fillMaxSize().drawBehind {
        val strip = Size(size.width, (insets.getTop(this) + bar.toPx()).coerceAtMost(size.height))
        if (gradient != null) drawRect(gradient, size = strip) else drawRect(cs.surface, size = strip)
        if (p > 0f) drawRect(tint, size = strip, alpha = p)
    }.windowInsetsPadding(insets)) {
        CompositionLocalProvider(LocalDock provides dock) {
            Box(Modifier.fillMaxSize().padding(top = bar).background(cs.surface)) { content() }
        }
        val insetContent = !joined
        Row(Modifier.align(Alignment.TopCenter).widthIn(max = tokens.maxContent).fillMaxWidth().height(bar)
            .padding(horizontal = if (insetContent) tokens.gutter else 8.dp).testTag("collection-toolbar"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (filtering && filterBar != null) {
                filterBar()
                return@Row
            }
            DetailBack(s)
            dock.Slot { modifier -> if (sleeve != null) Artwork(sleeve, modifier, radius = 18.dp,
                decodePixels = 640, sampleFallback = false) }
            val reveal = ((p - .22f) / .68f).ease()
            if (reveal == 0f) Spacer(Modifier.weight(1f))
            else Column(Modifier.weight(1f).padding(start = dock.titleInset()).arrive(reveal)) {
                MarqueeGroup {
                    MovingLabel(title, MaterialTheme.typography.titleMedium, enabled = !list.isScrollInProgress)
                    if (subtitle.isNotBlank() && LocalDensity.current.fontScale <= 1.15f)
                        MovingLabel(subtitle, MaterialTheme.typography.bodySmall, muted = true, enabled = !list.isScrollInProgress)
                }
            }
            actions(p)
        }
    }
}

@Composable
internal fun scrollColor(progress: Float): Color {
    val cs = MaterialTheme.colorScheme
    return lerp(cs.surfaceContainer, cs.secondaryContainer, .25f).copy(alpha = progress)
}

internal val LocalPageWidth = compositionLocalOf { 0.dp }
internal val LocalPageTop = staticCompositionLocalOf<WindowInsets?> { null }

@Composable
internal fun pageTopInsets() = LocalPageTop.current ?: WindowInsets.safeDrawing.only(WindowInsetsSides.Top)

@Composable
internal fun Modifier.topBarBackground(color: Color, fullWidth: Boolean = true): Modifier {
    // The centered content column can be narrower than the route. Split settings
    // panes scroll independently and must keep their backgrounds inside each pane.
    val width = if (fullWidth) LocalPageWidth.current else 0.dp
    val top = pageTopInsets().asPaddingValues().calculateTopPadding()
    return drawBehind {
        val extra = ((width.toPx() - size.width) / 2f).coerceAtLeast(0f)
        val above = top.toPx()
        drawRect(color, Offset(-extra, -above), Size(size.width + 2 * extra, size.height + above))
    }
}
