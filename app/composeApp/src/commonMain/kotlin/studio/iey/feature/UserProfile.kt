package studio.iey.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.IeyDensityTokens

@Composable
internal fun ListenerFacts(details: ListenerDetails, ink: Color) {
    val type = MaterialTheme.typography.labelLarge
    val activity = listOfNotNull(details.level?.let { "Lv.$it" }, details.listenSongs?.let { "听过 $it 首" })
    val social = listOfNotNull(details.follows?.let { "$it 关注" }, details.followers?.let { "$it 粉丝" })
    for (line in listOf(activity, social)) if (line.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            line.forEach { Label(it, type, color = ink) }
        }
    }
}

@Composable
internal fun UserProfilePage(s: PlayerState, visit: PageVisit.Person, t: IeyDensityTokens, inset: Dp) {
    val api = s.repository as? PublicProfiles
    val me = visit.user == s.account?.id
    val cs = MaterialTheme.colorScheme
    val profile = visit.profile?.obj("profile")
    val contact = profile?.contact() ?: visit.seed ?: Correspondent(visit.user, "听友")
    val facts = if (me && s.listenerDetails != null) s.listenerDetails else profile?.let {
        ListenerDetails(it.text("backgroundUrl")?.secureArtwork(), it.text("signature"),
            it.text("follows")?.toUIntOrNull(), it.text("followeds")?.toUIntOrNull(),
            visit.profile?.text("level")?.toUIntOrNull(), visit.profile?.text("listenSongs")?.toUIntOrNull())
    }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(visit, retry) {
        loading = true
        if (api != null) kotlinx.coroutines.coroutineScope {
            if (visit.profile == null && (!me || s.listenerDetails == null)) launch {
                visit.profile = optional { api.publicProfile(visit.user) }?.takeIf { it.obj("profile").id("userId") == visit.user }
            }
            if (!me && visit.lists == null) launch { visit.lists = optional { api.profilePlaylists(visit.user) } }
        }
        loading = false
    }
    val lists = if (me) s.userLists else visit.lists
    var saved by rememberSaveable(visit.user.toString()) { mutableStateOf(false) }
    val created = remember(lists) { lists.orEmpty().filter { it.libraryKind != PlaylistKind.Saved } }
    val collected = remember(lists) { lists.orEmpty().filter { it.libraryKind == PlaylistKind.Saved } }
    val showing = if (saved) collected else created
    Column(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter).testTag("user-profile")) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            DetailBack(s)
            Label(if (me) "我的主页" else "个人主页", MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (!me && s.repository is CompanionRepository) FilledTonalButton({
                s.chatPeer = contact
                s.showPane(ListeningPane.Inbox)
            }) {
                Symbol(Glyph.Comment, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("私信")
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = inset + t.gutter),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(cs.secondaryContainer)) {
                    val url = facts?.backgroundUrl
                    val photo = !url.isNullOrBlank() && LocalRemoteArtwork.current
                    if (photo) {
                        val context = LocalPlatformContext.current
                        AsyncImage(remember(context, url) { profileImage(context, requireNotNull(url), true) }, null,
                            Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                            Color.Black.copy(alpha = .22f), Color.Black.copy(alpha = .8f)))))
                    }
                    val ink = if (photo) Color.White else cs.onSecondaryContainer
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AccountAvatar(contact.avatar, Modifier.size(76.dp).border(2.dp, ink, CircleShape), 32.dp)
                        Label(contact.name, MaterialTheme.typography.headlineSmall, color = ink, maxLines = 2)
                        if (facts != null) ListenerFacts(facts, ink)
                        facts?.signature?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = ink) }
                    }
                }
            }
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (!loading && api != null && (facts == null || lists == null)) item {
                TextButton({ retry++ }) { Text("部分资料加载失败，点此重试") }
            }
            item {
                ConnectedButtonGroup(listOf("创建的歌单 ${created.size}", "收藏的歌单 ${collected.size}"),
                    if (saved) 1 else 0, Modifier.fillMaxWidth().padding(vertical = 12.dp)) { saved = it == 1 }
            }
            if (!loading && showing.isEmpty()) item {
                Label(if (me) "暂无歌单" else "暂无公开歌单", muted = true, modifier = Modifier.padding(16.dp))
            }
            itemsIndexed(showing, key = { _, entry -> entry.id.toString() }) { i, entry ->
                SearchResultRow(entry.name, "${entry.trackCount} 首", Sleeve(entry.id, entry.coverUrl), i, showing.lastIndex) {
                    s.openPlaylist(entry)
                }
            }
        }
    }
}

