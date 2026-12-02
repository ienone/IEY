@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.*
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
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
    playing: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    maxLines: Int = 1,
) {
    Label(
        name,
        style.copy(fontWeight = if (playing) FontWeight.Bold else FontWeight.Medium),
        color =
            if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
        maxLines = maxLines,
    )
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

enum class Glyph {
    Home,
    History,
    Timer,
    Share,
    Copy,
    Stats,
    Settings,
    Moon,
    Discover,
    Library,
    Storage,
    Keyboard,
    Search,
    Profile,
    Play,
    Pause,
    Next,
    Previous,
    Queue,
    Comment,
    Down,
    Back,
    Close,
    Forward,
    Lyrics,
    Info,
    Cover,
    Volume,
    Muted,
    Menu,
    More,
    Radio,
    Sun,
    Heart,
    Bookmark,
    Together,
    Add,
    Discard,
    Repeat,
    RepeatOne,
    InOrder,
    Sort,
    DragHandle,
    Shuffle,
    Sparkle,
}

enum class ActionTone {
    Tonal,
    Primary,
    Tertiary,
    Surface,
    Ghost,
}

/**
 * Expressive chunky M3E glyphs: bold rounded strokes & solid silhouettes, never skinny wireframes.
 */
@Composable
fun Symbol(
    icon: Glyph,
    modifier: Modifier = Modifier.size(22.dp),
    color: Color = LocalContentColor.current,
    filled: Boolean = true,
) {
    Canvas(modifier) {
        val bold = Stroke(2.45f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val medium = Stroke(2.15f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun poly(vararg pts: Float, fill: Boolean = false, stroke: Stroke = bold) {
            val p = Path()
            p.moveTo(pts[0], pts[1])
            for (i in 2 until pts.size step 2) p.lineTo(pts[i], pts[i + 1])
            if (fill) {
                p.close()
                drawPath(p, color)
            } else drawPath(p, color, style = stroke)
        }
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            when (icon) {
                Glyph.DragHandle -> {
                    for (x in listOf(9f, 15f)) for (y in listOf(6f, 12f, 18f)) drawCircle(color, 1.65f, Offset(x, y))
                }
                Glyph.Together -> {
                    drawCircle(color, 3.2f, Offset(8f, 8f))
                    drawCircle(color, 2.8f, Offset(16.6f, 8.8f))
                    drawArc(color, 182f, 176f, false, Offset(2f, 13f), Size(12f, 10f), style = medium)
                    drawArc(color, 250f, 105f, false, Offset(11f, 13.8f), Size(10.5f, 8.5f), style = medium)
                }
                Glyph.Bookmark -> poly(6f, 3f, 18f, 3f, 18f, 21f, 12f, 17f, 6f, 21f, 6f, 3f, fill = filled)
                Glyph.Add -> {
                    poly(5f, 12f, 19f, 12f, stroke = medium)
                    poly(12f, 5f, 12f, 19f, stroke = medium)
                }
                Glyph.Volume, Glyph.Muted -> {
                    poly(2f, 9f, 6f, 9f, 12f, 4f, 12f, 20f, 6f, 15f, 2f, 15f, fill = true)
                    if (icon == Glyph.Volume) {
                        drawArc(color, -47f, 94f, false, Offset(5f, 5f), Size(13f, 14f), style = medium)
                        drawArc(color, -45f, 90f, false, Offset(2f, 1f), Size(20f, 22f), style = medium)
                    } else {
                        poly(16f, 9f, 22f, 15f, stroke = medium)
                        poly(22f, 9f, 16f, 15f, stroke = medium)
                    }
                }
                Glyph.Discard -> {
                    poly(4f, 6f, 20f, 6f, stroke = medium)
                    poly(9f, 6f, 10f, 3f, 14f, 3f, 15f, 6f, stroke = medium)
                    poly(6f, 7f, 7f, 20f, 17f, 20f, 18f, 7f, stroke = medium)
                    poly(10f, 10f, 10.5f, 16f, stroke = medium)
                    poly(14f, 10f, 13.5f, 16f, stroke = medium)
                }
                Glyph.Home -> {
                    poly(
                        3f,
                        10f,
                        12f,
                        3f,
                        21f,
                        10f,
                        21f,
                        21f,
                        14.5f,
                        21f,
                        14.5f,
                        14f,
                        9.5f,
                        14f,
                        9.5f,
                        21f,
                        3f,
                        21f,
                        3f,
                        10f,
                        fill = filled,
                    )
                }
                Glyph.Timer -> {
                    drawCircle(color, 8.1f, Offset(12f, 14f), style = medium)
                    poly(9.5f, 2f, 14.5f, 2f, stroke = medium)
                    poly(18.3f, 6.7f, 20.3f, 4.7f, stroke = medium)
                    poly(12f, 14f, 15.2f, 10.2f, stroke = medium)
                }
                Glyph.Share -> {
                    poly(6f, 12f, 17.5f, 5f, stroke = medium)
                    poly(6f, 12f, 17.5f, 19f, stroke = medium)
                    drawCircle(color, 3f, Offset(5f, 12f))
                    drawCircle(color, 3f, Offset(18f, 5f))
                    drawCircle(color, 3f, Offset(18f, 19f))
                }
                Glyph.Copy -> {
                    drawRoundRect(color, Offset(8f, 7f), Size(12f, 14f), CornerRadius(2f), style = medium)
                    poly(5f, 16f, 4f, 16f, 4f, 3f, 15f, 3f, stroke = medium)
                }
                Glyph.History -> {
                    drawArc(
                        color,
                        -150f,
                        294f,
                        false,
                        Offset(3f, 3f),
                        Size(18f, 18f),
                        style = medium,
                    )
                    poly(2f, 4f, 2f, 9f, 7f, 9f, stroke = medium)
                    poly(12f, 7f, 12f, 12f, 16f, 14f, stroke = medium)
                }
                Glyph.Stats ->
                    listOf(9f, 17f, 12f).forEachIndexed { i, height ->
                        drawRoundRect(
                            color,
                            Offset(3f + i * 7, 21f - height),
                            Size(4f, height),
                            CornerRadius(2f),
                        )
                    }
                Glyph.Settings -> {
                    drawCircle(color, 6.6f, Offset(12f, 12f), style = bold)
                    drawCircle(color, 2.4f, Offset(12f, 12f), style = medium)
                    repeat(8) {
                        rotate(it * 45f, Offset(12f, 12f)) {
                            poly(12f, 3f, 12f, 5.4f, stroke = bold)
                        }
                    }
                }
                Glyph.Moon -> {
                    val crescent =
                        Path().apply {
                            moveTo(14f, 2.5f)
                            cubicTo(1f, 1f, -2f, 20f, 12f, 21f)
                            quadraticTo(18.5f, 22f, 21.5f, 15.3f)
                            cubicTo(12f, 18.5f, 7f, 8f, 14f, 2.5f)
                            close()
                        }
                    drawPath(crescent, color)
                }
                Glyph.Discover -> {
                    if (filled) {
                        drawCircle(color.copy(alpha = 0.20f), 9.5f, Offset(12f, 12f))
                        drawCircle(color, 9.2f, Offset(12f, 12f), style = bold)
                        poly(16.6f, 7.4f, 14.3f, 14.3f, 7.4f, 16.6f, 9.7f, 9.7f, fill = true)
                    } else {
                        drawCircle(color, 9.2f, Offset(12f, 12f), style = bold)
                        poly(16.2f, 7.8f, 14.1f, 14.1f, 7.8f, 16.2f, 9.9f, 9.9f, fill = true)
                    }
                }
                Glyph.Library -> {
                    drawRoundRect(color, Offset(3.5f, 4.5f), Size(3.6f, 15.5f), CornerRadius(1.8f))
                    drawRoundRect(color, Offset(9.2f, 4.5f), Size(3.6f, 15.5f), CornerRadius(1.8f))
                    rotate(-14f, Offset(17.5f, 12.5f)) {
                        drawRoundRect(
                            color,
                            Offset(15.2f, 4.8f),
                            Size(4.2f, 15.4f),
                            CornerRadius(2.0f),
                        )
                    }
                }
                Glyph.Storage -> {
                    repeat(2) { index ->
                        val y = 4f + index * 9f
                        drawRoundRect(color, Offset(3f, y), Size(18f, 7f), CornerRadius(2.5f), style = bold)
                        drawCircle(color, 1.1f, Offset(17f, y + 3.5f))
                    }
                }
                Glyph.Keyboard -> {
                    drawRoundRect(color, Offset(2f, 5f), Size(20f, 14f), CornerRadius(3f), style = bold)
                    repeat(2) { row ->
                        repeat(4) { column -> drawCircle(color, .95f, Offset(6f + 4f * column, 9f + row * 3f)) }
                    }
                    drawLine(color, Offset(8f, 15.5f), Offset(16f, 15.5f), 1.6f, StrokeCap.Round)
                }
                Glyph.Search -> {
                    if (filled) drawCircle(color.copy(alpha = 0.18f), 6.8f, Offset(10.5f, 10.5f))
                    drawCircle(color, 6.8f, Offset(10.5f, 10.5f), style = Stroke(2.7f))
                    drawLine(
                        color,
                        Offset(15.6f, 15.6f),
                        Offset(20.6f, 20.6f),
                        strokeWidth = 3.1f,
                        cap = StrokeCap.Round,
                    )
                }
                Glyph.Profile -> {
                    drawCircle(color, 4.3f, Offset(12f, 7.4f))
                    drawRoundRect(
                        color,
                        Offset(4.2f, 13.6f),
                        Size(15.6f, 7.2f),
                        CornerRadius(7.2f, 7.2f),
                    )
                }
                Glyph.Play -> {
                    val tri =
                        Path().apply {
                            moveTo(7.2f, 4.6f)
                            lineTo(19.8f, 11.4f)
                            quadraticTo(20.8f, 12f, 19.8f, 12.6f)
                            lineTo(7.2f, 19.4f)
                            quadraticTo(6f, 20f, 6f, 18.6f)
                            lineTo(6f, 5.4f)
                            quadraticTo(6f, 4f, 7.2f, 4.6f)
                            close()
                        }
                    drawPath(tri, color)
                }
                Glyph.Pause -> {
                    drawRoundRect(color, Offset(5.2f, 3.8f), Size(5.2f, 16.4f), CornerRadius(2.6f))
                    drawRoundRect(color, Offset(13.6f, 3.8f), Size(5.2f, 16.4f), CornerRadius(2.6f))
                }
                Glyph.Next -> {
                    poly(4.5f, 5.2f, 15.2f, 12f, 4.5f, 18.8f, fill = true)
                    drawRoundRect(color, Offset(16.8f, 5.2f), Size(3.2f, 13.6f), CornerRadius(1.6f))
                }
                Glyph.Previous -> {
                    poly(19.5f, 5.2f, 8.8f, 12f, 19.5f, 18.8f, fill = true)
                    drawRoundRect(color, Offset(4.0f, 5.2f), Size(3.2f, 13.6f), CornerRadius(1.6f))
                }
                Glyph.Comment -> {
                    poly(4f, 4f, 20f, 4f, 20f, 16f, 11f, 16f, 6f, 20f, 6f, 16f, 4f, 16f, 4f, 4f)
                    poly(8f, 9f, 16f, 9f, stroke = medium)
                }
                Glyph.Queue -> {
                    drawRoundRect(color, Offset(3f, 5f), Size(18f, 2.8f), CornerRadius(1.4f))
                    drawRoundRect(color, Offset(3f, 10.6f), Size(14f, 2.8f), CornerRadius(1.4f))
                    drawRoundRect(color, Offset(3f, 16.2f), Size(10f, 2.8f), CornerRadius(1.4f))
                    drawCircle(color, 2.6f, Offset(18.5f, 17.5f))
                }
                Glyph.Down ->
                    poly(
                        4.5f,
                        8.8f,
                        12f,
                        16.2f,
                        19.5f,
                        8.8f,
                        stroke = Stroke(2.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                Glyph.Forward -> {
                    poly(4f, 12f, 20f, 12f, stroke = medium)
                    poly(14f, 6f, 20f, 12f, 14f, 18f, stroke = medium)
                }
                Glyph.Lyrics -> {
                    poly(3f, 6f, 13f, 6f, stroke = medium)
                    poly(3f, 11f, 10f, 11f, stroke = medium)
                    poly(3f, 16f, 7f, 16f, stroke = medium)
                    poly(17f, 17f, 17f, 7f, 21f, 9f, stroke = medium)
                    drawOval(color, Offset(10.5f, 15f), Size(7.5f, 5.5f))
                }
                Glyph.Cover -> {
                    drawCircle(color, 9f, Offset(12f, 12f), style = medium)
                    drawCircle(color, 2.6f, Offset(12f, 12f), style = medium)
                }
                Glyph.Info -> {
                    drawCircle(color, 9f, Offset(12f, 12f), style = medium)
                    drawCircle(color, 1.25f, Offset(12f, 8f))
                    poly(12f, 12f, 12f, 16f, stroke = medium)
                }
                Glyph.Close -> {
                    poly(6f, 6f, 18f, 18f, stroke = medium)
                    poly(6f, 18f, 18f, 6f, stroke = medium)
                }
                Glyph.Back ->
                    poly(
                        15.2f,
                        4.6f,
                        7.8f,
                        12f,
                        15.2f,
                        19.4f,
                        stroke = Stroke(2.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                Glyph.More -> {
                    for (i in 0..2) drawCircle(color, 1.7f, Offset(5f + 7f * i, 12f))
                }
                Glyph.Menu -> {
                    drawRoundRect(color, Offset(3f, 5.2f), Size(18f, 2.8f), CornerRadius(1.4f))
                    drawRoundRect(color, Offset(3f, 10.6f), Size(13f, 2.8f), CornerRadius(1.4f))
                    drawRoundRect(color, Offset(3f, 16f), Size(16f, 2.8f), CornerRadius(1.4f))
                }
                Glyph.Radio -> {
                    for (r in listOf(5.4f, 9.2f)) {
                        drawArc(
                            color,
                            -46f,
                            92f,
                            false,
                            Offset(12 - r, 12 - r),
                            Size(2 * r, 2 * r),
                            style = medium,
                        )
                        drawArc(
                            color,
                            134f,
                            92f,
                            false,
                            Offset(12 - r, 12 - r),
                            Size(2 * r, 2 * r),
                            style = medium,
                        )
                    }
                    drawCircle(color, 2.8f, Offset(12f, 12f))
                }
                Glyph.Sun -> {
                    drawCircle(color, 4.8f, Offset(12f, 12f))
                    repeat(8) {
                        rotate(it * 45f, Offset(12f, 12f)) {
                            drawRoundRect(
                                color,
                                Offset(10.8f, 1.8f),
                                Size(2.4f, 3.6f),
                                CornerRadius(1.2f),
                            )
                        }
                    }
                }
                Glyph.Heart -> {
                    val heart =
                        Path().apply {
                            moveTo(12f, 20.4f)
                            cubicTo(-4.5f, 9.4f, 5.2f, -0.8f, 12f, 7.2f)
                            cubicTo(18.8f, -0.8f, 28.5f, 9.4f, 12f, 20.4f)
                            close()
                        }
                    if (filled) drawPath(heart, color) else drawPath(heart, color, style = bold)
                }
                Glyph.Sort -> {
                    poly(3f, 6f, 21f, 6f, stroke = medium)
                    poly(3f, 12f, 15f, 12f, stroke = medium)
                    poly(3f, 18f, 9f, 18f, stroke = medium)
                }
                Glyph.InOrder -> {
                    poly(3f, 6f, 19f, 6f, stroke = medium)
                    poly(3f, 12f, 15f, 12f, stroke = medium)
                    poly(3f, 18f, 19f, 18f, stroke = medium)
                    poly(17f, 14.5f, 20.5f, 18f, 17f, 21.5f, stroke = medium)
                }
                Glyph.Repeat, Glyph.RepeatOne -> {
                    poly(4f, 11f, 4f, 8f, 6f, 6f, 19f, 6f, stroke = medium)
                    poly(16f, 3f, 19.5f, 6f, 16f, 9f, stroke = medium)
                    poly(20f, 13f, 20f, 16f, 18f, 18f, 5f, 18f, stroke = medium)
                    poly(8f, 15f, 4.5f, 18f, 8f, 21f, stroke = medium)
                    if (icon == Glyph.RepeatOne) poly(10.5f, 11f, 12.5f, 9.5f, 12.5f, 14.5f, stroke = medium)
                }
                Glyph.Shuffle -> {
                    poly(3.5f, 7.5f, 9f, 7.5f, 15.5f, 16.5f, 20f, 16.5f, stroke = bold)
                    poly(3.5f, 16.5f, 9f, 16.5f, 15.5f, 7.5f, 20f, 7.5f, stroke = bold)
                    poly(17.5f, 5f, 20.5f, 7.5f, 17.5f, 10f, stroke = bold)
                    poly(17.5f, 14f, 20.5f, 16.5f, 17.5f, 19f, stroke = bold)
                }
                Glyph.Sparkle -> {
                    val star =
                        Path().apply {
                            moveTo(12f, 2f)
                            quadraticTo(13.2f, 10.8f, 22f, 12f)
                            quadraticTo(13.2f, 13.2f, 12f, 22f)
                            quadraticTo(10.8f, 13.2f, 2f, 12f)
                            quadraticTo(10.8f, 10.8f, 12f, 2f)
                            close()
                        }
                    drawPath(star, color)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ControlHint(label: String, content: @Composable () -> Unit) {
    HoverHint(label) { sharedVisible ->
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { if (!sharedVisible) PlainTooltip { Text(label) } },
            state = rememberTooltipState(),
            content = content,
        )
    }
}

/** Tactile M3E color-blocked icon button with expressive shape & tonal contrast. */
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
    val animBg by animateColorAsState(bg, MaterialTheme.motionScheme.fastEffectsSpec())
    val animFg by animateColorAsState(contentColor ?: fg, MaterialTheme.motionScheme.fastEffectsSpec())
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val hovered by interactions.collectIsHoveredAsState()
    val scale = animateFloatAsState(if (pressed) .91f else 1f, MaterialTheme.motionScheme.fastSpatialSpec())
    val corner = animateFloatAsState(if (pressed) .23f else if (hovered) .34f else .5f,
        MaterialTheme.motionScheme.fastSpatialSpec())
    ControlHint(name) {
        Box(
            modifier.size(size)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = click)
                .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
                .clip(if (shape === CircleShape) androidx.compose.foundation.shape.RoundedCornerShape(size * corner.value) else shape)
                .background(animBg)
                .indication(interactions, LocalIndication.current)
                .then(if (hovered || pressed) Modifier.background(fg.copy(alpha = if (pressed) .12f else .08f)) else Modifier)
                .semantics { contentDescription = name },
            contentAlignment = Alignment.Center,
        ) {
            Symbol(icon, Modifier.size(iconSize), animFg)
        }
    }
}

@Composable
internal fun IeyMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    androidx.compose.material3.DropdownMenu(expanded, onDismissRequest, modifier = modifier, shape = shape,
        containerColor = colors.surfaceContainerHighest, tonalElevation = 0.dp, shadowElevation = 8.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outline), content = content)
}
