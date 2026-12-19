package studio.iey.feature

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
    LaunchedEffect(s, s.date, s.feedVersion(Feed.Stats)) { s.loadStats() }
    var allTime by rememberSaveable(s.nickname) { mutableStateOf(false) }
    RestoreSource { allTime = it == "stats/all" }
    val guest = s.isGuest
    val periods = !guest && s.repository is ListeningRankRepository
    val lifetime = periods && allTime
    LaunchedEffect(s, lifetime, s.date, s.nickname, s.feedVersion(Feed.AllTimeRanking)) { if (lifetime) s.loadAllTimeRanking() }
    val ranks = if (lifetime) s.allTimeRanking.orEmpty() else s.weeklyRanking
    val status = s.feedStatus[if (lifetime) Feed.AllTimeRanking else Feed.Stats]
    val weekScroll = rememberLazyListState()
    val lifetimeScroll = rememberLazyListState()
    val scroll = if (lifetime) lifetimeScroll else weekScroll
    val artists = rankedArtists(ranks)
    val artistTitle = if (lifetime) "全部时间　上榜歌手" else "最近 7 天　上榜歌手"
    val progress = scroll.headerProgress
    // Only the content has gutters. Both pinned surfaces span the entire page.
    val content = Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = t.maxContent)
        .fillMaxWidth().padding(horizontal = t.gutter)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().topBarBackground(scrollColor(progress)).testTag("page-toolbar").then(content).heightIn(min = 56.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DetailBack(s)
            Label("听歌统计", androidx.compose.ui.text.lerp(MaterialTheme.typography.headlineLarge, MaterialTheme.typography.titleMedium, progress))
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = minOf(maxWidth, t.maxContent) - t.gutter * 2 >= 780.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            if (guest && ranks.isEmpty()) {
                LazyColumn(Modifier.fillMaxSize().testTag("stats-ranking"), state = scroll,
                    contentPadding = PaddingValues(bottom = inset + t.gutter)) {
                    item {
                        BoxWithConstraints(content) {
                            if (wide) {
                                val chart = (maxWidth - 24.dp) * .56f
                                Box(Modifier.width(chart)) { ListeningWeek(s) }
                                LoginCover(s, Modifier.matchParentSize().padding(start = chart + 24.dp), "歌曲播放排行")
                            } else Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                ListeningWeek(s)
                                LoginCover(s, Modifier.fillMaxWidth(), "歌曲播放排行")
                            }
                        }
                    }
                }
                return@BoxWithConstraints
            }
            ListeningRankList(s, ranks, scroll, lifetime, status, inset + t.gutter, content,
                intro = {
                    if (wide && artists.isNotEmpty()) {
                        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1.12f)) { ListeningWeek(s) }
                                Box(Modifier.weight(1f).padding(20.dp)) { RankingArtists(artists, s, artistTitle) }
                            }
                        }
                    } else Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        ListeningWeek(s)
                        if (artists.isNotEmpty()) RankingArtists(artists, s, artistTitle)
                    }
                    if (!wide && periods) {
                        Label("歌曲播放排行", MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 18.dp))
                    }
                }, filters = {
                    if (wide || !periods) Label("歌曲播放排行", MaterialTheme.typography.titleLarge)
                    if (periods) ConnectedButtonGroup(
                        listOf("最近 7 天", "全部时间"), if (lifetime) 1 else 0,
                        if (wide) Modifier.width(280.dp) else Modifier.fillMaxWidth(),
                        tag = "rank-period",
                    ) { allTime = it == 1 }
                })
        }
    }
}

@Composable
private fun ListeningRankList(s: PlayerState, ranks: List<ListeningRank>, scroll: LazyListState,
    lifetime: Boolean, status: String?, bottom: Dp, content: Modifier, intro: @Composable () -> Unit,
    filters: @Composable () -> Unit) {
    val songs = remember(ranks) { ranks.map { it.track } }
    val source = if (lifetime) "stats/all" else "stats/week"
    LocateSong(scroll, songs, 2)
    LazyColumn(Modifier.fillMaxSize().testTag("stats-ranking"), state = scroll,
        contentPadding = PaddingValues(bottom = bottom), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item(key = "overview") { Column(content.padding(bottom = 6.dp)) { intro() } }
        stickyHeader(key = "period") {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                .background(scrollColor(scroll.headerProgress)).then(content).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { filters() }
        }
        if (ranks.isEmpty()) item(key = "status") {
            Box(content.padding(vertical = 16.dp), contentAlignment = Alignment.CenterStart) {
                when {
                    status != null -> StatusLine(status) { s.retryFeed(if (lifetime) Feed.AllTimeRanking else Feed.Stats) }
                    else -> Label("这个时段还没有上榜歌曲", muted = true)
                }
            }
        }
        itemsIndexed(ranks, key = { index, rank -> "$index/${rank.track.id}" }) { index, entry ->
            val shape = groupedRowShape(index == 0, index == ranks.lastIndex, 20.dp)
            CompactTrackRow(s, songs, index, source,
                content.clip(shape).background(MaterialTheme.colorScheme.surfaceContainer)
                    .testTag("stats-rank-${entry.track.id}"), plays = entry.plays, titleLines = 1)
        }
    }
}

@Composable
internal fun rankedArtists(ranks: List<ListeningRank>) = remember(ranks) {
    ranks.flatMap { it.track.artistRefs.distinctBy(ArtistRef::id) }.groupBy(ArtistRef::id).values
        .sortedByDescending { it.size }.take(3)
}

@Composable
internal fun RankingArtists(artists: List<List<ArtistRef>>, s: PlayerState, title: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(title, MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
        artists.forEach { credits ->
            val artist = credits.first()
            val portrait by produceState<String?>(null, artist.id) { value = s.artistPortrait(artist.id) }
            val sleeve = Sleeve(artist.id, portrait)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).artClickable(sleeve) { s.open("artist/${artist.id}") }
                .heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccountAvatar(portrait, Modifier.size(40.dp), 20.dp, sleeve)
                HoverLabel(artist.name, MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Label("${credits.size} 首上榜", MaterialTheme.typography.bodySmall, muted = true)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ListeningWeek(s: PlayerState, compact: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    if (s.awaitingWeekStats) {
        Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainer) {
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
    val earliestWeek = first?.takeIf { it < monday }
    val current = weeksBack == 0
    val today = if (current) date.dayOfWeek.ordinal else 6
    val secondsByDay = if (current) s.stats.secondsByDay else remember(s, start) { s.storedWeek(start) }
    var selected by rememberSaveable(date.toString(), weeksBack) { mutableStateOf<Int?>(null) }
    val day = selected
    val days = "一二三四五六日"
    Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainer, contentColor = cs.onSurface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 8.dp else 16.dp, vertical = if (compact) 4.dp else 14.dp)) {
            val range = "${start.month.ordinal + 1}月${start.day}日 – ${end.month.ordinal + 1}月${end.day}日"
            val duration = listeningDuration(if (day == null) secondsByDay.sum() else secondsByDay[day])
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (day == null) {
                    val dates = if (earliestWeek == null) range else
                        "${start.month.ordinal + 1}/${start.day} – ${end.month.ordinal + 1}/${end.day}"
                    Label(dates, MaterialTheme.typography.titleSmall, muted = true, modifier = Modifier.testTag("stats-week-range"))
                    if (earliestWeek != null) {
                        QuietIconButton(onClick = { weeksBack++ }, enabled = start > earliestWeek, modifier = Modifier.size(36.dp)
                            .semantics { contentDescription = "上一周" }) { Symbol(Glyph.Back, Modifier.size(18.dp)) }
                        QuietIconButton(onClick = { weeksBack-- }, enabled = !current, modifier = Modifier.size(36.dp)
                            .semantics { contentDescription = "下一周" }) { Symbol(Glyph.Forward, Modifier.size(18.dp)) }
                    }
                } else {
                    val selectedDate = start.plus(day, DateTimeUnit.DAY)
                    Label("${selectedDate.month.ordinal + 1}月${selectedDate.day}日　周${days[day]}",
                        MaterialTheme.typography.titleSmall, muted = true)
                    TextButton(onClick = { selected = null }) { Text("查看全周") }
                }
                Spacer(Modifier.weight(1f))
                Label(duration, if (LocalMobileUi.current) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { contentDescription = "本机播放时长，$duration" })
            }
            val barHeight = if (compact) 76.dp else 72.dp
            val peak = secondsByDay.max().coerceAtLeast(1)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val chartWidth = maxOf(maxWidth, 44.dp * 7)
                Row(Modifier.horizontalScroll(rememberScrollState()).width(chartWidth).selectableGroup()) {
                    secondsByDay.forEachIndexed { index, seconds ->
                        val chosen = index == selected
                        val height by animateDpAsState(
                            barHeight * (seconds.toFloat() / peak), if (s.reduced) snap() else MaterialTheme.motionScheme.defaultSpatialSpec(),
                        )
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (chosen) cs.surfaceContainerHighest else androidx.compose.ui.graphics.Color.Transparent)
                            .selectable(chosen, enabled = index <= today, role = Role.RadioButton) { selected = if (chosen) null else index }
                            .semantics { contentDescription = "星期${days[index]}，${listeningDuration(seconds)}" }
                            .testTag("stats-day-$index").padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Column(Modifier.height(barHeight + 24.dp), verticalArrangement = Arrangement.Bottom,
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
                                    seconds == 0L -> cs.onSurface.copy(alpha = .32f)
                                    chosen -> cs.primary
                                    day == null && seconds == peak -> cs.primary
                                    else -> cs.primary.copy(alpha = .52f)
                                }
                                val width by animateDpAsState(if (seconds == 0L) 5.dp else if (chosen) 28.dp else 19.dp,
                                    MaterialTheme.motionScheme.fastSpatialSpec())
                                if (index <= today) Spacer(Modifier.width(width)
                                    .height(if (seconds == 0L) 4.dp else height.coerceIn(8.dp, barHeight))
                                    .background(bar, CircleShape))
                            }
                            Label(if (current && index == today) "今天" else days[index].toString(), MaterialTheme.typography.labelMedium,
                                color = if (chosen) cs.onSurface else cs.onSurface)
                        }
                    }
                }
            }
        }
    }
}
