@file:OptIn(androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi::class)

package studio.iey.feature

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

internal val LocalRoomMotion = compositionLocalOf<PanelMotion?> { null }
internal val LocalPaneDocked = compositionLocalOf { false }

@Composable
internal fun ListeningWorkspace(s: PlayerState, layout: WorkspaceLayout, canvas: @Composable BoxWithConstraintsScope.(Boolean, Boolean) -> Unit) {
    val mobile = LocalMobileUi.current
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        val phone = layout.phone
        val canPin = layout.supportsPin && maxWidth >= WorkspaceLayout.PinWidth
        val playerTool = s.playerTool.takeIf { mobile && !phone && s.expansionTarget == 1f && s.pane == null }
        val selected = s.pane?.takeUnless { phone && it == ListeningPane.Queue } ?: playerTool
        val close = {
            if (playerTool != null) s.phonePage = backPage(s.phonePage)
            s.closePane()
        }
        val pinned = selected != null && canPin && s.pinned
        val width = (maxWidth * .30f).coerceIn(360.dp, 456.dp)
        val event = rememberNavigationEventState(NavigationEventInfo.None)
        val drag = event.transitionState.backEvent
        val target = s.inspected ?: s.track
        var previous by remember { mutableStateOf<ListeningPane?>(null) }
        var previousSong by remember { mutableStateOf<TrackSummary?>(null) }
        val visiblePane = selected ?: previous
        val song = if (selected == null) previousSong else target
        val drafts = if (visiblePane == ListeningPane.Comments && song != null) remember(s.accountGeneration, song.id) {
            s.commentDrafts?.takeIf { it.song == song.id } ?: CommentDrafts(song.id)
        } else null
        val replies = selected == ListeningPane.Comments && drafts?.thread != null
        val conversation = selected == ListeningPane.Inbox && s.chatPeer != null
        val back = {
            when {
                replies -> drafts.thread = null
                conversation -> s.chatPeer = null
                else -> close()
            }
        }
        val pull = remember(selected) { SheetPull() }
        val reveal = key(pinned) {
            val finger = if (pull.offset > 0f) 1f - pull.offset / pull.height.coerceAtLeast(1f)
                else drag?.takeUnless { replies || conversation }?.let { 1f - it.progress }
            val position = interactiveFraction(if (selected != null && !pinned) 1f else 0f, finger,
                if (s.reduced) androidx.compose.animation.core.snap() else MaterialTheme.motionScheme.defaultSpatialSpec())
            remember(position) { PanelMotion(position) }
        }
        if (selected != null || !reveal.visible) SideEffect {
            previous = selected
            previousSong = target
            if (selected == ListeningPane.Comments) s.commentDrafts = drafts
        }
        val holder = key(s.accountGeneration) { rememberSaveableStateHolder() }
        val sheet = phone && when (visiblePane) {
            ListeningPane.Room, ListeningPane.Comments -> true
            else -> false
        }
        val main: @Composable ThreePaneScaffoldPaneScope.() -> Unit = {
            BoxWithConstraints(Modifier.fillMaxSize()
                .then(if (!sheet || s.reduced) Modifier else Modifier.graphicsLayer {
                    scaleX = 1f - .045f * reveal.fraction
                    scaleY = scaleX
                }).testTag("listening-main")) {
                val anchored = sheet && visiblePane == ListeningPane.Room && s.roomOrigin != null && !s.reduced
                CompositionLocalProvider(LocalPaneDocked provides pinned,
                    LocalRoomMotion provides if (anchored) reveal else null) {
                    canvas(pinned, !pinned && (selected != null || phone && s.pane == ListeningPane.Queue))
                }
            }
        }
        val partitions = if (pinned) 2 else 1
        val directive = calculatePaneScaffoldDirective(layout.info).copy(
            maxHorizontalPartitions = partitions, maxVerticalPartitions = 1,
            horizontalPartitionSpacerSize = 0.dp, defaultPanePreferredWidth = width,
        )
        val value = calculateThreePaneScaffoldValue(partitions, SupportingPaneScaffoldDefaults.adaptStrategies(), currentDestination = null)
        val sidebar: @Composable BoxScope.() -> Unit = sidebar@{
            val active = visiblePane ?: return@sidebar
            if (selected == null && !reveal.visible) return@sidebar
            if (!pinned) reveal.Scrim("关闭${active.label}", close = close)
            val shape = RoundedCornerShape(ContentCornerRadius)
            val caption = LocalCaptionSize.current
            // The surface extends behind system bars. Only its content takes the
            // union of navigation/IME insets; never pan the whole conversation.
            val origin = s.roomOrigin?.takeIf { active == ListeningPane.Room && !s.reduced && !it.isEmpty }
            val side = Modifier.align(if (sheet) Alignment.BottomCenter else Alignment.CenterEnd)
                .then(if (phone || pinned) Modifier.fillMaxWidth() else Modifier.widthIn(max = 420.dp).fillMaxWidth())
                .then(when {
                    pinned -> Modifier.safeDrawingPadding().padding(end = DesktopContentEdge, bottom = DesktopContentEdge)
                    sheet -> Modifier.statusBarsPadding().padding(top = 42.dp)
                        .then(if (origin != null) Modifier.roomReveal(reveal, origin, pull, playbackScheme.surfaceContainerLow)
                            else Modifier.slidePanel(reveal, true).clip(listeningPanelShape(true)))
                        .pullSheet(pull) {
                            s.roomOrigin = null
                            s.closePane()
                        }
                    phone && active == ListeningPane.Inbox -> Modifier.inboxReveal(reveal, s.inboxOrigin, s.reduced)
                    phone -> Modifier.slidePanel(reveal, false)
                    else -> Modifier.safeDrawingPadding().slidePanel(reveal, false).padding(top = caption.height)
                })
            val safe = if (phone) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime)) else Modifier
            val colors = if (active == ListeningPane.Inbox) MaterialTheme.colorScheme
                else if (song != null && song.id != s.track?.id && s.style != BackgroundStyle.PureTheme &&
                (active == ListeningPane.Comments || active == ListeningPane.Details)) paletteScheme(s.artworkPalette(song.sleeve), s.dark)
                else playbackScheme
            val tabs: @Composable () -> Unit = {
                PaneToolbar(s, active, canPin, pinned, close)
            }
            val roomSheet = sheet && active == ListeningPane.Room
            val lobby = roomSheet && s.together?.room == null
            // Keep the lobby within thumb reach. Let the conversation expand into the full sheet.
            val panel = if (roomSheet && !s.reduced) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val ime = WindowInsets.ime
                val typing by remember(ime, density) { thresholdStateOf { ime.getBottom(density) > 0 } }
                if (typing) side else side.animateContentSize(MaterialTheme.motionScheme.defaultEffectsSpec())
            } else side
            Column(panel) {
                if (pinned) Box(Modifier.padding(end = caption.width)) { tabs() }
                SurfaceTheme(colors) {
                    if (sheet && active == ListeningPane.Comments) Box(Modifier.fillMaxWidth().height(18.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(36.dp, 4.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .45f),
                            RoundedCornerShape(4.dp)))
                    }
                    val content = if (lobby) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
                    Surface(content.testTag("listening-sidebar"),
                        shape = when {
                            pinned -> shape
                            phone -> androidx.compose.ui.graphics.RectangleShape
                            else -> listeningPanelShape(false)
                        }, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(safe) {
                            if (!pinned && !phone) tabs()
                            CompositionLocalProvider(LocalPaneDocked provides pinned) {
                                holder.SaveableStateProvider(active.name) {
                                    when (active) {
                                        ListeningPane.Queue -> QueueContent(s, Modifier.fillMaxSize())
                                        ListeningPane.Room -> RoomContent(s)
                                        ListeningPane.Inbox -> InboxContent(s, phone, drag?.progress.takeIf { conversation })
                                        ListeningPane.Comments -> if (song != null && drafts != null) key(song.id) {
                                            EditableComments(s, drafts) {
                                                SongCommentReader(song, s, drafts.thread, drag, { drafts.thread = it }, back, phone)
                                            }
                                        }
                                        ListeningPane.Lyrics -> if (s.track != null) Lyrics(s, compact = true, pinned = true)
                                        ListeningPane.Details -> if (song != null) {
                                            if (phone) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                Action(Glyph.Back, "关闭歌曲详情", s::closePane, ActionTone.Ghost, size = 48.dp)
                                                Text("歌曲详情", style = MaterialTheme.typography.titleMedium)
                                            }
                                            SongDetails(s, song, Modifier.weight(1f).fillMaxWidth())
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        SupportingPaneScaffold(directive, value, mainPane = main, supportingPane = {
            if (pinned) Box(Modifier.fillMaxSize(), content = sidebar)
        })
        NavigationBackHandler(event, isBackEnabled = mobile && selected != null && (!pinned || replies || conversation || playerTool != null),
            onBackCompleted = back)
        if (!pinned) sidebar()
    }
}

@Composable
private fun PaneToolbar(s: PlayerState, selected: ListeningPane, canPin: Boolean, pinned: Boolean, close: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(DesktopContentTop).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (selected == ListeningPane.Inbox) {
            Crossfade(s.chatPeer, Modifier.weight(1f),
                animationSpec = if (s.reduced) snap() else MaterialTheme.motionScheme.fastEffectsSpec(),
            ) { peer -> InboxHeader(s, peer, docked = pinned) }
        } else {
            val song = s.inspected ?: s.track
            val panes = buildList {
                add(ListeningPane.Queue)
                if (s.track != null) add(ListeningPane.Lyrics)
                if (song != null && !song.id.isDeviceSong) add(ListeningPane.Comments)
                if (s.together != null) add(ListeningPane.Room)
                if (song != null) add(ListeningPane.Details)
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val targetSize = if (canPin) 44.dp else 48.dp
                val expanded = maxWidth >= targetSize * panes.size + 64.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    panes.forEach { pane ->
                        val active = pane == selected
                        val pick = { s.showPane(pane) }
                        if (active && expanded) {
                            FilledTonalButton(onClick = pick, modifier = Modifier.semantics { this.selected = true },
                                contentPadding = PaddingValues(horizontal = 12.dp)) {
                                Symbol(pane.icon, Modifier.size(20.dp), cs.onSecondaryContainer)
                                Spacer(Modifier.width(6.dp))
                                Text(pane.label)
                            }
                        } else BadgedBox(badge = {
                            if (pane == ListeningPane.Room && (s.together?.unread ?: 0) > 0) Badge()
                        }) {
                            Action(pane.icon, pane.label, pick, if (active) ActionTone.Primary else ActionTone.Ghost,
                                size = targetSize, iconSize = 22.dp, modifier = Modifier.semantics { this.selected = active })
                        }
                    }
                }
            }
        }
        if (canPin) PinAction(pinned) { s.pinned = !pinned }
        Action(Glyph.Close, if (selected == ListeningPane.Queue && !pinned) "关闭队列" else "关闭侧栏",
            close, ActionTone.Ghost, size = 48.dp)
    }
}
