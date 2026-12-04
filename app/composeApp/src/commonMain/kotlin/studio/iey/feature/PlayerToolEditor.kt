package studio.iey.feature

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import studio.iey.navigation.PlayerState
import studio.iey.theme.PlayerTool

private val PlayerTool.glyph get() = when (this) {
    PlayerTool.Favorite -> Glyph.Heart
    PlayerTool.Lyrics -> Glyph.Lyrics
    PlayerTool.Queue -> Glyph.Queue
    PlayerTool.Comments -> Glyph.Comment
    PlayerTool.Info -> Glyph.Quality
    PlayerTool.Timer -> Glyph.Timer
    PlayerTool.Volume -> Glyph.Volume
    PlayerTool.Together -> Glyph.Together
    PlayerTool.Settings -> Glyph.Settings
}

private val PlayerTool.caption get() = when (this) {
    PlayerTool.Lyrics -> "歌词"
    PlayerTool.Queue -> "队列"
    PlayerTool.Comments -> "评论"
    PlayerTool.Info -> "音质"
    PlayerTool.Timer -> "定时"
    PlayerTool.Settings -> "显示设置"
    else -> label
}

@Composable
internal fun PlayerToolEditor(s: PlayerState, close: () -> Unit) {
    val mobile = LocalMobileUi.current
    val defaults = PlayerTool.defaults.filterNot { mobile && it == PlayerTool.Lyrics }
    var draft by remember(s) { mutableStateOf(s.playerTools.filterNot { mobile && it == PlayerTool.Lyrics }) }
    var minimal by remember(s) { mutableStateOf(!s.showPlayerTools) }
    val (shown, hidden) = (draft + PlayerTool.entries).distinct()
        .filterNot { (mobile && it == PlayerTool.Lyrics) || (it == PlayerTool.Together && s.together == null) }
        .partition { it in draft }
    val cs = MaterialTheme.colorScheme
    DetailOptions("编辑快捷按钮", "确认", close, confirm = {
        s.playerTools = draft
        s.showPlayerTools = !minimal
        close()
    }) {
        ListItem(modifier = Modifier.toggleable(minimal, role = Role.Switch) { minimal = it },
            headlineContent = { Text("极简模式") }, trailingContent = {
            Switch(checked = minimal, onCheckedChange = null)
        }, colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("拖动按钮可添加、移除或排序", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant)
            TextButton(onClick = { draft = defaults; minimal = false }, enabled = draft != defaults || minimal) {
                Text("恢复默认")
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val density = LocalDensity.current
            val columns = (maxWidth / maxOf(68.dp, with(density) { 54.sp.toDp() })).toInt().coerceIn(1, 5)
            val cell = maxWidth / columns
            val height = maxOf(80.dp, 58.dp + with(density) { 20.sp.toDp() })
            val heading = maxOf(36.dp, with(density) { 26.sp.toDp() })
            fun rows(count: Int) = maxOf(1, (count + columns - 1) / columns)
            val lower = heading + height * rows(shown.size) + 12.dp
            val total = lower + heading + height * rows(hidden.size)
            val w = with(density) { cell.toPx() }
            val h = with(density) { height.toPx() }
            val title = with(density) { heading.toPx() }
            val split = with(density) { lower.toPx() }
            val bottom = with(density) { total.toPx() }
            var tool by remember(shown, hidden, w, h) { mutableStateOf<PlayerTool?>(null) }
            var point by remember { mutableStateOf(Offset.Zero) }
            fun inside(p: Offset) = p.x >= 0 && p.x < columns * w && p.y >= 0 && p.y < bottom
            fun slot(p: Offset, top: Float): Int =
                ((p.y - top - title) / h).toInt().coerceAtLeast(0) * columns + (p.x / w).toInt()
            fun destination(p: Offset, item: PlayerTool): Int {
                val from = shown.indexOf(item)
                val index = slot(p, 0f)
                val after = from < 0 && p.x % w > w / 2
                return (index + if (after) 1 else 0).coerceIn(0, (shown - item).size)
            }
            fun move(item: PlayerTool, index: Int?) {
                val order = (shown - item).toMutableList()
                if (index != null) order.add(index, item)
                // Preserve temporarily unavailable actions, such as Together.
                val next = order.iterator()
                draft = buildList {
                    for (old in draft) {
                        if (old !in shown) add(old) else if (next.hasNext()) add(next.next())
                    }
                    addAll(next.asSequence())
                }
            }
            val drag = Modifier.pointerInput(shown, hidden, w, h, title) {
                detectDragGestures(orientationLock = null, shouldAwaitTouchSlop = { true },
                    onDragStart = { down, _, _ ->
                        val p = down.position
                        val top = if (p.y < split) 0f else split
                        point = p
                        tool = if (inside(p) && p.y >= top + title)
                            (if (top == 0f) shown else hidden).getOrNull(slot(p, top)) else null
                    },
                    onDragCancel = { tool = null },
                    onDragEnd = { up ->
                        val item = tool
                        tool = null
                        if (item != null && inside(up.position)) {
                            if (up.position.y < split) move(item, destination(up.position, item))
                            else if (item in shown) move(item, null)
                        }
                    },
                ) { change, _ ->
                    if (tool != null) {
                        change.consume()
                        point = change.position
                    }
                }
            }
            val active = tool
            val over = active != null && inside(point)
            Box(Modifier.fillMaxWidth().height(total).then(drag)) {
                for (pinned in listOf(true, false)) {
                    val tools = if (pinned) shown else hidden
                    val top = if (pinned) 0.dp else lower
                    val target = over && (point.y < split) == pinned
                    val tint = if (target) cs.primary.copy(alpha = .14f) else cs.surfaceContainerLow
                    Box(Modifier.offset(y = top).fillMaxWidth().height(heading + height * rows(tools.size))
                        .background(tint, RoundedCornerShape(18.dp))) {
                        Text(if (pinned) "快捷栏" else "更多", Modifier.padding(start = 14.dp, top = 10.dp),
                            style = MaterialTheme.typography.titleSmall, color = if (target) cs.primary else cs.onSurfaceVariant)
                        if (tools.isEmpty()) Text("拖到这里", Modifier.align(Alignment.Center).padding(top = heading),
                            color = cs.onSurfaceVariant)
                        val preview = if (target && pinned && active in shown) {
                            val moving = requireNotNull(active)
                            (shown - moving).toMutableList().apply { add(destination(point, moving), moving) }
                        } else tools
                        tools.forEachIndexed { i, item -> key(item) {
                            val label = if (pinned) "将${item.label}移到更多" else "添加${item.label}到工具栏"
                            fun toggle() = move(item, if (pinned) null else shown.size)
                            val actions = listOf(-1, 1).filter { pinned && i + it in tools.indices }.map { step ->
                                CustomAccessibilityAction(if (step < 0) "前移" else "后移") { move(item, i + step); true }
                            }
                            val slot = preview.indexOf(item)
                            val goal = with(density) {
                                IntOffset((cell * (slot % columns)).roundToPx(), (heading + height * (slot / columns)).roundToPx())
                            }
                            val position by animateIntOffsetAsState(goal, MaterialTheme.motionScheme.fastSpatialSpec())
                            ToolTile(item, pinned, Modifier.offset { if (s.reduced) goal else position }
                                .size(cell, height).graphicsLayer { alpha = if (active == item) .25f else 1f }
                                .semantics {
                                    contentDescription = label
                                    customActions = actions
                                    role = Role.Button
                                    onClick(label) { toggle(); true }
                                }.onKeyEvent {
                                    if (it.key != Key.Enter && it.key != Key.Spacebar) false
                                    else { if (it.type == KeyEventType.KeyUp) toggle(); true }
                                }.focusable())
                        } }
                        if (target && pinned && active !in shown && tools.isNotEmpty()) {
                            val index = destination(point, active)
                            val after = index == tools.size
                            val anchor = index.coerceAtMost(tools.lastIndex)
                            val x = cell * (anchor % columns + if (after) 1 else 0)
                            Spacer(Modifier.offset((x - 2.dp).coerceAtLeast(0.dp), heading + height * (anchor / columns) + 10.dp)
                                .size(3.dp, height - 20.dp).background(cs.primary, CircleShape))
                        }
                    }
                }
                if (active != null) ToolTile(active, true, Modifier.offset { (point - Offset(w / 2, h / 2)).round() }
                    .size(cell, height).clip(RoundedCornerShape(18.dp)).background(cs.surfaceContainerHighest)
                    .clearAndSetSemantics {})
            }
        }
    }
}

@Composable
private fun ToolTile(tool: PlayerTool, pinned: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(50.dp)) {
            Box(Modifier.align(Alignment.Center).size(44.dp)
                .background(if (pinned) cs.primaryContainer else cs.surfaceContainerHigh, CircleShape),
                contentAlignment = Alignment.Center) {
                Symbol(tool.glyph, Modifier.size(24.dp), if (pinned) cs.onPrimaryContainer else cs.onSurface,
                    filled = tool != PlayerTool.Favorite)
            }
        }
        Text(tool.caption, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}
