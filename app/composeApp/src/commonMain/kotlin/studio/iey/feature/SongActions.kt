@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.foundation.layout.*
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

@Composable
internal fun SongActionButton(song: TrackSummary, open: SongMenuTrigger) {
    val cs = MaterialTheme.colorScheme
    QuietIconButton(onClick = open,
        selectedColor = if (open.expanded) cs.secondaryContainer else Color.Transparent,
        modifier = Modifier.size(48.dp)
        .semantics { contentDescription = "${song.name}的更多操作" }) {
        val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
        Symbol(Glyph.More, Modifier.size(if (large) 26.dp else 20.dp),
            if (open.expanded) cs.onSecondaryContainer else if (large) cs.onSurface else cs.onSurfaceVariant)
    }
}

internal enum class SongMenuOrigin { List, WideDock, NarrowDock, CompactDock }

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
        CompositionLocalProvider(LocalMenuOpen provides open.expanded) { content(open) }
        if (open.expanded) {
            val source = s.deviceMusic
            if (song.id.isDeviceSong && source != null && library == null) LaunchedEffect(source) {
                studio.iey.navigation.request(source::open, {}, { s.notice = studio.iey.navigation.PlayerNotice("读取本地音乐失败") })
            }
            val close = open::close
            var artists by remember { mutableStateOf(false) }
            var quality by remember { mutableStateOf(false) }
            val levels = rememberQualities(s, song.id)
            val scroll = rememberScrollState()
            LaunchedEffect(quality && levels != null, artists) { scroll.scrollTo(0) }
            val showingQuality = quality && levels != null
            val entries: @Composable () -> Unit = {
                if (quality && levels != null) AudioMenu(s, song, levels) { quality = false } else if (artists) {
                    MenuAction("返回歌曲操作", Glyph.Back) { artists = false }
                    song.artistRefs.forEach { ref ->
                        key(ref.id) {
                            val portrait by produceState<String?>(null, s, ref.id) { value = s.artistPortrait(ref.id) }
                            IeyMenuItem(text = { Text(ref.name) }, leadingIcon = {
                                AccountAvatar(portrait, Modifier.size(32.dp).testTag("song-artist-avatar-${ref.id}"), 18.dp)
                            }, onClick = { close(); s.open("artist/${ref.id}") })
                        }
                    }
                } else {
                    val current = s.track?.id == song.id
                    val queued = s.upcoming.any { it.id == song.id }
                    if (origin != SongMenuOrigin.List) {
                        if (origin != SongMenuOrigin.WideDock) {
                            MenuAction("上一首", Glyph.Previous) { close(); s.skip(-1) }
                            if (origin == SongMenuOrigin.CompactDock) MenuAction("下一首", Glyph.Next) { close(); s.skip(1) }
                            MenuAction("待播队列", Glyph.Queue) { close(); s.queue = true }
                        }
                        s.playbackOrigin()?.let { (title, route) ->
                            MenuAction("返回$title", Glyph.Back) {
                                close()
                                s.expansionTarget = 0f
                                s.returnToOrigin(route, song.id)
                            }
                        }
                        MenuAction("打开歌词", Glyph.Lyrics) { close(); s.lyrics = true; s.expansionTarget = 1f }
                    } else {
                        MenuAction("下一首播放", Glyph.Next, !current) { close(); s.queueSong(song, playNext = true) }
                        MenuAction(if (queued) "已在播放队列" else "添加到播放队列", Glyph.Queue, !queued) {
                            close(); s.queueSong(song, playNext = false)
                        }
                    }
                    if (current || !song.id.isDeviceSong) {
                        IeyMenuItem(text = { Text(if (current) "音质" else "首选音质") }, leadingIcon = { Symbol(Glyph.Quality) },
                            trailingIcon = {
                                if (quality) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text(if (current) s.stream?.actualQuality?.label.orEmpty() else s.preferredQuality.label)
                            },
                            onClick = { quality = true })
                    }
                    if (song.id.isDeviceSong && library?.location(song.id) != null) {
                        MenuAction("从本地音乐移除", Glyph.Close) { close(); removing = true }
                    }
                    if (!song.id.isDeviceSong) {
                        HorizontalDivider()
                        val liked = s.isLiked(song.id)
                        MenuAction(if (liked) "取消喜欢" else "喜欢这首歌", Glyph.Heart, filled = liked) {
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
                        MenuAction("歌曲评论", Glyph.Comment) { close(); s.commentsTrack = song }
                        LocalMusicLinks.current?.let { share ->
                            MenuAction(share.label(MusicLinkKind.Song), share.icon) {
                                close()
                                share.perform(s, MusicLinkKind.Song, song.id, song.name)
                            }
                        }
                    }
                    if (song.artistRefs.isNotEmpty()) MenuAction("查看歌手", Glyph.Profile) {
                        val ref = song.artistRefs.singleOrNull()
                        if (ref == null) { quality = false; artists = true } else { close(); s.open("artist/${ref.id}") }
                    }
                    song.albumId?.let { id ->
                        MenuAction("查看专辑", Glyph.Cover) { close(); s.openAlbum(CatalogEntry(id, song.album, song.coverUrl)) }
                    }
                }
            }
            if (LocalWindowInfo.current.containerDpSize.width < 600.dp) {
                ModalBottomSheet(onDismissRequest = close,
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                    Column(Modifier.fillMaxWidth().verticalScroll(scroll)
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp).testTag("song-actions")) {
                        if (!showingQuality) MenuSongHeading(song, compact = true)
                        entries()
                    }
                }
            } else {
                val at = open.point
                val anchor = if (at == null) Modifier.align(Alignment.BottomEnd).offset(x = (-24).dp)
                    else Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }
                Box(anchor.size(1.dp)) {
                    IeyMenu(expanded = true, scroll = scroll, onDismissRequest = close, shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.width(SongMenuWidth).testTag("song-actions")) {
                        if (!showingQuality) {
                            MenuSongHeading(song, compact = false)
                            HorizontalDivider()
                        }
                        entries()
                    }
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
        SongCaption(song, Modifier.weight(1f), style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall, maxLines = 2)
    }
}

@Composable
private fun MenuAction(label: String, icon: Glyph, enabled: Boolean = true, filled: Boolean = false,
    click: () -> Unit) {
    IeyMenuItem(text = { Text(label) }, enabled = enabled, leadingIcon = {
        Symbol(icon, Modifier.size(22.dp), filled = filled)
    }, onClick = click)
}
