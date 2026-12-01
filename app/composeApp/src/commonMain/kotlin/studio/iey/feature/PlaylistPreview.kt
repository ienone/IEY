@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.abs
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun PlaylistPreview(s: PlayerState, t: IeyDensityTokens, library: Boolean = false) {
    val lists = if (library) s.userLists else s.playlists
    var selection by rememberSaveable { mutableIntStateOf(0) }
    val index = selection.coerceIn(0, lists.lastIndex.coerceAtLeast(0))
    val selected = lists.getOrNull(index)
    var detail by remember(selected?.id) { mutableStateOf<PlaylistDetail?>(null) }
    var failed by remember(selected?.id) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(s.repository, selected?.id, retry) {
        selected ?: return@LaunchedEffect
        failed = false
        request(
            { s.repository.playlistDetail(selected.id, 0, 5) },
            { detail = it },
            { failed = true },
        )
    }
    val source = "playlist/${selected?.id}"
    val songs = detail?.tracks.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (library) SectionTitle("自建与收藏歌单") { s.open("userplaylists") }
            else SectionTitle("推荐歌单") { s.open("playlists") }
            Spacer(Modifier.weight(1f))
            SectionPlay(s, songs, source, if (library) selected?.name.orEmpty() else "推荐歌单")
        }
        if (selected == null) {
            StatusLine(s.playlistsStatus) { s.retry++ }
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 570.dp
            val coverSize = minOf(248.dp, maxWidth)
            val deck: @Composable () -> Unit = {
                StackedDeck(
                    lists,
                    index,
                    detail?.totalTracks,
                    s.reduced,
                    coverSize,
                    select = { selection = it },
                    open = { s.open("list/${selected.id}") },
                )
            }
            val preview: @Composable () -> Unit = {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = t.row * 5).testTag("playlist-preview"),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        failed -> StatusLine("歌单加载失败") { retry++ }
                        detail == null ->
                            LoadingIndicator(modifier = Modifier.testTag("playlist-loading"))
                        songs.isEmpty() -> Label("暂无曲目", muted = true)
                        else ->
                            TrackRows(
                                songs.take(5),
                                s,
                                t,
                                songs,
                                wideColumns = wide,
                                source = source,
                            )
                    }
                }
            }
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    deck()
                    Box(Modifier.weight(1f)) { preview() }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    deck()
                    preview()
                }
            }
        }
    }
}

@Composable
private fun StackedDeck(
    lists: List<PlaylistSummary>,
    index: Int,
    count: Int?,
    reduced: Boolean,
    cover: Dp,
    select: (Int) -> Unit,
    open: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val selected = lists[index]
    val depth = minOf(2, lists.lastIndex)
    val reveal = 12.dp
    var direction by remember { mutableIntStateOf(1) }
    val step by
        rememberUpdatedState<(Int) -> Unit> { delta ->
            direction = if (delta > 0) 1 else -1
            select((index + delta).mod(lists.size))
        }
    val threshold = with(LocalDensity.current) { 32.dp.toPx() }
    var drag by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier.width(cover),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .height(cover + reveal * depth)
                .testTag("playlist-deck")
                .pointerInput(depth) {
                    if (depth == 0) return@pointerInput
                    awaitPointerEventScope {
                        var lastWheel = -1000L
                        var lastDirection = 0
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type != PointerEventType.Scroll) continue
                            val wheel = event.changes.first()
                            val dy = wheel.scrollDelta.y
                            if (dy == 0f || wheel.isConsumed) continue
                            val sign = if (dy > 0f) 1 else -1
                            // A trackpad swipe emits a burst followed by momentum events.
                            if (wheel.uptimeMillis - lastWheel > 160 || sign != lastDirection)
                                step(sign)
                            lastWheel = wheel.uptimeMillis
                            lastDirection = sign
                            wheel.consume()
                        }
                    }
                }
                .draggable(
                    state = rememberDraggableState { drag += it },
                    orientation = Orientation.Vertical,
                    enabled = depth > 0,
                    onDragStarted = { drag = 0f },
                    onDragStopped = { velocity ->
                        if (abs(drag) >= threshold || abs(velocity) >= threshold * 12)
                            step(if (drag < 0f) 1 else -1)
                        drag = 0f
                    },
                ),
            contentAlignment = Alignment.TopCenter,
        ) {
            for (layer in depth downTo 1) {
                val list = lists[(index + layer) % lists.size]
                val inset = 9.dp * layer
                Box(
                    Modifier.offset(y = inset * 2 + reveal * layer)
                        .size(cover - inset * 2)
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(role = Role.Button) { step(layer) }
                        .semantics { contentDescription = "预览${list.name}" }
                ) {
                    Crossfade(
                        list,
                        animationSpec = if (reduced) snap() else motion.fastEffectsSpec(),
                    ) {
                        Artwork(it.sleeve, Modifier.fillMaxSize(), radius = 0.dp)
                    }
                    Spacer(
                        Modifier.matchParentSize()
                            .background(colors.surface.copy(alpha = .16f * layer))
                    )
                }
            }
            Box(
                Modifier.size(cover)
                    .graphicsLayer {
                        if (!reduced)
                            translationY = (drag / threshold).coerceIn(-1f, 1f) * 6.dp.toPx()
                    }
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button, onClick = open)
                    .semantics {
                        contentDescription = "打开${selected.name}"
                        if (depth > 0)
                            customActions =
                                listOf(
                                    CustomAccessibilityAction("上一张歌单") {
                                        step(-1)
                                        true
                                    },
                                    CustomAccessibilityAction("下一张歌单") {
                                        step(1)
                                        true
                                    },
                                )
                    }
            ) {
                AnimatedContent(
                    selected,
                    transitionSpec = {
                        if (reduced) EnterTransition.None togetherWith ExitTransition.None
                        else
                            (slideInVertically(motion.defaultSpatialSpec()) { direction * it / 6 } +
                                fadeIn(motion.fastEffectsSpec())) togetherWith
                                (slideOutVertically(motion.defaultSpatialSpec()) {
                                    -direction * it / 6
                                } + fadeOut(motion.fastEffectsSpec()))
                    },
                    label = "歌单切换",
                ) { list ->
                    val sleeve = list.sleeve
                    var palette by remember(sleeve) { mutableStateOf(sleeve.palette) }
                    Box(Modifier.size(cover)) {
                        Artwork(
                            sleeve,
                            Modifier.fillMaxSize()
                                .testTag("deck-cover-${list.id}")
                                .progressiveBottomBlur(palette),
                            radius = 0.dp,
                            onPalette = { palette = it },
                        )
                        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                            Label(
                                list.name,
                                MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                maxLines = 2,
                            )
                            Label(
                                "${if (list.id == selected.id) count ?: list.trackCount else list.trackCount} 首",
                                MaterialTheme.typography.labelSmall.copy(
                                    fontFeatureSettings = "tnum"
                                ),
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
        if (depth > 0) {
            val progress by
                animateFloatAsState(
                    index.toFloat() / lists.lastIndex,
                    if (reduced) snap() else motion.fastSpatialSpec(),
                )
            Box(Modifier.size(56.dp, 4.dp).background(colors.outlineVariant, CircleShape)) {
                Spacer(
                    Modifier.offset(x = 44.dp * progress.coerceIn(0f, 1f))
                        .size(12.dp, 4.dp)
                        .background(colors.primary, CircleShape)
                )
            }
        }
    }
}
