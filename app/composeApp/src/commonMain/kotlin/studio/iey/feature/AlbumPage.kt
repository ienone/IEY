package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.navigation.PageVisit
import studio.iey.navigation.request
import studio.iey.theme.*

@Composable
internal fun SharedTransitionScope.AlbumPage(s: PlayerState, t: IeyDensityTokens, visit: PageVisit.Album, inset: Dp) {
    key(visit) {
        val id = visit.albumId
        val detail = visit.detail
        var status by remember { mutableStateOf("正在加载曲目") }
        var retry by remember { mutableIntStateOf(0) }
        LaunchedEffect(retry) {
            if (visit.detail != null) return@LaunchedEffect
            status = "正在加载曲目"
            request({ s.repository.albumDetail(id) }, { visit.detail = it }, { status = "专辑加载失败" })
        }
        val release = detail?.entry ?: s.albumPreview?.takeIf { it.id == id }
        val tracks = detail?.tracks.orEmpty()
        val source = "album/$id"
        val gutter = t.gutter
        LazyColumn(Modifier.fillMaxSize().testTag("album-scroll"), horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(bottom = gutter + inset)) {
            item(key = "sleeve") {
                if (release != null) AlbumHeader(s, t, release, detail, source)
                else Action(Glyph.Back, "返回", s::pop, ActionTone.Ghost, size = 48.dp)
            }
            if (tracks.isNotEmpty()) {
                item(key = "tracks") {
                    Label("曲目", MaterialTheme.typography.titleLarge, modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth()
                        .padding(start = gutter, top = 20.dp, bottom = 8.dp))
                }
                itemsIndexed(tracks, key = { index, track -> "$index/${track.id}" }) { index, song ->
                    AlbumTrack(s, song, index, tracks.lastIndex, release?.artists.orEmpty(),
                        Modifier.widthIn(max = 900.dp).padding(horizontal = gutter, vertical = 1.dp)) { s.play(song, tracks, source) }
                }
            } else item {
                Box(Modifier.fillMaxWidth().padding(gutter), contentAlignment = Alignment.Center) {
                    StatusLine(if (detail == null) status else "暂无曲目") { retry++ }
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.AlbumHeader(s: PlayerState, t: IeyDensityTokens, release: CatalogEntry,
    detail: CatalogDetail?, source: String) {
    val sleeve = Sleeve(release.id, release.coverUrl)
    var sampled by remember(sleeve) { mutableStateOf<AmbientPalette?>(null) }
    val colors = sampled?.let { remember(it, s.dark) { ambientScheme(it, s.dark) } } ?: MaterialTheme.colorScheme
    val data = detail?.tracks.orEmpty()
    val credits = detail?.artistRefs.orEmpty()
    val date = remember(release.publishedMs) { release.publishedMs?.let {
        val d = Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.of("Asia/Shanghai")).date
        "${d.year}年${d.month.ordinal + 1}月${d.day}日"
    } }
    val count = detail?.tracks?.size ?: release.trackCount
    val info = remember(count, data, date) {
        listOfNotNull(date, count?.takeIf { it > 0 }?.let { "$it 首" },
            data.sumOf { it.durationMs }.takeIf { it > 0L }?.let { listeningDuration(it / 1000) }).joinToString("  ·  ")
    }
    val gutter = t.gutter
    Box(Modifier.fillMaxWidth().background(colors.secondaryContainer), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = 900.dp).fillMaxWidth()) {
            val narrow = maxWidth < 580.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val side = if (narrow) (maxWidth * .42f).coerceIn(128.dp, 172.dp)
                else (maxWidth * .27f).coerceIn(176.dp, 218.dp)
            val art: @Composable () -> Unit = {
                Artwork(sleeve, sharedArt("album-art/${release.id}").size(side).testTag("album-cover"), radius = 8.dp,
                    decodePixels = 640, sampleFallback = false, onPalette = { sampled = it })
            }
            val details: @Composable () -> Unit = {
                Column {
                    Text(release.name, Modifier.testTag("album-title"), color = colors.onSecondaryContainer,
                        style = (if (narrow) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall)
                            .copy(fontWeight = FontWeight.Bold))
                    if (release.artists.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.Center) {
                            release.artists.forEach { name ->
                                val artist = credits.firstOrNull { it.name == name }
                                if (artist == null) Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
                                    Text(name, color = colors.onSecondaryContainer, style = MaterialTheme.typography.titleMedium)
                                } else Row(Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "查看歌手主页") {
                                    s.open("artist/${artist.id}")
                                }.heightIn(min = 44.dp).padding(horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(name, color = colors.primary, style = MaterialTheme.typography.titleMedium)
                                    Symbol(Glyph.Forward, Modifier.size(14.dp), colors.primary)
                                }
                            }
                        }
                    }
                    if (info.isNotEmpty()) Text(info, color = colors.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("album-metadata"))
                    if (data.isNotEmpty() || s.repository is SavedCatalogRepository) {
                        Spacer(Modifier.height(if (narrow) 12.dp else 18.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val current = s.queueSource == source
                            val playing = current && s.playing
                            if (data.isNotEmpty()) Button(onClick = { if (current) s.togglePlayback() else s.play(data.first(), data, source) },
                                modifier = Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.primary, contentColor = colors.onPrimary)) {
                                Symbol(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (playing) "暂停" else if (current) "继续播放" else "播放专辑")
                            }
                            SaveCatalogButton(s, SavedMedia.Albums, release, colors.onSecondaryContainer)
                            if (data.size > 1) Action(Glyph.Shuffle, "随机播放专辑", {
                                s.startShuffled(data, source)
                            }, tone = ActionTone.Ghost, size = 48.dp, contentColor = colors.onSecondaryContainer)
                            MusicLinkButton(s, MusicLinkKind.Album, release.id, release.name, colors.onSecondaryContainer)
                        }
                    }
                }
            }
            if (narrow) Column(Modifier.fillMaxWidth().padding(start = gutter, end = gutter, top = 12.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { art() }
                details()
            } else Row(Modifier.fillMaxWidth().padding(start = gutter + 24.dp, end = gutter, top = 22.dp, bottom = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                art()
                Box(Modifier.weight(1f)) { details() }
            }
            Box(Modifier.align(Alignment.TopStart).padding(4.dp)) {
                Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Ghost, size = 48.dp, contentColor = colors.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun AlbumTrack(s: PlayerState, song: TrackSummary, index: Int, last: Int, credits: List<String>,
    modifier: Modifier, play: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val active = s.track?.id == song.id
    val top = if (index == 0) 20.dp else 4.dp
    val bottom = if (index == last) 20.dp else 4.dp
    SongActions(s, song, modifier) { openMenu ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
            .background(if (active) cs.secondaryContainer else cs.surfaceContainer)
            .combinedClickable(role = Role.Button, onLongClick = openMenu, onLongClickLabel = "歌曲操作", onClick = play).testTag("album-track-${song.id}")
            .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.widthIn(min = 24.dp), contentAlignment = Alignment.Center) {
                if (active && s.playing) Symbol(Glyph.Stats, Modifier.size(18.dp), cs.primary)
                else Text((index + 1).toString(), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = if (active) cs.primary else cs.onSurfaceVariant)
            }
            Column(Modifier.weight(1f)) {
                TrackTitle(song.name, active && s.playing)
                if (song.artists.isNotEmpty() && song.artists != credits) Label(song.artist, MaterialTheme.typography.bodySmall, muted = true)
            }
            TimeLabel(song.seconds)
            SongActionButton(song, openMenu)
        }
    }
}
