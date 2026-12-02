package studio.iey.feature

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.datetime.LocalDate
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.navigation.request
import studio.iey.theme.*

@Composable
internal fun DailyRecommendationPage(s: PlayerState, t: IeyDensityTokens, inset: Dp) {
    val guest = s.repository is QrLoginRepository && s.nickname == null
    val archive = if (guest) null else s.repository as? RecommendationArchive
    var chosen by rememberSaveable(s.nickname, s.date) { mutableStateOf<String?>(null) }
    val day = recordedDate(chosen)
    val past = remember(s.nickname) { mutableStateMapOf<LocalDate, DailySelection>() }
    var revision by remember { mutableIntStateOf(0) }
    var failed by remember(chosen) { mutableStateOf(false) }
    LaunchedEffect(archive, day, revision) {
        if (archive != null && day != null && day !in past) {
            failed = false
            request({ archive.pastSelection(day) }, { past[day] = it }, { failed = true })
        }
    }
    val tracks = if (day == null) s.daily else past[day]?.tracks.orEmpty()
    val reasons = if (day == null) s.dailyReasons else past[day]?.reasons.orEmpty()
    val source = if (day == null) "daily" else "daily/$day"
    val date = if (guest) null else day ?: s.dailyDate
    val title = if (day == null) s.recommendationTitle else "往期推荐"
    val state = key(source) { rememberLazyListState() }
    val pinned by remember(state) { derivedStateOf { state.firstVisibleItemIndex > 0 } }
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        val wide = maxWidth >= 760.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val readingWidth = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Action(Glyph.Back, "返回", s::pop, ActionTone.Ghost, size = 48.dp)
                Box(Modifier.weight(1f)) {
                    Crossfade(pinned, animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()) { show ->
                        if (show) Label(title, MaterialTheme.typography.titleLarge)
                    }
                }
                if (archive != null) ArchiveDates(archive, s.date, day) { chosen = it?.toString() }
                if (guest) TextButton(onClick = s::requestLogin) { Text("登录看每日推荐") }
            }
            LazyColumn(Modifier.fillMaxSize().testTag("recommendation-scroll"), state = state,
                contentPadding = PaddingValues(bottom = inset + t.gutter)) {
                item(key = "edition") {
                    RecommendationCover(s, tracks, date, title, source, readingWidth)
                    Spacer(Modifier.height(if (wide) 18.dp else 10.dp))
                }
                itemsIndexed(tracks, key = { index, song -> "$index/${song.id}" }) { index, song ->
                    Box(Modifier.padding(bottom = 2.dp)) {
                        TrackRow(song, s, t, tracks, source, index == 0, index == tracks.lastIndex,
                            wideColumns = wide, segmented = true, titleColumnWeight = .56f,
                            recommendationReason = reasons[song.id])
                    }
                }
                if (tracks.isEmpty()) item {
                    val loading = if (day == null) s.songsStatus else when {
                        failed -> "往期推荐加载失败"
                        past[day] == null -> "正在加载推荐"
                        else -> "当天没有推荐曲目"
                    }
                    Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                        StatusLine(loading) { if (day == null) s.retry++ else revision++ }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveDates(archive: RecommendationArchive, today: LocalDate, selected: LocalDate?, choose: (LocalDate?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var dates by remember(today, archive) { mutableStateOf<List<LocalDate>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(open, today, archive, retry) {
        if (open && dates == null) {
            failed = false
            request(archive::recommendationDates, { dates = it.filter { date -> date < today } }, { failed = true })
        }
    }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("edition-archive")) {
            Symbol(Glyph.History, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (selected == null) "往期推荐" else "选择日期")
        }
        DropdownMenu(open, { open = false }, modifier = Modifier.widthIn(min = 190.dp).heightIn(max = 360.dp),
            shape = RoundedCornerShape(20.dp)) {
            DropdownMenuItem(text = { Text("今天") }, onClick = { choose(null); open = false },
                trailingIcon = if (selected == null) ({ SegmentedButtonDefaults.ActiveIcon() }) else null)
            HorizontalDivider()
            dates?.forEach { day ->
                DropdownMenuItem(text = { Text("${day.month.ordinal + 1}月${day.day}日  周${"一二三四五六日"[day.dayOfWeek.ordinal]}") },
                    modifier = Modifier.testTag("edition-date-$day"), onClick = { choose(day); open = false },
                    trailingIcon = if (selected == day) ({ SegmentedButtonDefaults.ActiveIcon() }) else null)
            }
            if (dates.isNullOrEmpty()) DropdownMenuItem(
                text = { Text(if (failed) "日期加载失败，重试" else if (dates == null) "正在加载日期" else "暂无往期推荐") },
                enabled = failed, onClick = { retry++ })
        }
    }
}

@Composable
private fun RecommendationCover(s: PlayerState, songs: List<TrackSummary>, day: LocalDate?, title: String, source: String, readingWidth: Dp) {
    val wide = readingWidth >= 760.dp
    val tight = readingWidth < 268.dp
    val coverSongs = remember(songs) {
        songs.asSequence().filter { !it.coverUrl.isNullOrBlank() }.distinctBy { it.albumId ?: it.id }.take(2).toList()
    }
    val colors = MaterialTheme.colorScheme
    val total = remember(songs) { listeningDuration(songs.sumOf { it.durationMs } / 1000) }
    val current = s.queueSource == source && songs.any { it.id == s.track?.id }
    val playing = current && s.playing
    val actions: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { if (current) s.togglePlayback() else songs.firstOrNull()?.let { s.play(it, songs, source) } },
                enabled = songs.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp).testTag("edition-play"),
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary)) {
                Symbol(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text(if (playing) "暂停" else if (current && s.positionMs > 0) "继续播放" else "播放全部")
            }
            if (songs.size > 1) IconButton(onClick = { s.startShuffled(songs, source) },
                modifier = Modifier.size(48.dp).semantics { contentDescription = "随机播放推荐" },
                colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer)) { Symbol(Glyph.Shuffle) }
        }
    }
    Surface(color = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp, bottomStart = 10.dp, bottomEnd = 30.dp)) {
        Column(Modifier.fillMaxWidth().padding(if (wide) 20.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (wide) 22.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (day != null && !tight) {
                    Column(Modifier.background(colors.tertiary, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp,
                        bottomStart = 7.dp, bottomEnd = 26.dp)).padding(horizontal = if (wide) 22.dp else 12.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Label("${day.month.ordinal + 1} 月", MaterialTheme.typography.labelLarge, color = colors.onTertiary)
                        Label(day.day.toString().padStart(2, '0'), (if (wide) MaterialTheme.typography.displayLarge else MaterialTheme.typography.displaySmall)
                            .copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"), color = colors.onTertiary)
                        Label("周${"一二三四五六日"[day.dayOfWeek.ordinal]}", MaterialTheme.typography.labelMedium, color = colors.onTertiary)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (tight && day != null) Label("${day.month.ordinal + 1}月${day.day}日 · 周${"一二三四五六日"[day.dayOfWeek.ordinal]}",
                        MaterialTheme.typography.labelMedium, color = colors.onPrimaryContainer)
                    Label(title, when { wide -> MaterialTheme.typography.displaySmall; tight -> MaterialTheme.typography.titleLarge
                        else -> MaterialTheme.typography.headlineMedium }, color = colors.onPrimaryContainer, maxLines = 2)
                    if (songs.isNotEmpty()) Label("${songs.size} 首 · $total", MaterialTheme.typography.bodyMedium,
                        color = colors.onPrimaryContainer, maxLines = 2)
                    if (!tight) actions()
                }
                val artCount = when { wide -> 2; readingWidth >= 455.dp -> 1; else -> 0 }
                coverSongs.take(artCount).forEachIndexed { index, song ->
                    val shape = if (index == 0) RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomEndPercent = 6, bottomStartPercent = 6)
                        else RoundedCornerShape(topStartPercent = 6, topEndPercent = 6, bottomEndPercent = 50, bottomStartPercent = 50)
                    val album = song.albumId
                    val link = if (album != null) Modifier.clickable(role = Role.Button, onClickLabel = "查看专辑《${song.album}》") {
                        s.openAlbum(CatalogEntry(album, song.album, song.coverUrl))
                    }.semantics { contentDescription = song.album } else Modifier
                    Artwork(song.sleeve, Modifier.size(if (wide) 124.dp else 104.dp).clip(shape).then(link), shape = shape,
                        onPalette = { s.cacheTrackPalette(song.sleeve, it) })
                }
            }
            if (tight) actions()
        }
    }
}
