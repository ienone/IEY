@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

internal val PlaylistGap = 12.dp

@Composable
internal fun playlistMinimumWidth(compact: Boolean): Dp =
    (if (compact) 136.dp else 182.dp) * LocalDensity.current.fontScale.coerceAtLeast(1f)

private fun PlaylistSummary.caption(count: Long): String {
    val kind = when (libraryKind) {
        PlaylistKind.Created -> "自建"
        PlaylistKind.Saved -> "收藏"
        null -> null
    }
    val author = creatorName?.takeIf { it.isNotBlank() && libraryKind != PlaylistKind.Created }
    return listOfNotNull(kind, count.takeIf { it >= 0 }?.let { "$it 首" }, author).joinToString("　")
}

@Composable
internal fun PlaylistCaption(
    list: PlaylistSummary, modifier: Modifier, titleModifier: Modifier = Modifier, count: Long = list.trackCount,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        HoverLabel(list.name, MaterialTheme.typography.titleSmall, maxLines = 2, modifier = titleModifier)
        val detail = list.caption(count)
        if (detail.isNotEmpty()) HoverLabel(detail, MaterialTheme.typography.bodySmall, muted = true)
    }
}

@Composable
internal fun SharedTransitionScope.PlaylistTile(
    list: PlaylistSummary, s: PlayerState, modifier: Modifier, short: Boolean = false,
) {
    val sleeve = list.sleeve
    val card = modifier.clip(RoundedCornerShape(14.dp)).artClickable(sleeve) { s.openPlaylist(list) }
    @Composable fun cover(size: Modifier) {
        Artwork(sleeve, sharedArt("cover${list.id}").then(size).testTag("playlist-art-${list.id}"),
            radius = 14.dp, listTint = true)
    }
    @Composable fun caption(space: Modifier) {
        PlaylistCaption(list, space, sharedArt("title${list.id}").testTag("playlist-title-${list.id}"))
    }
    // Keep the matching title visible above the landscape search keyboard.
    if (short) Row(card, verticalAlignment = Alignment.CenterVertically) {
        cover(Modifier.size(64.dp))
        caption(Modifier.weight(1f).padding(horizontal = 10.dp))
    } else Column(card) {
        cover(Modifier.fillMaxWidth().aspectRatio(1f))
        caption(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 7.dp, bottom = 5.dp))
    }
}

@Composable
internal fun SharedTransitionScope.RecommendedPlaylists(
    s: PlayerState, tag: String, itemTag: String,
) {
    PlaylistShelf(s, s.playlists, "推荐歌单", "playlists", tag, itemTag) { side ->
        StatusLine(s.playlistsStatus, loading = { LoadingPlaylistShelf(it, side) }) { s.playlistsRetry++ }
    }
}

@Composable
internal fun SharedTransitionScope.PlaylistShelf(
    s: PlayerState, lists: List<PlaylistSummary>, title: String, route: String, tag: String, itemTag: String,
    maxSide: Dp = 192.dp, empty: @Composable (Dp) -> Unit,
) {
    val shelf = rememberListShelf(lists.size, s.reduced)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val side = ((maxWidth - 28.dp) / 2.15f).coerceIn(112.dp, maxSide)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(title) { s.open(route) }
            if (lists.isEmpty()) empty(side)
            else LazyRow(Modifier.fillMaxWidth().testTag(tag), state = shelf.scroll,
                flingBehavior = rememberSnapFlingBehavior(shelf.scroll, snapPosition = SnapPosition.Start),
                horizontalArrangement = Arrangement.spacedBy(PlaylistGap)) {
                itemsIndexed(lists, key = { _, list -> list.id.toString() }) { index, list ->
                    PlaylistTile(list, s, Modifier.width(side).then(shelf.item(index)).testTag("$itemTag-${list.id}"))
                }
            }
        }
    }
}
