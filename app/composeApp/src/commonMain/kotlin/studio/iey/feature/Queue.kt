@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import studio.iey.data.artist
import studio.iey.data.isDeviceSong
import studio.iey.data.PlaybackMode
import studio.iey.data.TrackSummary
import studio.iey.data.seconds
import studio.iey.navigation.PlayerState
import studio.iey.navigation.QueueRow

@Composable
internal fun QueuePanel(s: PlayerState, compact: Boolean, modifier: Modifier, togglePin: (() -> Unit)? = null, pinned: Boolean = false, wide: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val close = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(pinned) { if (!pinned && input.inputMode == InputMode.Keyboard) close.requestFocus() }
    val song = s.track
    // A reorder changes the list, but not the heading or the player controls.
    val count by remember(s) { derivedStateOf(structuralEqualityPolicy()) { s.pendingRows.size } }
    val editable = !s.fmActive && count > 0
    var editing by rememberSaveable(editable, s.queueSource) { mutableStateOf(false) }
    var searching by rememberSaveable(s.queueSource) { mutableStateOf(false) }
    val inputFilter = rememberListFilter(searching)
    val needle = inputFilter.value.text.trim()
    val searched = if (needle.isEmpty()) null else s.pendingRows
    val matches = searched?.let { rows ->
        remember(rows, needle) { rows.indices.filter { rows[it].song.matchesQuery(needle) } }
    }
    var saving by remember { mutableStateOf<List<ULong>?>(null) }
    saving?.let { CopyTracksDialog(s, it) { saving = null } }
    var clearing by remember { mutableStateOf(false) }
    if (clearing && editable) AlertDialog(onDismissRequest = { clearing = false },
        title = { Text("清空待播歌曲？") }, text = { Text("当前歌曲会继续播放。") },
        confirmButton = { TextButton(onClick = { s.clearUpcoming(); clearing = false; searching = false }) { Text("清空") } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text("取消") } })
    val unfiltered = rememberLazyListState()
    val list = if (searching) rememberLazyListState() else unfiltered
    var showQueueStart by remember { mutableStateOf(false) }
    // Scroll after the reordered items are committed, so the old first key
    // cannot anchor the viewport below the newly promoted song.
    LaunchedEffect(showQueueStart) {
        if (showQueueStart) {
            list.scrollToItem(0)
            showQueueStart = false
        }
    }
    val wheelAxis = remember(list) { QueueWheelAxis() }
    val sorting = remember(editing, s.queueSource, list) { QueueDrag(list, s) }
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    val speed = with(LocalDensity.current) { 680.dp.toPx() }
    val atEdge by remember(sorting, edge) { derivedStateOf { sorting.edgeSpeed(edge) != 0f } }
    LaunchedEffect(sorting, atEdge, speed) { if (atEdge) sorting.scrollAtEdge(edge, speed) }
    val rebound = remember { Animatable(0f) }
    var drag by remember { mutableStateOf<Float?>(null) }
    val threshold = with(LocalDensity.current) { 80.dp.toPx() }
    val settle = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(sorting, sorting.settling) { sorting.settle(if (s.reduced) snap() else settle) }
    val handle = if (!compact) Modifier else Modifier.draggable(
        state = rememberDraggableState { dy -> drag = ((drag ?: rebound.value) + dy).coerceAtLeast(0f) },
        orientation = Orientation.Vertical,
        onDragStarted = { rebound.stop(); drag = rebound.value },
        onDragStopped = { velocity ->
            val offset = drag ?: rebound.value
            rebound.snapTo(offset)
            drag = null
            if (velocity > threshold * 8 || (offset > threshold && velocity > -threshold * 4)) s.queue = false
            else if (s.reduced) rebound.snapTo(0f) else rebound.animateTo(0f, settle, initialVelocity = velocity)
        },
    )
    Surface(modifier.offset { IntOffset(0, if (compact) (drag ?: rebound.value).coerceAtLeast(0f).roundToInt() else 0) }
        .semantics { paneTitle = "待播队列" }.testTag("queue-panel"),
        shape = if (pinned) androidx.compose.ui.graphics.RectangleShape else listeningPanelShape(compact),
        color = if (pinned) androidx.compose.ui.graphics.Color.Transparent else cs.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            if (!pinned || searching) Column(Modifier.fillMaxWidth().then(handle).testTag("queue-heading").padding(top = 10.dp)) {
                if (compact) Spacer(Modifier.align(Alignment.CenterHorizontally).size(32.dp, 4.dp)
                    .background(cs.outlineVariant, RoundedCornerShape(2.dp)))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (searching) {
                        ListFilter(inputFilter, Modifier.weight(1f)) { searching = false }
                        LaunchedEffect(needle) { list.scrollToItem(0) }
                        if (wide && song != null && !s.fmActive) QueueMode(s)
                    } else Label("待播队列", MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    if (togglePin != null && !pinned) PinAction(false, togglePin)
                    if (count > 0 && !editing && !searching)
                        Action(Glyph.Search, "查找待播歌曲", { searching = true }, ActionTone.Ghost, size = 48.dp)
                    if (!pinned) Action(Glyph.Close, "关闭队列", { s.queue = false }, ActionTone.Ghost, size = 48.dp,
                        modifier = Modifier.focusRequester(close))
                }
            }
            if (wide && searching) Spacer(Modifier.height(8.dp))
            if (searching && (matches?.size ?: count) == 0) Text("没有匹配的曲目", Modifier.padding(12.dp))
            QueueColumns(s, song.takeUnless { searching }, wide) {
                val section = when {
                    count > 0 -> "$count 首"
                    s.fmActive -> "下一首由私人 FM 推荐"
                    else -> "没有待播歌曲"
                }
                if (!wide || !searching) BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val canSave = editing && s.repository is studio.iey.data.PlaylistManagement &&
                        s.account != null && s.upcoming.none { it.id.isDeviceSong }
                    val stacked = maxWidth < (if (canSave) 310.dp else 256.dp) * LocalDensity.current.fontScale
                    Column(Modifier.fillMaxWidth().padding(start = 6.dp)) {
                        if (stacked) Label(section, MaterialTheme.typography.titleSmall, muted = true,
                            modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!stacked) Label(section, MaterialTheme.typography.titleSmall, muted = true, modifier = Modifier.weight(1f))
                            if (pinned && count > 0 && !editing && !searching)
                                Action(Glyph.Search, "查找待播歌曲", { searching = true }, ActionTone.Ghost, size = 48.dp)
                            if (editing) {
                                if (canSave) Action(Glyph.Bookmark, "保存到歌单", { saving = s.upcoming.map { it.id }.distinct() }, ActionTone.Ghost, size = 48.dp, filled = false)
                                Action(Glyph.Delete, "清空待播", { clearing = true }, ActionTone.Ghost, size = 48.dp)
                            } else if (song != null && !s.fmActive) QueueMode(s)
                            if (stacked) Spacer(Modifier.weight(1f))
                            if (editing) FilledTonalButton(onClick = { editing = false }) { Text("完成") }
                            else if (editable && !searching) Action(Glyph.Edit, "编辑待播队列", { editing = true }, ActionTone.Ghost, size = 48.dp)
                        }
                    }
                }
                LazyColumn(state = list, modifier = Modifier.weight(1f, fill = !compact || searching).testTag("queue-list")
                    .then(if (editing) Modifier.queueSorting(sorting, LocalLayoutDirection.current) else Modifier),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val upcoming = searched ?: s.pendingRows
                    val visibleCount = matches?.size ?: upcoming.size
                    fun queueSlot(index: Int) = matches?.get(index) ?: index
                    items(visibleCount, key = { index -> upcoming[queueSlot(index)].key }) { index ->
                        val slot = queueSlot(index)
                        QueueEntry(s, upcoming[slot], rememberUpdatedState(slot), index == 0, index == visibleCount - 1,
                            compact, editable, editing, sorting, wheelAxis, showStart = { showQueueStart = true }) {
                            if (searching) {
                                searching = false
                                showQueueStart = true
                            }
                        }
                    }
                }
            }
        }
    }
}

// Keep the moving position out of composition. Only an action or an open menu needs it.
@Composable
private fun LazyItemScope.QueueEntry(s: PlayerState, row: QueueRow, position: State<Int>, first: Boolean,
    last: Boolean, compact: Boolean, editable: Boolean, editing: Boolean, sorting: QueueDrag, wheelAxis: QueueWheelAxis,
    showStart: () -> Unit, chosen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val track = row.song
    var actions by remember(editing) { mutableStateOf(false) }
    val lifted = sorting.active == row.key
    val itemShape = if (lifted) RoundedCornerShape(14.dp) else groupedRowShape(first, last, 18.dp)
    Box(Modifier.zIndex(if (lifted) 1f else 0f)
        .then(if (s.reduced || lifted) Modifier else Modifier.animateItem())
        .then(if (lifted) Modifier.drawBehind {
            drawRoundRect(cs.secondaryContainer.copy(alpha = .45f), cornerRadius = CornerRadius(12.dp.toPx()))
            val y = 2.dp.toPx()
            drawLine(cs.secondary, Offset(3.dp.toPx(), y), Offset(size.width - 3.dp.toPx(), y), 3.dp.toPx())
            drawCircle(cs.secondary, 3.dp.toPx(), Offset(3.dp.toPx(), y))
        } else Modifier)) {
        fun queuePosition(): Int {
            val slot = position.value
            val next = s.pendingRows
            return if (next.getOrNull(slot) === row) slot else next.indexOf(row)
        }
        val remove = { s.removeQueuedSong(queuePosition()) }
        val playNext = {
            s.moveQueuedSong(queuePosition(), 0)
            showStart()
        }
        QueueSwipe(wheelAxis, editable, itemShape, s.reduced, remove, playNext) {
            Row(Modifier.fillMaxWidth().graphicsLayer {
                    translationY = sorting.translation(row.key)
                    if (lifted) {
                        this.shape = itemShape
                        shadowElevation = 5.dp.toPx()
                        scaleX = .97f
                    }
                }
                .clip(itemShape).background(if (lifted) cs.secondaryContainer else cs.surfaceContainer)
                .artClickable(track.sleeve, onClickLabel = if (editing) "调整顺序" else "播放${track.name}") {
                    if (editing) actions = true
                    else queuePosition().takeIf { it >= 0 }?.let {
                        s.skip(it + 1)
                        chosen()
                    }
                }
                .testTag("queued-${track.id}").heightIn(min = 62.dp).padding(start = 10.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                SongCover(s, track.sleeve, Modifier.size(42.dp), s.queueSource, preview = if (editing) false else null, current = false)
                SongCaption(track, Modifier.weight(1f), maxLines = 2)
                if (!editing) {
                    if (!compact) TimeLabel(track.seconds, Modifier.padding(end = 10.dp))
                } else Box {
                    QuietIconButton(onClick = { actions = true }, modifier = Modifier.size(48.dp)
                        .testTag("queue-handle-${track.id}")
                        .semantics { contentDescription = "${track.name}的队列操作" }) {
                        Symbol(Glyph.DragHandle, Modifier.size(24.dp), cs.onSurfaceVariant)
                    }
                    IeyMenu(actions, onDismissRequest = { actions = false }) {
                        val index = queuePosition()
                        val lastIndex = s.pendingRows.lastIndex
                        fun move(to: Int) {
                            actions = false
                            s.moveQueuedSong(queuePosition(), to)
                        }
                        if (index > 0) IeyMenuItem(text = { Text("上移一位") }, onClick = { move(index - 1) })
                        if (index < lastIndex) IeyMenuItem(text = { Text("下移一位") }, onClick = { move(index + 1) })
                        if (index > 1) IeyMenuItem(text = { Text("下一首播放") }, onClick = { move(0) })
                        if (index < lastIndex - 1) IeyMenuItem(text = { Text("移到队尾") }, onClick = { move(lastIndex) })
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueColumns(s: PlayerState, song: TrackSummary?, wide: Boolean,
    content: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        if (wide && song != null) {
            Column(Modifier.fillMaxWidth(.39f).verticalScroll(rememberScrollState())) {
                CurrentQueueSong(s, song)
            }
        }
        Column(Modifier.weight(1f)) {
            if (!wide && song != null) CurrentQueueSong(s, song)
            content()
        }
    }
}

@Composable
private fun CurrentQueueSong(s: PlayerState, song: TrackSummary) {
    val cs = MaterialTheme.colorScheme
    val morph by animateFloatAsState(if (s.playing) 1f else 0f,
        if (s.reduced) snap() else MaterialTheme.motionScheme.fastSpatialSpec())
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)
        .background(studio.iey.theme.selectionSurface(cs.surfaceContainer, cs.primary), RoundedCornerShape(18.dp, 32.dp, 32.dp, 18.dp)).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        SongCover(s, song.sleeve, Modifier.size(60.dp), s.queueSource,
            clickLabel = if (s.playing) "暂停" else "播放", onClick = s::togglePlayback)
        Column(Modifier.weight(1f)) {
            Label(if (s.playing) "正在播放" else "已暂停", MaterialTheme.typography.labelMedium, color = cs.primary)
            MarqueeGroup {
                MovingLabel(song.name, MaterialTheme.typography.titleMedium, color = cs.onSurface, maxLines = 2)
                MovingLabel(song.artist, MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        val position = rememberDisplayPosition(s)
        Transport(s.playing, morph, { 0f }, 48.dp,
            playbackFraction = if (song.durationMs > 0) ({ position().toFloat() / song.durationMs }) else null,
            description = if (s.playing) "暂停当前歌曲" else "继续播放当前歌曲") {
            s.togglePlayback()
        }
    }
}

@Composable
private fun QueueMode(s: PlayerState) {
    var open by remember { mutableStateOf(false) }
    val mode = s.playbackMode
    fun icon(value: PlaybackMode) = when (value) {
        PlaybackMode.ListLoop -> Glyph.Repeat
        PlaybackMode.InOrder -> Glyph.InOrder
        PlaybackMode.RepeatTrack -> Glyph.RepeatOne
        PlaybackMode.Shuffle -> Glyph.Shuffle
    }
    Box {
        TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.heightIn(min = 48.dp).testTag("queue-mode")
                .semantics { contentDescription = "播放模式，${mode.label}" }) {
            Symbol(icon(mode), Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(mode.label)
        }
        IeyMenu(open, onDismissRequest = { open = false }, shape = RoundedCornerShape(18.dp)) {
            PlaybackMode.entries.forEach { option ->
                IeyMenuItem(text = { Text(option.label) }, leadingIcon = { Symbol(icon(option)) },
                    trailingIcon = if (option == mode) ({ SegmentedButtonDefaults.ActiveIcon() }) else null,
                    modifier = Modifier.testTag("mode-${option.name}"),
                    onClick = { s.changePlaybackMode(option); open = false })
            }
        }
    }
}

// Trackpads send diagonal deltas and momentum across several rows. Choose one
// axis for the burst, and keep a horizontal gesture on the row where it began.
internal class QueueWheelAxis {
    private var last = Long.MIN_VALUE
    private var horizontal = false
    private var owner: Any? = null

    fun route(time: Long, x: Float, y: Float, row: Any, move: (Float) -> Unit): Boolean {
        if (time < last || last == Long.MIN_VALUE || time - last > 170L) {
            horizontal = abs(x) > abs(y) * 1.35f
            owner = if (horizontal) row else null
        }
        last = time
        if (horizontal && owner === row) move(x)
        return horizontal
    }
}

@Composable
private fun QueueSwipe(axis: QueueWheelAxis, enabled: Boolean, shape: RoundedCornerShape, reduced: Boolean, remove: () -> Unit,
    playNext: () -> Unit, row: @Composable () -> Unit) {
    if (!enabled) { row(); return }
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { it * .40f })
    val latestRemove by rememberUpdatedState(remove)
    val latestNext by rememberUpdatedState(playNext)
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var wheelOffset by remember { mutableFloatStateOf(0f) }
    var wheelEvent by remember { mutableLongStateOf(0L) }
    var rowWidth by remember { mutableIntStateOf(0) }
    val threshold = rowWidth * .4f
    LaunchedEffect(wheelEvent) {
        if (wheelOffset == 0f || rowWidth == 0) return@LaunchedEffect
        kotlinx.coroutines.delay(170)
        val target = when {
            wheelOffset <= -threshold -> -rowWidth.toFloat()
            wheelOffset >= threshold -> rowWidth.toFloat()
            else -> 0f
        }
        if (!reduced) androidx.compose.animation.core.animate(wheelOffset, target) { value, _ -> wheelOffset = value }
        wheelOffset = 0f
        if (target < 0) latestRemove() else if (target > 0) latestNext()
    }
    val owner = remember { Any() }
    val wheel = Modifier.pointerInput(axis) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Scroll) continue
                val change = event.changes.firstOrNull() ?: continue
                if (change.isConsumed) continue
                val delta = change.scrollDelta
                if (axis.route(change.uptimeMillis, delta.x, delta.y, owner) { dx ->
                    rowWidth = size.width
                    wheelOffset = (wheelOffset - dx * 24.dp.toPx()).coerceIn(-size.width.toFloat(), size.width.toFloat())
                    wheelEvent++
                }) change.consume()
            }
        }
    }
    SwipeToDismissBox(state = state, modifier = wheel.clip(shape), onDismiss = { direction ->
        if (direction != SwipeToDismissBoxValue.Settled) scope.launch {
            // Undo restores the same lazy item key, including its saved swipe offset.
            state.snapTo(SwipeToDismissBoxValue.Settled)
            if (direction == SwipeToDismissBoxValue.EndToStart) latestRemove() else latestNext()
        }
    }, backgroundContent = {
        val deleting = wheelOffset < 0 || wheelOffset == 0f && state.dismissDirection == SwipeToDismissBoxValue.EndToStart
        val armed = if (wheelOffset != 0f) abs(wheelOffset) >= threshold else state.targetValue != SwipeToDismissBoxValue.Settled
        val pulse by animateFloatAsState(if (armed) 1f else 0f,
            if (reduced) snap() else androidx.compose.animation.core.spring(dampingRatio = .55f, stiffness = 460f))
        if (wheelOffset == 0f && state.dismissDirection == SwipeToDismissBoxValue.Settled) return@SwipeToDismissBox
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = if (deleting) Alignment.CenterEnd else Alignment.CenterStart) {
            val density = LocalDensity.current
            val offset = when {
                wheelOffset != 0f -> wheelOffset
                state.dismissDirection == SwipeToDismissBoxValue.Settled -> 0f
                else -> state.requireOffset()
            }
            val exposed = with(density) { abs(offset).toDp() }.coerceAtMost(maxWidth)
            Box(Modifier.width(exposed).fillMaxHeight().padding(horizontal = 2.dp, vertical = 3.dp)
                .clip(RoundedCornerShape(50)).background(if (deleting) colors.errorContainer else colors.primaryContainer),
                contentAlignment = Alignment.Center) {
                Symbol(if (deleting) Glyph.Delete else Glyph.Next, Modifier.size(23.dp).graphicsLayer {
                    if (!reduced) {
                        val reveal = (abs(offset) / 56.dp.toPx()).coerceIn(0f, 1f)
                        scaleX = .65f + .35f * reveal + .16f * pulse
                        scaleY = scaleX
                        alpha = reveal
                        rotationZ = if (deleting) 18f * (1f - reveal) - 12f * pulse else 0f
                        translationX = if (deleting) 0f else (5f * pulse - 6f * (1f - reveal)) * 1.dp.toPx()
                    }
                }, if (deleting) colors.onErrorContainer else colors.onPrimaryContainer)
            }
        }
    }) { Box(Modifier.offset { IntOffset(wheelOffset.roundToInt(), 0) }.semantics {
        customActions = listOf(CustomAccessibilityAction("从队列移除") { latestRemove(); true },
            CustomAccessibilityAction("下一首播放") { latestNext(); true })
    }) { row() } }
}
