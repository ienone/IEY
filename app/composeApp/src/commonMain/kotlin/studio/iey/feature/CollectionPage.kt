package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.QrLoginRepository
import studio.iey.data.artist
import studio.iey.navigation.Feed
import studio.iey.navigation.PlayerState
import studio.iey.navigation.editingPlaybackText
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass

private enum class CollectionOrder { Original, Title, Artist }

@Composable
internal fun CollectionPage(s: PlayerState, t: IeyDensityTokens, liked: Boolean, inset: Dp) {
    val route = if (liked) "liked" else "recent"
    val tracks = if (liked) s.favorites.toList() else s.recent
    val cs = MaterialTheme.colorScheme
    val title = if (liked) "我喜欢的音乐" else "最近播放"
    var editing by rememberSaveable(route) { mutableStateOf(false) }
    var query by rememberSaveable(route) { mutableStateOf("") }
    var order by rememberSaveable(route) { mutableStateOf(CollectionOrder.Original) }
    val needle = query.trim()
    val visible = remember(tracks, needle, order) {
        val filtered = if (needle.isEmpty()) tracks else tracks.filter { song ->
            song.name.contains(needle, true) || song.album.contains(needle, true) || song.artists.any { it.contains(needle, true) }
        }
        when (order) {
            CollectionOrder.Original -> filtered
            CollectionOrder.Title -> filtered.sortedBy { it.name.lowercase() }
            CollectionOrder.Artist -> filtered.sortedBy { it.artist.lowercase() }
        }
    }
    val source = if (needle.isEmpty() && order == CollectionOrder.Original) route else "$route/${order.name}/$needle"
    val duration = remember(visible) { visible.sumOf { it.durationMs } / 1000 }
    val days = if (!liked && order == CollectionOrder.Original) {
        val zone = TimeZone.currentSystemDefault()
        remember(s.recentHistory, zone) {
            s.recentHistory.associate { entry ->
                entry.track.id to entry.playedAtMs?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(zone).date }
            }
        }
    } else emptyMap()
    val dated = days.values.any { it != null }
    val state = rememberLazyListState()
    LaunchedEffect(needle, order) { if (state.firstVisibleItemIndex != 0) state.scrollToItem(0) }
    val compact = t.size == SizeClass.Compact
    val authenticated = s.nickname != null || s.repository !is QrLoginRepository
    val status = s.feedStatus[if (liked) Feed.Likes else Feed.Recent]
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        val wide = maxWidth >= 780.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                DetailBack(s)
                Spacer(Modifier.width(6.dp))
                Label(title, if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.weight(1f), maxLines = 2)
                if (tracks.isNotEmpty() && !editing) Action(Glyph.Search, "在列表中查找", { editing = true }, ActionTone.Tonal, size = 48.dp)
            }
            if (editing) {
                val focus = remember { FocusRequester() }
                val manager = LocalFocusManager.current
                TextField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 8.dp)
                    .focusRequester(focus).editingPlaybackText().testTag("collection-filter"), singleLine = true,
                    shape = RoundedCornerShape(16.dp), placeholder = { Text("查找歌名、歌手或专辑") },
                    leadingIcon = { Symbol(Glyph.Search) },
                    trailingIcon = { Action(Glyph.Close, "退出查找", { query = ""; editing = false }, ActionTone.Ghost, size = 48.dp) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { manager.clearFocus() }))
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            if (tracks.isNotEmpty()) {
                val count = if (needle.isEmpty()) "${tracks.size} 首" else "找到 ${visible.size} 首"
                val detail = listOfNotNull(if (!liked && !authenticated) {
                    if (s.history.persistent) "本机记录" else "本次使用"
                } else null, count,
                    if (duration > 0) listeningDuration(duration) else null).joinToString("　")
                Label(detail, MaterialTheme.typography.bodyMedium, muted = true, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (visible.isNotEmpty()) {
                        val current = s.queueSource == source && visible.any { it.id == s.track?.id }
                        val playing = current && s.playing
                        Button(onClick = {
                            if (current) s.togglePlayback() else s.play(visible.first(), visible, source)
                        }, colors = ButtonDefaults.buttonColors(containerColor = if (liked) cs.primary else cs.tertiary,
                            contentColor = if (liked) cs.onPrimary else cs.onTertiary)) {
                            Symbol(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (playing) "暂停" else if (current) "继续播放" else if (needle.isBlank()) "播放全部" else "播放结果")
                        }
                        if (visible.size > 1) Action(Glyph.Shuffle, "随机播放", {
                            s.startShuffled(visible, source)
                        }, ActionTone.Tonal, size = 48.dp)
                    }
                    Spacer(Modifier.weight(1f))
                    var menu by remember { mutableStateOf(false) }
                    fun orderLabel(value: CollectionOrder) = when (value) {
                        CollectionOrder.Original -> if (liked) "收藏顺序" else "最近优先"
                        CollectionOrder.Title -> "按歌名"
                        CollectionOrder.Artist -> "按歌手"
                    }
                    Box {
                        TextButton(onClick = { menu = true }) {
                            Text(orderLabel(order))
                            Spacer(Modifier.width(4.dp))
                            Symbol(Glyph.Down, Modifier.size(16.dp))
                        }
                        IeyMenu(menu, onDismissRequest = { menu = false }) {
                            CollectionOrder.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(orderLabel(option)) },
                                    trailingIcon = if (option == order) ({ SegmentedButtonDefaults.ActiveIcon() }) else null,
                                    onClick = { order = option; menu = false })
                            }
                        }
                    }
                }
            }
            if (visible.isNotEmpty()) {
                LazyColumn(Modifier.fillMaxSize().testTag("collection-list"), state = state,
                    contentPadding = PaddingValues(bottom = inset + t.gutter), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    itemsIndexed(visible, key = { _, item -> item.id.toString() }) { index, song ->
                        val day = days[song.id]
                        val first = index == 0 || dated && day != days[visible[index - 1].id]
                        val last = index == visible.lastIndex || dated && day != days[visible[index + 1].id]
                        Column {
                            if (dated && first) {
                                Text(historyDay(day, s.date), Modifier.padding(start = 10.dp, top = 10.dp, bottom = 6.dp)
                                    .testTag("history-day"), style = MaterialTheme.typography.titleSmall, color = cs.tertiary)
                            }
                            TrackRow(song, s, t, visible, source, first, last, wideColumns = wide, segmented = true, titleColumnWeight = .56f)
                        }
                    }
                }
            } else Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                when {
                    tracks.isEmpty() && status != null && (!liked || authenticated) ->
                        StatusLine(status, loading = { LoadingTracks(it) }) { s.retry++ }
                    needle.isNotEmpty() -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Label("没有匹配的曲目", MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { query = "" }) { Text("清除筛选") }
                    }
                    liked && !authenticated -> Button(onClick = s::requestLogin) { Text("登录后查看喜欢的音乐") }
                    else -> StatusLine(status ?: if (liked) "点歌曲的爱心，收藏到这里" else "播放过的歌曲会出现在这里") { s.retry++ }
                }
            }
        }
    }
}


private fun historyDay(day: LocalDate?, today: LocalDate): String = when (day) {
    null -> "其他播放记录"
    today -> "今天"
    today.minus(1, DateTimeUnit.DAY) -> "昨天"
    else -> if (day.year == today.year) "${day.month.ordinal + 1}月${day.day}日" else "${day.year}年${day.month.ordinal + 1}月${day.day}日"
}
