package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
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
            val revision = s.previewRevision
            request({ s.repository.albumDetail(id) }, {
                s.cacheAlbum(id, it, revision)
                visit.detail = it
            }, { status = "专辑加载失败" })
        }
        val release = detail?.entry ?: s.albumPreview?.takeIf { it.id == id }
        val tracks = detail?.tracks.orEmpty()
        val source = "album/$id"
        val gutter = t.gutter
        val sampled = release?.let { s.trackPalette(Sleeve(it.id, it.coverUrl)) }
        val colors = collectionColors(sampled, s.dark)
        SurfaceTheme(colors) {
            LazyColumn(Modifier.fillMaxSize().background(colors.surface).collectionInset(colors).testTag("album-scroll"), horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(bottom = gutter + inset)) {
                item(key = "sleeve") {
                    if (release != null) AlbumHeader(s, t, release, detail, source, colors)
                    else HeaderBack(s)
                }
                if (tracks.isNotEmpty()) {
                    item(key = "tracks") {
                        Label("曲目", MaterialTheme.typography.titleLarge, modifier = Modifier.widthIn(max = t.maxContent).fillMaxWidth()
                            .padding(start = gutter, top = 20.dp, bottom = 8.dp))
                    }
                    itemsIndexed(tracks, key = { index, track -> "$index/${track.id}" }) { index, song ->
                        DetailTrack(s, song, index, tracks, source, t.size == SizeClass.Compact,
                            Modifier.widthIn(max = t.maxContent).padding(horizontal = gutter, vertical = 1.dp), release)
                    }
                } else item {
                    Box(Modifier.fillMaxWidth().padding(gutter), contentAlignment = Alignment.Center) {
                        StatusLine(if (detail == null) status else "暂无曲目", loading = { LoadingTracks(it) }) { retry++ }
                    }
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.AlbumHeader(s: PlayerState, t: IeyDensityTokens, release: CatalogEntry,
    detail: CatalogDetail?, source: String, colors: ColorScheme) {
    val sleeve = Sleeve(release.id, release.coverUrl)
    val data = detail?.tracks.orEmpty()
    val credits = detail?.artistRefs.orEmpty()
    val date = remember(release.publishedMs) { release.publishedMs?.let {
        val d = Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.of("Asia/Shanghai")).date
        "${d.year}年${d.month.ordinal + 1}月${d.day}日"
    } }
    val count = detail?.tracks?.size ?: release.trackCount
    val info = remember(count, data) {
        listOfNotNull(count?.takeIf { it > 0 }?.let { "$it 首" },
            data.sumOf { it.durationMs }.takeIf { it > 0L }?.let { listeningDuration(it / 1000) }).joinToString("　")
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow = maxWidth < 580.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val side = if (narrow) (maxWidth * .31f).coerceAtMost(136.dp)
                else (maxWidth * .27f).coerceIn(136.dp, 164.dp)
            val art: @Composable () -> Unit = {
                Artwork(sleeve, sharedArt("album-art/${release.id}").size(side).testTag("album-cover"), radius = 18.dp,
                    decodePixels = 640, previewUrl = s.albumPreview?.takeIf { it.id == release.id }?.coverUrl,
                    sampleFallback = false, onPalette = { s.cacheTrackPalette(sleeve, it) })
            }
            val details: @Composable () -> Unit = {
                Column {
                    Text(release.name, Modifier.testTag("album-title"), color = colors.onSurface,
                        style = (if (narrow) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall)
                            .copy(fontWeight = FontWeight.Bold))
                    if (release.artists.isNotEmpty()) {
                        val creditHeight = if (LocalMobileUi.current) 44.dp else 34.dp
                        FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.Center) {
                            release.artists.forEach { name ->
                                val artist = credits.firstOrNull { it.name == name }
                                if (artist == null) Box(Modifier.heightIn(min = creditHeight).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
                                    Text(name, color = colors.onSurface, style = MaterialTheme.typography.titleMedium)
                                } else Row(Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "查看歌手主页") {
                                    s.open("artist/${artist.id}")
                                }.heightIn(min = creditHeight).padding(horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(name, color = colors.primary, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        }
                    }
                    if (date != null) Text(date, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
                    if (info.isNotEmpty()) Text(info, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("album-metadata"))
                }
            }
            val actions: @Composable () -> Unit = {
                if (data.isNotEmpty() || s.repository is SavedCatalogRepository) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val current = s.queueSource == source
                        val playing = current && s.playing
                        if (data.isNotEmpty()) Action(if (playing) Glyph.Pause else Glyph.Play,
                            if (playing) "暂停" else if (current) "继续播放" else "播放专辑",
                            { if (current) s.togglePlayback() else s.play(data.first(), data, source) },
                            ActionTone.Primary, size = 48.dp)
                        SaveCatalogButton(s, SavedMedia.Albums, release, colors.onSurface, iconOnly = true)
                        if (data.size > 1) Action(Glyph.Shuffle, "随机播放专辑", {
                            s.startShuffled(data, source)
                        }, tone = ActionTone.Ghost, size = 48.dp, contentColor = colors.onSurface)
                        MusicLinkButton(s, MusicLinkKind.Album, release.id, release.name, colors.onSurface)
                    }
                }
            }
            CollectionHero(s, t, colors, art, actions, details)
    }
}
