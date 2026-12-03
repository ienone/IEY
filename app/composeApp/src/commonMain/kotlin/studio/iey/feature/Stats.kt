package studio.iey.feature

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import studio.iey.data.*
import studio.iey.navigation.Feed
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyDensityTokens

internal fun listeningDuration(seconds: Long): String {
    if (seconds == 0L) return "0 分钟"
    if (seconds < 60L) return "${seconds} 秒"
    val minutes = seconds / 60
    if (minutes < 60) return "${minutes} 分钟"
    val hours = minutes / 60
    return if (minutes % 60 == 0L) "${hours} 小时" else "${hours} 小时 ${minutes % 60} 分钟"
}

@Composable
internal fun ListeningStatsPage(s: PlayerState, t: IeyDensityTokens, inset: Dp) {
    LaunchedEffect(s, s.date, s.retry) { s.loadStats() }
    var allTime by rememberSaveable(s.nickname) { mutableStateOf(false) }
    val guest = s.nickname == null && s.repository is QrLoginRepository
    val periods = !guest && s.repository is ListeningRankRepository
    val lifetime = periods && allTime
    LaunchedEffect(s, lifetime, s.date, s.nickname, s.retry) { if (lifetime) s.loadAllTimeRanking() }
    val ranks = if (lifetime) s.allTimeRanking.orEmpty() else s.weeklyRanking
    val status = s.feedStatus[if (lifetime) Feed.AllTimeRanking else Feed.Stats]
    val weekScroll = rememberLazyListState()
    val lifetimeScroll = rememberLazyListState()
    val scroll = if (lifetime) lifetimeScroll else weekScroll
    val chart: @Composable () -> Unit = { ListeningWeek(s) }
    Column(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DetailBack(s)
            Label("听歌统计", MaterialTheme.typography.headlineLarge)
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 780.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val filters: @Composable () -> Unit = { if (periods) RankPeriod(lifetime) { allTime = it } }
            if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                Column(Modifier.weight(.83f).verticalScroll(rememberScrollState()).padding(bottom = inset + t.gutter),
                    verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    chart()
                    RankingArtists(ranks, s, lifetime)
                }
                Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Label("歌曲播放排行", MaterialTheme.typography.titleLarge)
                    filters()
                    ListeningRankList(s, ranks, scroll, lifetime, guest, status, inset + t.gutter)
                }
            } else ListeningRankList(s, ranks, scroll, lifetime, guest, status, inset + t.gutter,
                intro = { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    chart()
                    RankingArtists(ranks, s, lifetime)
                    Label("歌曲播放排行", MaterialTheme.typography.titleLarge)
                } }, filters = filters.takeIf { periods })
        }
    }
}

@Composable
private fun RankPeriod(lifetime: Boolean, change: (Boolean) -> Unit) {
    SlidingTabs(listOf("最近 7 天", "全部时间"), if (lifetime) 1 else 0, Modifier.widthIn(max = 280.dp).fillMaxWidth(),
        tag = "rank-period") { change(it == 1) }
}

@Composable
internal fun SlidingTabs(labels: List<String>, selected: Int, modifier: Modifier, tag: String? = null, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.clip(CircleShape).background(colors.surfaceContainerHigh).padding(3.dp)) {
        val cell = maxWidth / labels.size
        val left by animateDpAsState(cell * selected, MaterialTheme.motionScheme.defaultSpatialSpec())
        Spacer(Modifier.matchParentSize().wrapContentWidth(Alignment.Start).offset(x = left)
            .width(cell).background(colors.secondaryContainer, CircleShape))
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            labels.forEachIndexed { index, name ->
                Box(Modifier.weight(1f).clip(CircleShape).selectable(index == selected, role = Role.Tab) { select(index) }
                    .then(if (tag != null) Modifier.testTag("$tag-$index") else Modifier).heightIn(min = 40.dp),
                    contentAlignment = Alignment.Center) {
                    Label(name, MaterialTheme.typography.labelLarge,
                        color = if (index == selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ListeningRankList(s: PlayerState, ranks: List<ListeningRank>, scroll: LazyListState,
    lifetime: Boolean, guest: Boolean, status: String?, bottom: Dp, intro: (@Composable () -> Unit)? = null,
    filters: (@Composable () -> Unit)? = null) {
    val songs = remember(ranks) { ranks.map { it.track } }
    val peak = ranks.maxOfOrNull { it.plays }?.coerceAtLeast(1) ?: 1
    val source = if (lifetime) "stats/all" else "stats/week"
    LazyColumn(Modifier.fillMaxSize().testTag("stats-ranking"), state = scroll,
        contentPadding = PaddingValues(bottom = bottom), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (intro != null) item(key = "overview") { Box(Modifier.padding(bottom = 10.dp)) { intro() } }
        if (filters != null) stickyHeader(key = "period") {
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(bottom = 6.dp)) { filters() }
        }
        if (ranks.isEmpty()) item(key = "status") {
            Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.CenterStart) {
                when {
                    guest -> FilledTonalButton(onClick = s::requestLogin) { Text("登录查看听歌排行") }
                    status != null -> StatusLine(status) { s.retry++ }
                    else -> Label("这个时段还没有上榜歌曲", muted = true)
                }
            }
        }
        itemsIndexed(ranks, key = { index, rank -> "$index/${rank.track.id}" }) { index, entry ->
            val song = entry.track
            val colors = MaterialTheme.colorScheme
            val active = s.track?.id == song.id
            val top = if (index == 0) 20.dp else 4.dp
            val end = if (index == ranks.lastIndex) 20.dp else 4.dp
            val shape = RoundedCornerShape(top, top, end, end)
            SongActions(s, song) { menu ->
                Row(Modifier.fillMaxWidth().clip(shape).background(if (active) colors.secondaryContainer else colors.surfaceContainer)
                    .combinedClickable(interactionSource = null, indication = artRipple(song.sleeve), role = Role.Button, onLongClick = menu, onLongClickLabel = "歌曲操作") { s.selectSong(song, songs, source) }
                    .testTag("stats-rank-${song.id}").heightIn(min = 62.dp).padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                        Label((index + 1).toString(), MaterialTheme.typography.titleMedium,
                            color = if (index == 0) colors.primary else colors.onSurfaceVariant)
                    }
                    SongCover(s, song.sleeve, Modifier.size(44.dp), source)
                    Column(Modifier.weight(1f)) {
                        TrackTitle(song.name, s.playing && active, style = MaterialTheme.typography.titleSmall)
                        Label(song.artist, MaterialTheme.typography.bodySmall, muted = true)
                    }
                    Column(Modifier.widthIn(min = 36.dp), horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Label("${entry.plays} 次", MaterialTheme.typography.labelMedium, muted = true)
                        Box(Modifier.width(32.dp).height(3.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
                            Spacer(Modifier.fillMaxHeight().fillMaxWidth((entry.plays.toFloat() / peak).coerceIn(.06f, 1f))
                                .background(colors.secondary, CircleShape))
                        }
                    }
                    SongActionButton(song, menu)
                }
            }
        }
    }
}

@Composable
private fun RankingArtists(ranks: List<ListeningRank>, s: PlayerState, lifetime: Boolean) {
    val artists = remember(ranks) {
        ranks.flatMap { it.track.artistRefs.distinctBy(ArtistRef::id) }.groupBy(ArtistRef::id).values
            .filter { it.size >= 2 }.sortedByDescending { it.size }.take(3)
    }
    if (artists.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(if (lifetime) "全部时间　上榜最多的歌手" else "最近 7 天　上榜最多的歌手", MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
        artists.forEach { credits ->
            val artist = credits.first()
            val portrait by produceState<String?>(null, artist.id) { value = s.artistPortrait(artist.id) }
            val sleeve = Sleeve(artist.id, portrait)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).artClickable(sleeve) { s.open("artist/${artist.id}") }
                .heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccountAvatar(portrait, Modifier.size(40.dp), 20.dp, sleeve)
                Label(artist.name, MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Label("${credits.size} 首上榜", MaterialTheme.typography.bodySmall, muted = true)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ListeningWeek(s: PlayerState) {
    val cs = MaterialTheme.colorScheme
    if (s.awaitingWeekStats) {
        Surface(shape = RoundedCornerShape(28.dp), color = cs.secondaryContainer) {
            Box(Modifier.fillMaxWidth().heightIn(min = 180.dp), contentAlignment = Alignment.Center) {
                LoadingLine("正在读取听歌统计")
            }
        }
        return
    }
    val date = s.date
    val monday = date.minus(date.dayOfWeek.ordinal, DateTimeUnit.DAY)
    val first = remember(s, date) { s.firstListeningDay() }?.let { it.minus(it.dayOfWeek.ordinal, DateTimeUnit.DAY) }
    var weeksBack by rememberSaveable(monday.toString()) { mutableIntStateOf(0) }
    val start = monday.minus(weeksBack * 7, DateTimeUnit.DAY)
    val end = start.plus(6, DateTimeUnit.DAY)
    val current = weeksBack == 0
    val today = if (current) date.dayOfWeek.ordinal else 6
    val secondsByDay = if (current) s.stats.secondsByDay else remember(s, start) { s.storedWeek(start) }
    var selected by rememberSaveable(date.toString(), weeksBack) { mutableStateOf<Int?>(null) }
    val day = selected
    val days = "一二三四五六日"
    Surface(shape = RoundedCornerShape(28.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            val range = "${start.month.ordinal + 1}月${start.day}日 – ${end.month.ordinal + 1}月${end.day}日"
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Label(range, MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).testTag("stats-week-range"))
                if (first != null && first < monday) {
                    IconButton(onClick = { weeksBack++ }, enabled = start > first, modifier = Modifier.size(48.dp)
                        .semantics { contentDescription = "上一周" }) { Symbol(Glyph.Back, Modifier.size(18.dp)) }
                    IconButton(onClick = { weeksBack-- }, enabled = !current, modifier = Modifier.size(48.dp)
                        .semantics { contentDescription = "下一周" }) { Symbol(Glyph.Forward, Modifier.size(18.dp)) }
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 76.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label((if (day != null) "星期${days[day]}" else if (current) "本周" else "当周") + "　本机播放时长",
                        MaterialTheme.typography.labelLarge)
                    Label(listeningDuration(if (day == null) secondsByDay.sum() else secondsByDay[day]),
                        MaterialTheme.typography.headlineLarge, maxLines = 2)
                }
                if (day != null) TextButton(onClick = { selected = null }) { Text(if (current) "本周合计" else "当周合计") }
            }
            val peak = secondsByDay.max().coerceAtLeast(1)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val chartWidth = maxOf(maxWidth, 44.dp * 7)
                Row(Modifier.horizontalScroll(rememberScrollState()).width(chartWidth).selectableGroup()) {
                    secondsByDay.forEachIndexed { index, seconds ->
                        val chosen = index == selected
                        val height by animateDpAsState(
                            72.dp * (seconds.toFloat() / peak), if (s.reduced) snap() else MaterialTheme.motionScheme.defaultSpatialSpec(),
                        )
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (chosen) cs.surfaceContainer else androidx.compose.ui.graphics.Color.Transparent)
                            .selectable(chosen, enabled = index <= today, role = Role.RadioButton) { selected = index }
                            .semantics { contentDescription = "星期${days[index]}，${listeningDuration(seconds)}" }
                            .testTag("stats-day-$index").padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Column(Modifier.height(96.dp), verticalArrangement = Arrangement.Bottom,
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                if (day == null && (current && index == today || seconds > 0L && seconds == peak)) {
                                    val amount = when {
                                        seconds == 0L -> "0分"
                                        seconds >= 3600 -> "${seconds / 3600}时"
                                        seconds >= 60 -> "${seconds / 60}分"
                                        else -> "${seconds}秒"
                                    }
                                    Label(amount, MaterialTheme.typography.labelSmall)
                                }
                                val bar = when {
                                    seconds == 0L -> cs.onSecondaryContainer.copy(alpha = .32f)
                                    chosen -> cs.tertiary
                                    seconds == peak -> cs.primary
                                    else -> cs.secondary
                                }
                                val width by animateDpAsState(if (seconds == 0L) 5.dp else if (chosen) 28.dp else 19.dp,
                                    MaterialTheme.motionScheme.fastSpatialSpec())
                                if (index <= today) Spacer(Modifier.width(width)
                                    .height(if (seconds == 0L) 4.dp else height.coerceIn(8.dp, 72.dp))
                                    .background(bar, CircleShape))
                            }
                            Label(if (current && index == today) "今天" else days[index].toString(), MaterialTheme.typography.labelMedium,
                                color = if (chosen) cs.onSurface else cs.onSecondaryContainer)
                        }
                    }
                }
            }
        }
    }
}
