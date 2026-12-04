@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import studio.iey.theme.playbackScheme
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import studio.iey.data.TrackSummary
import studio.iey.data.artist
import studio.iey.data.timestamp

@Composable
fun Label(
    value: String,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    muted: Boolean = false,
    color: Color? = null,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    Text(
        value,
        modifier,
        style = style,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        color =
            color
                ?: if (muted) MaterialTheme.colorScheme.onSurfaceVariant
                else LocalContentColor.current,
    )
}

@Composable
internal fun TrackTitle(
    name: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    maxLines: Int = 1,
) {
    Label(
        name,
        style.copy(fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium),
        color =
            if (highlighted) playbackScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
        maxLines = maxLines,
    )
}

@Composable
internal fun SongCaption(song: TrackSummary, modifier: Modifier = Modifier, highlighted: Boolean? = null,
    style: TextStyle = MaterialTheme.typography.titleSmall, maxLines: Int = 1) {
    Column(modifier) {
        if (highlighted == null) Label(song.name, style, maxLines = maxLines)
        else TrackTitle(song.name, highlighted, style = style, maxLines = maxLines)
        Label(song.artist, MaterialTheme.typography.bodySmall, muted = true)
    }
}

@Composable
internal fun TimeLabel(seconds: Int, modifier: Modifier = Modifier) {
    Text(
        timestamp(seconds),
        modifier,
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
        textAlign = TextAlign.End,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

enum class ActionTone {
    Tonal,
    Primary,
    Tertiary,
    Surface,
    Ghost,
}

@Composable
fun Symbol(icon: Glyph, modifier: Modifier = Modifier.size(22.dp),
    color: Color = LocalContentColor.current, filled: Boolean = true) {
    Icon(icon.vector(filled), contentDescription = null, modifier = modifier, tint = color)
}

@Composable
fun Action(
    icon: Glyph,
    name: String,
    click: () -> Unit,
    tone: ActionTone = ActionTone.Tonal,
    size: Dp = 44.dp,
    shape: Shape = CircleShape,
    iconSize: Dp = size * .48f,
    contentColor: Color? = null,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    interaction: androidx.compose.foundation.interaction.MutableInteractionSource? = null,
) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg) =
        when (tone) {
            ActionTone.Tonal -> cs.secondaryContainer.copy(alpha = 0.88f) to cs.onSecondaryContainer
            ActionTone.Primary -> cs.primaryContainer to cs.onPrimaryContainer
            ActionTone.Tertiary -> cs.tertiaryContainer to cs.onTertiaryContainer
            ActionTone.Surface -> cs.surfaceContainerHighest.copy(alpha = 0.84f) to cs.onSurface
            ActionTone.Ghost -> Color.Transparent to cs.onSurface
        }
    ControlHint(name) {
        val target = modifier.size(size).semantics { contentDescription = name }
        if (tone == ActionTone.Ghost && shape == CircleShape) {
            QuietIconButton(click, target, interaction) {
                Symbol(icon, Modifier.size(iconSize), contentColor ?: fg, filled)
            }
        } else IconButton(onClick = click, interactionSource = interaction, modifier = target,
            shapes = IconButtonDefaults.shapes(shape = shape),
            colors = IconButtonDefaults.iconButtonColors(containerColor = bg, contentColor = fg)) {
            Symbol(icon, Modifier.size(iconSize), filled = filled)
        }
    }
}

// Text links and compact actions keep a full target even when the label is short.
@Composable
internal fun InlineAction(
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    inset: Dp = 0.dp,
    interactions: MutableInteractionSource = remember { MutableInteractionSource() },
    content: @Composable RowScope.() -> Unit,
) {
    val target = if (onClick == null) Modifier else Modifier.clickable(
        interactionSource = interactions, indication = null, role = Role.Button,
        onClickLabel = actionLabel, onClick = onClick)
    Box(modifier.then(target).heightIn(min = 48.dp).padding(horizontal = inset),
        contentAlignment = Alignment.CenterStart) {
        Row(Modifier.clip(CircleShape).indication(interactions, ripple(bounded = false))
            .heightIn(min = 32.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

// Clip only the state layer. Native controls keep their full pointer, keyboard and
// accessibility bounds, and the ripple origin stays in the original coordinates.
private object MenuFeedbackShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        with(density) {
            val x = 6.dp.toPx().coerceAtMost(size.width / 2)
            val y = 2.dp.toPx().coerceAtMost(size.height / 2)
            Outline.Rounded(RoundRect(x, y, size.width - x, size.height - y, CornerRadius(12.dp.toPx())))
        }
}

@Composable
internal fun IeyMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    contentPadding: PaddingValues = MenuDefaults.DropdownMenuItemContentPadding,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(propagateMinConstraints = true) {
        CompositionLocalProvider(LocalRippleConfiguration provides null) {
            DropdownMenuItem(text = text, onClick = onClick, modifier = modifier,
                leadingIcon = leadingIcon, trailingIcon = trailingIcon, enabled = enabled,
                contentPadding = contentPadding, interactionSource = interactions)
        }
        if (enabled) Spacer(Modifier.matchParentSize().clip(MenuFeedbackShape).indication(interactions, ripple()))
    }
}

@Composable
internal fun QuietIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    interaction: MutableInteractionSource? = null,
    selectedColor: Color = Color.Transparent,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val source = interaction ?: remember { MutableInteractionSource() }
    val config = LocalRippleConfiguration.current
    CompositionLocalProvider(LocalRippleConfiguration provides null) {
        IconButton(onClick = onClick, modifier = modifier, interactionSource = source, enabled = enabled,
            shape = RectangleShape) {
            CompositionLocalProvider(LocalRippleConfiguration provides config) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(selectedColor)
                    .indication(source, ripple(bounded = false)), contentAlignment = Alignment.Center) { content() }
            }
        }
    }
}

@Composable
internal fun IeyMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    androidx.compose.material3.DropdownMenu(expanded, onDismissRequest, modifier = modifier, shape = shape, scrollState = scroll,
        containerColor = colors.surfaceContainerHighest, tonalElevation = 0.dp, shadowElevation = 8.dp,
        content = content)
}

internal val LocalMobileUi = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
internal fun DetailOptions(title: String, done: String, close: () -> Unit, content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    if (LocalMobileUi.current) {
        val maxHeight = androidx.compose.ui.platform.LocalWindowInfo.current.containerDpSize.height * .76f
        val paper = MaterialTheme.colorScheme.surfaceContainerLow
        ModalBottomSheet(onDismissRequest = close, containerColor = paper,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().heightIn(max = maxHeight)
                .padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = close) { Text(done) }
                }
                Column(Modifier.weight(1f, fill = false).drawWithContent {
                    drawContent()
                    if (scroll.canScrollForward) {
                        val fade = 24.dp.toPx().coerceAtMost(size.height)
                        if (fade > 0f) drawRect(Brush.verticalGradient(
                            listOf(paper.copy(alpha = 0f), paper), startY = size.height - fade))
                    }
                }.verticalScroll(scroll)) { content() }
            }
        }
    } else {
        // DropdownMenu requests intrinsic sizes, which adaptive settings and previews cannot provide.
        val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerDpSize
        Popup(popupPositionProvider = DetailPosition, onDismissRequest = close,
            properties = PopupProperties(focusable = true)) {
            Surface(Modifier.padding(8.dp).width(400.dp).heightIn(max = (window.height - 32.dp).coerceAtLeast(1.dp)),
                shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 8.dp) {
                Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = close) { Text(done) }
                    }
                    Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) { content() }
                }
            }
        }
    }
}

private object DetailPosition : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width else anchorBounds.left
        val below = windowSize.height - anchorBounds.bottom
        val y = if (below >= popupContentSize.height || below >= anchorBounds.top) anchorBounds.bottom
            else anchorBounds.top - popupContentSize.height
        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}

@Composable
internal fun ConnectedButtonGroup(labels: List<String>, selected: Int, modifier: Modifier = Modifier.fillMaxWidth(),
    tag: String? = null, enabled: Boolean = true, select: (Int) -> Unit) {
    BoxWithConstraints(modifier) {
        val available = maxWidth
        Row(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = available)
            .width(IntrinsicSize.Max).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            labels.forEachIndexed { index, name ->
                val shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }
                ToggleButton(checked = index == selected, enabled = enabled, onCheckedChange = { if (index != selected) select(index) },
                    shapes = shapes, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).semantics { this.selected = index == selected; role = Role.RadioButton }
                        .then(if (tag != null) Modifier.testTag("$tag-$index") else Modifier)) {
                    Text(name, maxLines = 1)
                }
            }
        }
    }
}

// The caller supplies an immutable snapshot. Lazy lists only need the rows they display.
internal fun <T> List<T>.gridRows(columns: Int): List<List<T>> = object : AbstractList<List<T>>() {
    init { require(columns > 0) }
    override val size = if (this@gridRows.isEmpty()) 0 else this@gridRows.lastIndex / columns + 1
    override fun get(index: Int): List<T> {
        if (index !in indices) throw IndexOutOfBoundsException(index.toString())
        val start = index * columns
        return this@gridRows.subList(start, if (index == lastIndex) this@gridRows.size else start + columns)
    }
}

@Composable
internal fun <T> TileRow(row: List<T>, columns: Int, gap: Dp, modifier: Modifier = Modifier,
    tile: @Composable (Int, T, Modifier) -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
        row.forEachIndexed { index, item -> tile(index, item, Modifier.weight(1f)) }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }
}
