@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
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
internal fun SharedTransitionScope.PlaylistPreview(s: PlayerState, t: IeyDensityTokens) {
    val lists = s.playlists
    var selection by rememberSaveable { mutableIntStateOf(0) }
    val index = selection.coerceIn(0, lists.lastIndex.coerceAtLeast(0))
    val selected = lists.getOrNull(index)
    val detail = s.homePreview(selected?.id)
    var failed by remember(selected?.id) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(s, selected?.id, s.previewRevision, retry) {
        selected ?: return@LaunchedEffect
        failed = false
        s.loadHomePreview(selected.id) { failed = true }
    }
    // Wait until the selected preview is ready and the deck has settled. Changing
    // cards or leaving Home cancels speculative reads before they compete with it.
    LaunchedEffect(s, lists, index, detail != null) {
        if (detail == null || lists.size < 2) return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        for (delta in if (lists.size == 2) listOf(1) else listOf(1, -1)) {
            s.loadHomePreview(lists[(index + delta).mod(lists.size)].id) {}
        }
    }
    val source = "playlist/${selected?.id}"
    val songs = detail?.tracks.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("推荐歌单") { s.open("playlists") }
            Spacer(Modifier.weight(1f))
            SectionPlay(s, songs, source, "推荐歌单")
        }
        if (selected == null) {
            StatusLine(s.playlistsStatus) { s.playlistsRetry++ }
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
                    advance = { delta -> selection = (selection + delta).mod(lists.size) },
                    open = { s.openPlaylist(selected) },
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
                            Box(Modifier.testTag("playlist-loading")) { LoadingTracks("正在加载歌单曲目") }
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
private fun SharedTransitionScope.StackedDeck(
    lists: List<PlaylistSummary>,
    index: Int,
    count: Int?,
    reduced: Boolean,
    cover: Dp,
    advance: (Int) -> Unit,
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
            advance(delta)
        }
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    Column(
        Modifier.width(cover).then(if (!LocalMobileUi.current && depth > 0) Modifier.shelfKeys(step) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .height(cover + reveal * depth)
                .testTag("playlist-deck")
                .pointerInput(depth, threshold) {
                    if (depth == 0) return@pointerInput
                    awaitPointerEventScope {
                        var lastWheel = Long.MIN_VALUE
                        var stepped = false
                        var wheelTravel = 0f
                        var pressedId: PointerId? = null
                        var origin = 0f
                        var carried = 0f
                        var dragging = false
                        var dragStepped = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull() ?: continue
                            if (event.type == PointerEventType.Scroll) {
                                val delta = change.scrollDelta
                                val travel = if (abs(delta.x) > abs(delta.y)) delta.x else delta.y
                                if (travel == 0f || change.isConsumed) continue
                                val now = change.uptimeMillis
                                if (lastWheel == Long.MIN_VALUE || now - lastWheel > 220) {
                                    wheelTravel = 0f
                                    stepped = false
                                }
                                lastWheel = now
                                wheelTravel += travel
                                if (!stepped && abs(wheelTravel) >= 3f) {
                                    step(if (wheelTravel > 0) 1 else -1)
                                    stepped = true
                                }
                                change.consume()
                            } else if (change.pressed && !change.previousPressed) {
                                pressedId = change.id
                                origin = change.position.y
                                carried = 0f
                                dragStepped = false
                                dragging = false
                            } else if (change.id == pressedId) {
                                if (change.pressed) {
                                    carried += change.position.y - change.previousPosition.y
                                    if (abs(change.position.y - origin) > viewConfiguration.touchSlop) dragging = true
                                    if (dragging) {
                                        change.consume()
                                        if (!dragStepped && abs(carried) >= threshold) {
                                            val sign = if (carried > 0) 1 else -1
                                            step(-sign)
                                            dragStepped = true
                                        }
                                    }
                                } else {
                                    if (dragging) change.consume()
                                    pressedId = null
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.TopCenter,
        ) {
            for (layer in depth downTo 1) {
                val list = lists[(index + layer) % lists.size]
                val inset = 9.dp * layer
                Box(
                    Modifier.offset(y = inset * 2 + reveal * layer)
                        .size(cover - inset * 2)
                        .clip(RoundedCornerShape(14.dp))
                        .artClickable(list.sleeve) { step(layer) }
                        .semantics { contentDescription = "预览${list.name}" }
                ) {
                    Crossfade(
                        list,
                        animationSpec = if (reduced) snap() else motion.fastEffectsSpec(),
                    ) {
                        Artwork(it.sleeve, Modifier.fillMaxSize(), radius = 0.dp, listTint = true)
                    }
                    Spacer(
                        Modifier.matchParentSize()
                            .background(colors.surface.copy(alpha = .16f * layer))
                    )
                }
            }
            Box(
                Modifier.size(cover)
                    .clip(RoundedCornerShape(14.dp))
                    .artClickable(selected.sleeve, onClick = open)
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
                    Artwork(
                        list.sleeve,
                        sharedArt("cover${list.id}").size(cover).testTag("deck-cover-${list.id}"),
                        radius = 14.dp,
                        listTint = true,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PlaylistCaption(
                selected,
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .artClickable(selected.sleeve, onClick = open).padding(horizontal = 4.dp),
                sharedArt("title${selected.id}"),
                count = count?.toLong() ?: selected.trackCount,
            )
            if (depth > 0) {
                val progress by
                    animateFloatAsState(
                        index.toFloat() / lists.lastIndex,
                        if (reduced) snap() else motion.fastSpatialSpec(),
                    )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Action(Glyph.Back, "上一张歌单", { step(-1) }, ActionTone.Ghost, size = 44.dp)
                    Box(Modifier.size(36.dp, 4.dp).background(colors.outlineVariant, CircleShape)) {
                        Spacer(
                            Modifier.offset(x = 24.dp * progress.coerceIn(0f, 1f))
                                .size(12.dp, 4.dp)
                                .background(colors.primary, CircleShape)
                        )
                    }
                    Action(Glyph.Forward, "下一张歌单", { step(1) }, ActionTone.Ghost, size = 44.dp)
                }
            }
        }
    }
}
