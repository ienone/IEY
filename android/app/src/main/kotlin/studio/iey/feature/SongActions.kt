@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import studio.iey.navigation.request
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import studio.iey.data.CatalogEntry
import studio.iey.data.PlaylistEditor
import studio.iey.data.TrackSummary
import studio.iey.data.artist
import studio.iey.data.isDeviceSong
import studio.iey.navigation.PlayerState

@Stable
internal class SongMenuTrigger : () -> Unit {
    var expanded by mutableStateOf(false)
        private set
    var point by mutableStateOf<Offset?>(null)
        private set
    fun show(at: Offset?) { point = at; expanded = true }
    override fun invoke() = show(null)
    fun close() { expanded = false }
}

internal fun playerCount(value: Long): String {
    val unit = when {
        value >= 100_000_000 -> 100_000_000L
        value >= 10_000 -> 10_000L
        else -> return value.toString()
    }
    val whole = value / unit
    val tenth = value % unit * 10 / unit
    return "$whole" + (if (whole < 100 && tenth != 0L) ".$tenth" else "") +
        (if (unit == 10_000L) "万" else "亿")
}

@Composable
internal fun rememberHearts(s: PlayerState, id: ULong, scrolling: Boolean = false): Long? {
    var count by remember(s, id) { mutableStateOf(s.cachedHearts(id)) }
    LaunchedEffect(s, id, s.isLiked(id)) {
        if (scrolling && count == null) withFrameNanos { }
        request({ s.loadHearts(id) }, { count = it }, { count = null })
    }
    return count
}

@Composable
internal fun rememberCommentCount(s: PlayerState, id: ULong): Long? {
    var count by remember(s, id) { mutableStateOf<Long?>(null) }
    val reading = s.commentsTrack?.id == id
    LaunchedEffect(s, id, reading) {
        if (!reading) request({ s.repository.songCommentCount(id) }, { count = it }, { count = null })
    }
    return count
}

@Composable
internal fun MenuCount(count: Long) {
    Text(count.grouped(), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Normal,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .80f), maxLines = 1)
}

@Composable
internal fun SongMetric(icon: Glyph, count: Long?, label: String, click: () -> Unit,
    checked: Boolean? = null, player: Boolean = false, trackId: ULong? = null) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        checked == true -> if (player) colors.tertiary else colors.error
        player -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    val reaction = if (checked != null && trackId != null) rememberReaction(
        trackId, checked, if (player) colors.tertiary else colors.error,
        offset = if (count != null) (-6).dp else 0.dp, click = click
    ) else null
    val action = if (checked == null) Modifier.clickable(role = Role.Button, onClick = click)
        else Modifier.toggleable(checked, role = Role.Checkbox) { (reaction?.click ?: click)() }
    Box(Modifier.size(48.dp).then(reaction?.effect ?: Modifier).clip(RoundedCornerShape(12.dp))
        .semantics { contentDescription = label }.then(action), contentAlignment = Alignment.Center) {
        if (count == null) {
            Symbol(icon, Modifier.size(if (player) 25.dp else 23.dp), tint, filled = checked != false)
        } else {
            OpenMetricIcon(icon, checked == true, tint, count, player)
        }
    }
}

// The number occupies the missing upper-right stroke. The cutout stays transparent
// over artwork, selected rows and ripples. Coordinates use a 24-unit square.
private val openHeart = PathParser().parsePathString(
    "M15.1 3.8 Q13.5 4.4 12 6.2 C7.7 0.7 1.6 3.7 1.6 9.3 " +
        "C1.6 13.5 5.7 17.2 11.3 21.1 Q12 21.6 12.7 21.1 " +
        "C17.5 17.6 21.7 14.1 22.3 10.5"
).toPath()
private val filledHeart = PathParser().parsePathString(
    "M12 6.1 C7.6 -0.4 0.8 2.8 0.8 9.3 " +
        "C0.8 14.1 5.4 18.1 11.1 21.9 Q12 22.5 12.9 21.9 " +
        "C17.5 18.6 22.3 14.6 22.8 11.1 " +
        "C23 9.8 22.1 9.5 20.8 9.5 " +
        "C17.4 9.5 16.2 7.8 16 5.1 " +
        "C15.9 3.1 14.2 3.4 12 6.1 Z"
).toPath()
private val openComment = PathParser().parsePathString(
    "M15 3 H5 Q2 3 2 6 V21.5 L6.5 18 H19 Q22 18 22 15 V10.5 " +
        "M6.5 9 H12 M6.5 13 H16"
).toPath()
private val metricStroke = Stroke(1.55f, cap = StrokeCap.Round, join = StrokeJoin.Round)

@Composable
private fun OpenMetricIcon(icon: Glyph, filled: Boolean, tint: Color, count: Long, player: Boolean) {
    val side = if (player) 25.dp else 23.dp
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.align(AbsoluteAlignment.CenterLeft).absoluteOffset(x = 6.dp).size(side)) {
            scale(size.width / 24f, pivot = Offset.Zero) {
                when {
                    icon == Glyph.Comment -> drawPath(openComment, tint, style = metricStroke)
                    filled -> drawPath(filledHeart, tint)
                    else -> drawPath(openHeart, tint, style = metricStroke)
                }
            }
        }
        val start = 6.dp + side * .715f
        Text(playerCount(count), Modifier.align(AbsoluteAlignment.CenterLeft)
            .absoluteOffset(x = start, y = -side * .335f).widthIn(max = 48.dp - start).height(12.dp),
            style = MaterialTheme.typography.labelSmall, letterSpacing = 0.sp, fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = with(density) { 12.dp.toSp() },
            maxLines = 1, softWrap = false, autoSize = with(density) {
                TextAutoSize.StepBased(7.dp.toSp(), 9.sp.toDp().coerceIn(8.dp, 10.dp).toSp())
            })
    }
}

internal val TrackActionsWidth = 96.dp
internal val TrackTimeGap = 12.dp

@Composable
internal fun TrackActions(s: PlayerState, song: TrackSummary, open: SongMenuTrigger) {
    Row(Modifier.width(TrackActionsWidth), verticalAlignment = Alignment.CenterVertically) {
        if (!song.id.isDeviceSong) {
            val scope = rememberCoroutineScope()
            val liked = s.isLiked(song.id)
            SongMetric(Glyph.Heart, rememberHearts(s, song.id, scrolling = true),
                if (liked) "取消喜欢《${song.name}》" else "喜欢《${song.name}》",
                { scope.launch { s.favorite(song) } }, checked = liked, trackId = song.id)
        } else if (s.together?.multi == null && s.track?.id != song.id) {
            QuietIconButton({ s.queueSong(song, playNext = true) }, Modifier.size(48.dp).semantics {
                contentDescription = "下一首播放《${song.name}》"
            }) {
                PlayNextIcon(MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else Spacer(Modifier.width(48.dp))
        SongActionButton(song, open)
    }
}

@Composable
private fun PlayNextIcon(tint: Color) {
    Canvas(Modifier.size(23.dp)) {
        val u = size.minDimension / 24f
        val outline = Path().apply {
            moveTo(9*u, 19*u)
            lineTo(7*u, 20*u)
            quadraticTo(4*u, 21.5f*u, 4*u, 18*u)
            lineTo(4*u, 6*u)
            quadraticTo(4*u, 2.5f*u, 7*u, 4*u)
            lineTo(19*u, 11*u)
            quadraticTo(21*u, 12*u, 19*u, 13.5f*u)
        }
        drawPath(outline, tint, style = Stroke(2*u, cap = StrokeCap.Round))
        drawLine(tint, Offset(12*u, 18*u), Offset(20*u, 18*u), 2*u, StrokeCap.Round)
        drawLine(tint, Offset(16*u, 14*u), Offset(16*u, 22*u), 2*u, StrokeCap.Round)
    }
}

@Composable
internal fun SongActionButton(song: TrackSummary, open: SongMenuTrigger) {
    val cs = MaterialTheme.colorScheme
    QuietIconButton(onClick = open,
        selectedColor = if (open.expanded) cs.secondaryContainer else Color.Transparent,
        modifier = Modifier.size(48.dp)
        .semantics { contentDescription = "${song.name}的更多操作" }) {
        val large = LocalDensity.current.fontScale > 1.25f
        Symbol(Glyph.More, Modifier.size(if (large) 26.dp else 20.dp),
            if (open.expanded) cs.onSecondaryContainer else if (large) cs.onSurface else cs.onSurfaceVariant)
    }
}

internal enum class SongMenuOrigin { List, Radio, WideDock, NarrowDock, CompactDock }

internal enum class SongMenuPage { Actions, Quality, Artists, Tuning }

// Keep the parent scroll state outside AnimatedContent so returning restores it
// before the first frame. Each child starts at the top of its own viewport.
@Composable
private fun SongMenuPages(
    page: SongMenuPage, reduced: Boolean, maxHeight: Dp = Dp.Infinity,
    content: @Composable (SongMenuPage) -> Unit,
) {
    val parentScroll = rememberScrollState()
    AnimatedContent(page, modifier = Modifier.fillMaxWidth(), transitionSpec = {
        if (reduced) (EnterTransition.None togetherWith ExitTransition.None).using(null)
        else {
            val direction = if (targetState == SongMenuPage.Actions) -1 else 1
            val enter = slideInHorizontally(tween(210)) { direction * it / 5 } + fadeIn(tween(150, 45))
            val exit = slideOutHorizontally(tween(160)) { -direction * it / 5 } + fadeOut(tween(100))
            (enter togetherWith exit).using(SizeTransform { _, _ -> tween(210) })
        }
    }, label = "歌曲操作") { visible ->
        val scroll = if (visible == SongMenuPage.Actions) parentScroll else rememberScrollState()
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).verticalScroll(scroll)) {
            content(visible)
        }
    }
}

private fun Modifier.menuBackKey(back: (() -> Unit)?) = onPreviewKeyEvent { event ->
    if (back != null && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
        back()
        true
    } else false
}

@Composable
internal fun SongMenuPopup(
    expanded: Boolean, close: () -> Unit, back: (() -> Unit)?,
    page: SongMenuPage, reduced: Boolean, modifier: Modifier = Modifier,
    radius: Dp = 16.dp, content: @Composable (SongMenuPage) -> Unit,
) {
    // DropdownMenu measures its contents with unbounded height. Reserve its
    // window margins and vertical padding so each page owns its scroll offset.
    val height = (LocalWindowInfo.current.containerDpSize.height - 48.dp * 2 - 8.dp * 2).coerceAtLeast(48.dp)
    val dismiss = back ?: close
    IeyMenu(expanded, dismiss, modifier.width(SongMenuWidth).menuBackKey(back), shape = RoundedCornerShape(radius)) {
        SongMenuPages(page, reduced, height, content)
    }
}

@Composable
internal fun SongActions(s: PlayerState, song: TrackSummary, modifier: Modifier = Modifier,
    origin: SongMenuOrigin = SongMenuOrigin.List,
    content: @Composable (open: SongMenuTrigger) -> Unit) {
    val scope = rememberCoroutineScope()
    var removing by remember(song.id) { mutableStateOf(false) }
    val library = if (song.id.isDeviceSong) s.deviceMusic?.library else null
    if (removing && library != null) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("从本地音乐移除？") },
        text = { Text("《${song.name}》将从 IEY 曲库移除，设备上的原文件会保留。") },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("取消") } },
        confirmButton = { TextButton(onClick = {
            removing = false
            scope.launch {
                studio.iey.navigation.request({ library.remove(song.id) },
                    { s.notice = studio.iey.navigation.PlayerNotice("已从本地音乐移除") },
                    { s.notice = studio.iey.navigation.PlayerNotice("未能移除本地歌曲") })
            }
        }) { Text("移除") } }
    )
    val open = remember(song.id) { SongMenuTrigger() }
    Box(modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown &&
            (event.key == Key.Menu || event.key == Key.F10 && event.isShiftPressed)) {
            open()
            true
        } else false
    }.pointerInput(song.id) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    open.show(event.changes.first().position)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }) {
        content(open)
        if (open.expanded) {
            val source = s.deviceMusic
            if (song.id.isDeviceSong && source != null && library == null) LaunchedEffect(source) {
                studio.iey.navigation.request(source::open, {}, { s.notice = studio.iey.navigation.PlayerNotice("读取本地音乐失败") })
            }
            val close = open::close
            var page by remember(song.id) { mutableStateOf(SongMenuPage.Actions) }
            val levels = rememberQualities(s, song.id)
            val visibleRoute = if (s.expansionTarget == 0f && s.pane == null) s.currentVisit.route else null
            val artists = song.artistRefs.filterNot { "artist/${it.id}" == visibleRoute }
            val target = if (page == SongMenuPage.Quality && levels == null) SongMenuPage.Actions else page
            val back = { page = SongMenuPage.Actions }
            val navigateUp = back.takeIf { page != SongMenuPage.Actions }
            val sheet = LocalWindowInfo.current.containerDpSize.width < 600.dp
            val entries: @Composable (SongMenuPage) -> Unit = { visible ->
                if (visible != SongMenuPage.Quality) {
                    MenuSongHeading(song, compact = sheet)
                    if (!sheet) HorizontalDivider()
                }
                if (visible == SongMenuPage.Tuning) {
                    MenuAction("返回歌曲操作", Glyph.Back, click = back)
                    studio.iey.data.RadioMode.entries.forEach { mode ->
                        IeyMenuItem(text = { Text(mode.label) },
                            trailingIcon = if (mode == s.radioMode) ({ SegmentedButtonDefaults.ActiveIcon() }) else null,
                            onClick = { close(); scope.launch { s.chooseRadio(mode) } })
                    }
                } else if (visible == SongMenuPage.Quality) {
                    AudioMenu(s, song, levels.orEmpty(), back)
                } else if (visible == SongMenuPage.Artists) {
                    MenuAction("返回歌曲操作", Glyph.Back, click = back)
                    artists.forEach { ref ->
                        key(ref.id) {
                            val portrait by produceState<String?>(null, s, ref.id) { value = s.artistPortrait(ref.id) }
                            IeyMenuItem(text = { Text(ref.name) }, leadingIcon = {
                                AccountAvatar(portrait, Modifier.size(32.dp).testTag("song-artist-avatar-${ref.id}"), 18.dp)
                            }, onClick = { close(); s.open("artist/${ref.id}") })
                        }
                    }
                } else {
                    val current = s.track?.id == song.id
                    if (origin == SongMenuOrigin.Radio) {
                        if (s.repository is studio.iey.data.MoreDiscovery && s.account != null) {
                            IeyMenuItem(text = { Text("调频") }, leadingIcon = { Symbol(Glyph.Radio) },
                                trailingIcon = { Text(s.radioMode.label) }, enabled = !s.fmLoading,
                                onClick = { page = SongMenuPage.Tuning })
                        }
                        MenuAction("下一首 FM", Glyph.Next, !s.fmLoading) { close(); scope.launch { s.advanceFm(false) } }
                        MenuAction("丢弃这首歌", Glyph.Discard, !s.fmLoading) { close(); scope.launch { s.advanceFm(true) } }
                        HorizontalDivider()
                    } else if (origin != SongMenuOrigin.List) {
                        if (origin != SongMenuOrigin.WideDock) {
                            MenuAction("上一首", Glyph.Previous) { close(); s.skip(-1) }
                            if (origin == SongMenuOrigin.CompactDock) MenuAction("下一首", Glyph.Next) { close(); s.skip(1) }
                            MenuAction("待播队列", Glyph.Queue) { close(); s.queue = true }
                        }
                        s.playbackOrigin()?.let { (title, route) ->
                            val here = route == visibleRoute
                            MenuAction(if (here) "定位当前歌曲" else "返回$title", if (here) Glyph.Search else Glyph.Back) {
                                close()
                                s.expansionTarget = 0f
                                s.returnToOrigin(route, song.id)
                            }
                        }
                    } else if (s.together?.multi == null) {
                        val queued = s.upcoming.any { it.id == song.id }
                        IeyMenuItem(text = { Text("下一首播放") }, enabled = !current,
                            leadingIcon = { PlayNextIcon(LocalContentColor.current) },
                            onClick = { close(); s.queueSong(song, playNext = true) })
                        MenuAction(if (queued) "已在播放队列" else "添加到播放队列", Glyph.Queue, !queued) {
                            close(); s.queueSong(song, playNext = false)
                        }
                    }
                    if (s.together?.multi != null && !song.id.isDeviceSong) MenuAction("加入房间队列", Glyph.Together) {
                        close()
                        scope.launch { s.together.recommend(song) }
                    }
                    if (current || !song.id.isDeviceSong) {
                        IeyMenuItem(text = { Text(if (current) "音质" else "首选音质") }, leadingIcon = { Symbol(Glyph.Quality) },
                            trailingIcon = {
                                if (page == SongMenuPage.Quality && levels == null) BusyIndicator(Modifier.size(18.dp))
                                else Text(if (current) s.stream?.actualQuality?.label.orEmpty() else s.preferredQuality.label)
                            },
                            onClick = { page = SongMenuPage.Quality })
                    }
                    if (song.id.isDeviceSong && library?.location(song.id) != null) {
                        MenuAction("从本地音乐移除", Glyph.Close) { close(); removing = true }
                    }
                    if (!song.id.isDeviceSong) {
                        HorizontalDivider()
                        val liked = s.isLiked(song.id)
                        MenuAction(if (liked) "取消喜欢" else "喜欢这首歌", Glyph.Heart, filled = liked, count = rememberHearts(s, song.id)) {
                            close(); scope.launch { s.favorite(song) }
                        }
                        if (s.repository is PlaylistEditor) MenuAction("收藏到歌单", Glyph.Bookmark) { close(); s.choosePlaylist(song) }
                        if (s.repository is studio.iey.data.TrackCollections) {
                            MenuAction("相似歌曲", Glyph.Discover) { close(); s.open("similar/${song.id}") }
                        }
                        if (s.repository is studio.iey.data.MoreDiscovery && s.account != null && s.daily.any { it.id == song.id }) {
                            MenuAction("日推减少此类推荐", Glyph.Discard) {
                                close()
                                scope.launch { s.dislikeDaily(song) }
                            }
                        }
                        MenuAction("歌曲评论", Glyph.Comment, count = rememberCommentCount(s, song.id)) { close(); s.commentsTrack = song }
                        LocalMusicLinks.current?.let { share ->
                            MenuAction(share.label(MusicLinkKind.Song), share.icon) {
                                close()
                                share.perform(s, MusicLinkKind.Song, song.id, song.name)
                            }
                        }
                    }
                    MenuAction("歌曲详情", Glyph.Info) { close(); s.showPane(studio.iey.navigation.ListeningPane.Details, song) }
                    if (artists.isNotEmpty()) MenuAction("查看歌手", Glyph.Profile) {
                        val ref = artists.singleOrNull()
                        if (ref == null) { page = SongMenuPage.Artists } else { close(); s.open("artist/${ref.id}") }
                    }
                    song.albumId?.takeUnless { "album/$it" == visibleRoute }?.let { id ->
                        MenuAction("查看专辑", Glyph.Cover) { close(); s.openAlbum(CatalogEntry(id, song.album, song.coverUrl)) }
                    }
                }
            }
            if (sheet) {
                ActionSheet(close, back = navigateUp) {
                    Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).testTag("song-actions")) {
                        SongMenuPages(target, s.reduced, content = entries)
                    }
                }
            } else {
                val at = open.point
                val anchor = if (at == null) Modifier.align(Alignment.BottomEnd).offset(x = (-24).dp)
                    else Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }
                Box(anchor.size(1.dp)) {
                    SongMenuPopup(true, close, navigateUp, target, s.reduced,
                        Modifier.testTag("song-actions"), radius = 18.dp, content = entries)
                }
            }
        }
    }
}

@Composable
private fun MenuSongHeading(song: TrackSummary, compact: Boolean) {
    Row(Modifier.fillMaxWidth().padding(start = if (compact) 12.dp else 16.dp, end = 12.dp,
        top = if (compact) 0.dp else 6.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(song.sleeve, Modifier.size(if (compact) 48.dp else 36.dp), radius = 7.dp)
        SongCaption(song, Modifier.weight(1f), auto = true, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall, maxLines = 2)
    }
}

@Composable
private fun MenuAction(label: String, icon: Glyph, enabled: Boolean = true, filled: Boolean = false, count: Long? = null,
    click: () -> Unit) {
    IeyMenuItem(text = { Text(label) }, enabled = enabled, leadingIcon = {
        Symbol(icon, Modifier.size(22.dp), filled = filled)
    }, trailingIcon = count?.let { { MenuCount(it) } }, onClick = click)
}
