package studio.iey.feature

import studio.iey.bindings.MusicLinkKind
import studio.iey.bindings.SharedMusic
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.*

@Composable
internal fun RoomVoteButton(s: PlayerState, session: TogetherSession, entry: RoomTrack, queue: Boolean) {
    val group = session.group ?: return
    val pending = group.voting(entry)
    val voted = if (queue) entry.upvoted else entry.liked
    val count = if (queue) entry.upCount else entry.likeCount
    val label = if (!queue) "点赞当前歌曲" else if (entry.upvoted) "已顶歌" else "顶歌"
    val colors = MaterialTheme.colorScheme
    val tint = if (voted || pending) colors.primary else colors.onSurface
    val scale by animateFloatAsState(if (pending) 1.18f else 1f,
        if (s.settings.reduced) snap() else spring(dampingRatio = .58f, stiffness = 550f), label = "房间歌曲点赞")
    val enabled = !pending && !(queue && voted)
    val reaction = rememberReaction(entry.businessId, voted, colors.primary) { group.vote(entry, queue) }
    ControlHint(label) {
        Row(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).then(reaction.effect).clip(CircleShape)
            .semantics {
                contentDescription = label
                selected = voted
                stateDescription = when {
                    pending -> "提交中"
                    count == null -> if (voted) "已提交" else ""
                    queue -> "顶歌 $count 次"
                    else -> "共 $count 赞"
                }
            }.clickable(enabled = enabled, role = Role.Button, onClick = reaction.click)
            .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
            Symbol(Glyph.Thumb, Modifier.size(21.dp).graphicsLayer { scaleX = scale; scaleY = scale },
                tint, filled = voted || pending)
            if (count != null) Label(playerCount(count), MaterialTheme.typography.labelMedium, color = tint)
        }
    }
}

@Composable
internal fun RoomQueue(s: PlayerState, session: TogetherSession, modifier: Modifier) {
    RoomSongList(s, session, modifier.padding(horizontal = 12.dp), rememberLazyListState(), standalone = true)
}

@Composable
internal fun RoomSongList(s: PlayerState, session: TogetherSession, modifier: Modifier, waitingScroll: LazyListState,
    standalone: Boolean = false) {
    val scope = rememberCoroutineScope()
    var history by rememberSaveable(session.room?.id) { mutableStateOf(false) }
    val pastScroll = rememberLazyListState()
    val group = session.group ?: return
    val tracks = if (history) group.played else group.waiting
    Column(modifier) {
        if (standalone) {
            ConnectedButtonGroup(listOf("房间待播", "已播"), if (history) 1 else 0,
                Modifier.fillMaxWidth().padding(vertical = 8.dp)) { history = it == 1 }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(if (history) "已播放" else "接下来播放", MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f))
            TextButton({ history = !history }) {
                Symbol(if (history) Glyph.Queue else Glyph.History, Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (history) "回到待播" else "已播")
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = if (history) pastScroll else waitingScroll,
            verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            if (tracks.isEmpty()) item {
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                    Label(if (history) "暂无已播歌曲" else "还没有待播歌曲", muted = true)
                }
            }
            itemsIndexed(tracks, key = { _, item -> item.businessId }) { index, entry ->
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer,
                    groupedRowShape(index == 0, index == tracks.lastIndex)).padding(start = 10.dp, end = 4.dp)
                    .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(Sleeve(entry.song, entry.cover), Modifier.size(42.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Label(entry.name, MaterialTheme.typography.titleSmall, maxLines = 2)
                        val by = if (entry.self || entry.sender == s.account?.id) "我" else entry.by
                        val subtitle = listOfNotNull(entry.artist.takeIf { it.isNotBlank() },
                            by?.let { if (it == "系统推荐") it else "$it 点的" })
                        if (subtitle.isNotEmpty()) Label(subtitle.joinToString("  "), MaterialTheme.typography.bodySmall, muted = true)
                    }
                    if (!history) {
                        RoomVoteButton(s, session, entry, queue = true)
                        if (entry.self || entry.sender == s.account?.id) Action(Glyph.Close, "移出队列",
                            { scope.launch { group.operate(7, entry.song, entry.businessId) } }, ActionTone.Ghost, size = 48.dp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun RoomActivity(s: PlayerState, letter: Letter) {
    val id = letter.songId
    if (id == null) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(letter.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val docked = LocalPaneDocked.current
    val title = letter.songTitle
    val artist = letter.songArtist
    // Keep typed comments intact. Only condense a generated notice that repeats the resource title.
    val caption = remember(letter) {
        when {
            title == null -> null
            title in letter.text && "来了，带来歌曲" in letter.text -> letter.text.substringBefore("来了，带来歌曲") + " 加入并点歌"
            title in letter.text && "推荐了歌曲" in letter.text -> letter.text.substringBefore("推荐了歌曲") + " 点歌"
            title in letter.text && "被切掉了" in letter.text -> "投票切歌"
            title in letter.text && ("大家也可能喜欢" in letter.text || "大家可能也喜欢" in letter.text) -> "房间推荐"
            letter.text != title -> letter.text
            else -> null
        }
    }
    val clock = remember(letter.time) {
        Instant.fromEpochMilliseconds(letter.time).toLocalDateTime(TimeZone.currentSystemDefault()).let {
            it.hour.toString().padStart(2, '0') + ":" + it.minute.toString().padStart(2, '0')
        }
    }
    val subtitle = listOfNotNull(caption ?: letter.sender?.name, artist).joinToString("  ")
    Surface(onClick = {
        s.nav.openFromListening(SharedMusic(MusicLinkKind.SONG, id).route, docked)
    }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().semantics { onClick(label = "打开歌曲", action = null) }) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Artwork(Sleeve(id, letter.coverUrl), Modifier.size(40.dp), radius = 10.dp)
            Column(Modifier.weight(1f)) {
                Label(title ?: letter.text, MaterialTheme.typography.titleSmall, maxLines = 2)
                if (subtitle.isNotBlank()) Label(subtitle, MaterialTheme.typography.bodySmall, muted = true, maxLines = 2)
            }
            Label(clock, MaterialTheme.typography.labelSmall, muted = true)
        }
    }
}
