@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.blur
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.*
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import studio.iey.data.AccountLoginRepository
import studio.iey.data.Quality
import studio.iey.navigation.PlayerState
import studio.iey.navigation.PageVisit
import studio.iey.navigation.WorkspaceLayout
import studio.iey.navigation.LocalPlaybackKeyboard
import studio.iey.navigation.PlayerShortcut
import studio.iey.theme.*

internal enum class SettingsPane(val route: String, val title: String, val icon: Glyph) {
    Appearance("settings/appearance", "外观与动效", Glyph.Sun),
    Lyrics("settings/lyrics", "歌词显示", Glyph.Lyrics),
    Playback("settings/playback", "启动与播放", Glyph.Play),
    Player("settings/player", "播放器与系统", Glyph.Radio),
    History("settings/search", "历史记录", Glyph.History),
    Storage("settings/storage", "存储空间", Glyph.Storage),
    Keyboard("settings/keyboard", "键盘快捷键", Glyph.Keyboard),
    About("settings/about", "关于", Glyph.Info),
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun SettingsPage(s: PlayerState, visit: PageVisit.Settings, t: IeyDensityTokens, dockInset: Dp) {
    val top = if (t.size == SizeClass.Compact) 12.dp else 16.dp
    val bottom = t.gutter + dockInset
    // A wide preview is not a selection. Only a click or a detail route opens compact detail.
    val selected = visit.selected
    val current = selected ?: SettingsPane.Appearance
    val listScroll = rememberScrollState()
    val details = rememberSaveableStateHolder()
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter),
        contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= WorkspaceLayout.SettingsColumns * LocalDensity.current.fontScale.coerceAtLeast(1f)
        SideEffect { visit.dualPane = wide }
        val localDetail = !wide && visit.pane == null && selected != null
        NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = localDetail && s.currentVisit == visit, onBackCompleted = { visit.selected = null })
        val directive = if (wide) PaneScaffoldDirective.Default.copy(
            maxHorizontalPartitions = 2,
            horizontalPartitionSpacerSize = 28.dp,
            defaultPanePreferredWidth = (minOf(maxWidth, 960.dp) - 28.dp) * .36f,
        ) else PaneScaffoldDirective.Default
        val role = if (selected == null) ListDetailPaneScaffoldRole.List else ListDetailPaneScaffoldRole.Detail
        ListDetailPaneScaffold(
            directive = directive,
            value = calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions,
                ListDetailPaneScaffoldDefaults.adaptStrategies(), ThreePaneScaffoldDestinationItem(role, selected)),
            modifier = Modifier.widthIn(max = if (wide) 960.dp else 600.dp),
            listPane = {
                if (wide) {
                    Column(Modifier.fillMaxSize().testTag("settings-list").verticalScroll(listScroll)
                        .padding(top = top, bottom = bottom)) {
                        SettingsTitle("设置")
                        SettingsIndex(s, current) { visit.selected = it }
                    }
                } else if (selected == null) CompactSettings(s, null, top, bottom, listScroll)
            },
            detailPane = {
                if (wide || selected != null) details.SaveableStateProvider(current.route) {
                    val scroll = rememberScrollState()
                    if (wide) {
                        Column(Modifier.fillMaxSize().testTag("settings-detail").verticalScroll(scroll)
                            .padding(top = top, bottom = bottom)) {
                            SettingsTitle(current.title, detail = true)
                            Spacer(Modifier.height(12.dp))
                            SettingsDetail(s, current, bottom)
                        }
                    } else CompactSettings(s, current, top, bottom, scroll,
                        localBack = if (localDetail) ({ visit.selected = null }) else null)
                }
            },
        )
    }
}

@Composable
private fun CompactSettings(s: PlayerState, pane: SettingsPane?, top: Dp, bottom: Dp, scroll: ScrollState,
    localBack: (() -> Unit)? = null) {
    val title = pane?.title ?: "设置"
    val distance = with(LocalDensity.current) { 64.dp.toPx() }
    val p = (scroll.value / distance).ease()
    val type = MaterialTheme.typography
    val large = if (LocalDensity.current.fontScale > 1.3f) type.headlineSmall else type.headlineLarge
    Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
        Row(Modifier.fillMaxWidth().topBarBackground(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = p))
            .heightIn(min = 56.dp).padding(horizontal = 8.dp * p),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!LocalToolbarNavigation.current) {
                Action(Glyph.Back, if (localBack != null) "返回设置目录" else "返回", localBack ?: s::pop, ActionTone.Ghost)
            }
            Label(title, androidx.compose.ui.text.lerp(large, type.titleLarge, p).copy(fontWeight = FontWeight.Medium),
                maxLines = 2, modifier = Modifier.semantics { heading() })
        }
        Column(Modifier.fillMaxSize().testTag(if (pane == null) "settings-list" else "settings-detail")
            .verticalScroll(scroll).padding(top = top - 8.dp, bottom = bottom)) {
            if (pane == null) SettingsIndex(s, null) { s.open(it.route) } else SettingsDetail(s, pane, bottom)
        }
    }
}

@Composable
private fun SettingsTitle(text: String, detail: Boolean = false) {
    Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
        val type = MaterialTheme.typography
        Label(text, (if (detail || LocalDensity.current.fontScale > 1.3f) type.headlineSmall else type.headlineLarge).copy(fontWeight = FontWeight.Medium),
            maxLines = 2,
            modifier = Modifier.semantics { heading() })
    }
}

@Composable
private fun SettingsIndex(s: PlayerState, selected: SettingsPane?, choose: (SettingsPane) -> Unit) {
    val keyboard = LocalPlaybackKeyboard.current
    if (selected != null) {
        val cs = MaterialTheme.colorScheme
        Spacer(Modifier.height(16.dp))
        AccountRow(s)
        Spacer(Modifier.height(16.dp))
        SettingsPane.entries.filter { it != SettingsPane.Keyboard || keyboard != null }.forEach { pane ->
            NavigationDrawerItem(label = { Text(pane.title) }, icon = { Symbol(pane.icon) },
                selected = selected == pane, onClick = { choose(pane) },
                colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    selectedContainerColor = cs.secondaryContainer))
        }
        return
    }
    if (s.isGuest) AccountRow(s) else SettingsGroup("账号") { AccountRow(s) }
    val version = LocalBuild.current.version
    val system = s.systemColors && LocalSystemColors.current != null
    SegmentedSettings("偏好设置") {
        for (pane in SettingsPane.entries.filter { it != SettingsPane.Keyboard || keyboard != null }) {
            val summary = when (pane) {
                SettingsPane.Player -> "播放页、系统媒体控制与一起听"
                SettingsPane.History -> if (s.history.persistent) "播放与搜索" else "最近搜索"
                SettingsPane.Storage -> "封面与头像缓存"
                SettingsPane.Keyboard -> "桌面播放与导航"
                SettingsPane.About -> "IEY  " + version
                SettingsPane.Appearance -> if (system) "系统主题色" else listOf(s.themeMode.label, if (s.usingCustom) "自定义" else s.appPalette.label, s.paletteStyle.label).joinToString("　")
                SettingsPane.Lyrics -> listOfNotNull(s.lyricSize.label + "字号", s.lyricAlignment.label,
                    "音译".takeIf { s.lyricRomanization }, "译文".takeIf { s.lyricTranslations }).joinToString("　")
                SettingsPane.Playback -> s.startupTab.label +
                    if (s.audio == null) "" else "　" + s.preferredQuality.label
            }
            item { shapes ->
                SegmentedListItem(selected = false, onClick = { choose(pane) },
                    shapes = shapes, colors = settingsColors(), leadingContent = { Symbol(pane.icon) },
                    supportingContent = { Text(summary) }) { Text(pane.title) }
            }
        }
    }
}

@Composable
private fun SettingsDetail(s: PlayerState, pane: SettingsPane, bottom: Dp) {
    when (pane) {
        SettingsPane.Player -> {
            val desktop = LocalPlaybackKeyboard.current != null
            val wide = supportsSideLyrics()
            SegmentedSettings("播放页") {
                playerLayoutChoices(s, wide, desktop)
                item { shapes ->
                    var editing by remember { mutableStateOf(false) }
                    SegmentedListItem(onClick = { editing = true }, shapes = shapes, colors = settingsColors(),
                        trailingContent = { Symbol(Glyph.Sort) }) { Text("编辑快捷按钮") }
                    if (editing) PlayerToolEditor(s) { editing = false }
                }
            }
            val system = LocalSystemMediaSettings.current
            if (system != null) SegmentedSettings("系统媒体控制") {
                if (system.notifications == null) toggle("在控制中心显示播放信息", s.systemMedia,
                    "显示歌曲与封面，支持键盘媒体键和进度控制") { s.systemMedia = it }
                else action("系统播放通知", "管理通知栏与锁屏上的媒体控件", system.notifications)
            }
            s.together?.let { session ->
                SegmentedSettings("一起听") {
                    action("一起听房间", if (session.room == null) "创建房间或加入好友的邀请" else "查看成员与邀请链接", session::open)
                }
            }
        }
        SettingsPane.About -> AboutSettings()
        SettingsPane.Storage -> ArtworkStorageSettings()
        SettingsPane.Keyboard -> LocalPlaybackKeyboard.current?.let { keyboard ->
            for (navigation in listOf(false, true)) {
                SettingsGroup(if (navigation) "导航" else "播放控制") {
                    PlayerShortcut.entries.filter { it.navigation == navigation }.forEachIndexed { index, command ->
                        if (index > 0) RowDivider()
                        ShortcutRow(command.title, listOfNotNull(keyboard.modifierLabel.takeIf { command.modified }, command.cap))
                    }
                }
            }
            if (keyboard.mac) SettingsGroup("窗口") {
                listOf("关闭窗口" to "W", "最小化" to "M", "切换全屏" to "F", "隐藏应用" to "H", "退出应用" to "Q")
                    .forEachIndexed { index, (title, key) ->
                        if (index > 0) RowDivider()
                        ShortcutRow(title, listOfNotNull(if (key == "F") "⌃" else null, "⌘", key))
                    }
            }
        }
        SettingsPane.Appearance -> {
            AppearancePalette(s, bottom)
            SegmentedSettings("界面与动效") {
                choice("宽屏歌手头图", listOf(true, false), s.squareArtistPhoto,
                    { if (it) "方形头像" else "横版图片" }) { s.squareArtistPhoto = it }
                choice("动态背景", BackgroundStyle.entries, s.style, { it.label },
                    description = if (s.style == BackgroundStyle.FullAmbientFlow) "部分页面和转场仍显示纯色背景" else null,
                    optionContent = { style ->
                        Column {
                            Text(style.label)
                            if (style == BackgroundStyle.FullAmbientFlow) Text("部分页面和转场仍显示纯色背景",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }) { s.style = it }
                toggle("减少动态效果", s.reduced) { s.reduced = it }
            }
        }
        SettingsPane.Lyrics -> {
            LyricPreview(s)
            SegmentedSettings("排版") {
                lyricChoices(s)
            }
        }
        SettingsPane.History -> {
            if (s.history.persistent) LocalHistorySettings(s)
            SegmentedSettings("搜索记录") {
                toggle("保存最近搜索", s.searchHistory.enabled, description = "关闭后清除已保存的搜索词",
                    change = s::setSearchHistoryEnabled)
                if (s.searchHistory.terms.isNotEmpty()) {
                    clearHistory("搜索记录", "已保存 ${s.searchHistory.terms.size} 条搜索记录", "将清除本机保存的搜索词。", s::clearSearchHistory)
                }
            }
        }
        SettingsPane.Playback -> {
            SegmentedSettings("启动") {
                choice("启动时打开", AppearanceSettings.startupTabs, s.startupTab,
                    { it.label }) { s.startupTab = it }
                if (s.canRememberPlayback) {
                    toggle("记住上次播放", s.rememberPosition, "在本机保存队列与进度", s::rememberPlayback)
                    if (s.rememberPosition && s.audio != null) {
                        toggle("启动时继续播放", s.autoResume) { s.autoResume = it }
                    }
                }
            }
            if (s.audio is studio.iey.navigation.EqualizerOutput) EqualizerControls(s)
            if (s.audio != null) SegmentedSettings("播放") {
                choice("首选音质", Quality.entries, s.preferredQuality, { it.label },
                    description = "从下一首歌开始生效", optionContent = { QualityLabel(it) }, choose = s::preferQuality)
            }
        }
    }
}

@Composable
private fun LocalHistorySettings(s: PlayerState) {
    val history = s.history
    val count = history.value.plays.size + history.value.older.size
    SegmentedSettings("播放记录") {
        if (s.repository is studio.iey.data.ListeningServices)
            toggle("同步到网易云", s.syncListens, "歌曲自然播完后同步实际收听时长") { s.syncListens = it }
        if (!history.ready) {
            item { StatusLine(if (history.readFailed) "加载失败" else "正在读取本机记录") { history.retry++ } }
        } else {
            toggle("记录本机播放", history.value.enabled, "按账号保存最近 100 首歌和每首歌的累计播放统计", change = history::enable)
            if (count > 0) {
                clearHistory("本机播放记录", "本机已记录 $count 首歌曲",
                    if (s.nickname != null) "将清除这个账号在本机的播放记录和统计。网易云同步的记录仍会显示。"
                    else "将清除本机保存的播放记录和统计。") { history.clear() }
            }
        }
    }
}

@Composable
internal fun LyricPreview(s: PlayerState) {
    val colors = playbackScheme
    SettingsGroup("歌词预览") {
        BoxWithConstraints(Modifier.fillMaxWidth().background(colors.surfaceContainer)) {
            val compact = maxWidth < 520.dp
            val style = lyricHeadlineStyle(s, compact, pinned = false)
            val padding = if (maxWidth < 360.dp) 10.dp else 20.dp
            // Keep the two phrases and their readings together when the sample wraps.
            val wrap = with(LocalDensity.current) { style.fontSize.toDp() * 9 > maxWidth - padding * 2 }
            val main = buildAnnotatedString {
                append("僕の歌を")
                if (wrap) append("\n")
                val split = length
                append("笑わないで")
                if (s.lyricWordTiming) addStyle(SpanStyle(color = colors.onSurface), split, length)
            }
            val reading = "bo ku no u ta wo" + (if (wrap) "\n" else " ") + "wa ra wa na i de"
            val full = Modifier.fillMaxWidth()
            Column(Modifier.padding(horizontal = padding, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Column {
                    Text(main, full.testTag("lyric-preview-line"), style = style, color = colors.primary)
                    LyricDetails(s, compact, reading, "请不要嘲笑我的歌",
                        colors.onSurface, colors.primary, 1f, modifier = full)
                }
                Column(Modifier.blur(if (s.lyricBlur && !s.reduced) .75.dp else 0.dp)) {
                    Text("僕は　僕は　僕は", full, style = style, color = colors.onSurface.copy(alpha = .8f))
                    // The playful reading belongs only to the settings sample.
                    LyricDetails(s, compact, "bo ku fa bo ku fa bo ku fa", "我啊、我啊、我啊",
                        colors.onSurface, colors.primary, 0f, modifier = full)
                }
            }
        }
    }
}

@Composable
private fun ShortcutRow(title: String, keys: List<String>) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(title, MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        keys.forEach { KeyboardCap(it) }
    }
}

@Composable
private fun KeyboardCap(label: String) {
    val color = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.heightIn(min = 28.dp).widthIn(min = 30.dp).background(color.surfaceContainerHigh, shape)
        .border(1.dp, color.outlineVariant, shape).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Label(label, MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TonalGroup(contentPadding = PaddingValues(0.dp), shape = RoundedCornerShape(20.dp), content = content)
}

@Composable
internal fun RowDivider() {
    HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.surface)
}

@Composable
internal fun AccountAvatar(avatarUrl: String?, modifier: Modifier, iconSize: Dp, sleeve: Sleeve? = null) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.clip(CircleShape).background(colors.secondaryContainer), contentAlignment = Alignment.Center) {
        Symbol(Glyph.Profile, Modifier.size(iconSize), colors.onSecondaryContainer)
        if (LocalRemoteArtwork.current && !avatarUrl.isNullOrBlank()) {
            if (sleeve != null) Artwork(sleeve, Modifier.fillMaxSize(), shape = CircleShape, listTint = true)
            else {
                val context = coil3.compose.LocalPlatformContext.current
                val request = remember(context, avatarUrl) { profileImage(context, avatarUrl, false) }
                AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
    }
}

@Composable
private fun AccountRow(s: PlayerState) {
    val name = s.account?.nickname ?: s.nickname
    if (s.isGuest) {
        LoginCover(s, Modifier.fillMaxWidth().testTag("profile-account"))
        return
    }
    var confirm by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).testTag("profile-account").padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AccountAvatar(s.account?.avatarUrl, Modifier.size(40.dp).testTag("account-avatar"), 22.dp)
        Column(Modifier.weight(1f)) {
            Label(name ?: "本地曲库", MaterialTheme.typography.titleMedium)
            if (name != null) Label("网易云音乐账号", MaterialTheme.typography.bodySmall, muted = true)
        }
        if (name != null && s.repository is AccountLoginRepository) {
            TextButton(onClick = { confirm = true }) { Text("退出登录") }
        }
    }
    if (confirm && name != null) {
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { if (!busy) confirm = false },
            title = { Text("退出登录？") },
            text = {
                Text(if (failed) "本机登录信息未能清除，请重试。"
                    else "将在这台设备上退出「$name」并停止播放。")
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    failed = false
                    scope.launch {
                        try {
                            s.signOut()
                            confirm = false
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(if (busy) "正在退出" else if (failed) "重试" else "退出") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirm = false }) { Text("取消") } },
        )
    }
}

internal class SystemMediaSettings(val notifications: (() -> Unit)? = null)
internal val LocalSystemMediaSettings = staticCompositionLocalOf<SystemMediaSettings?> { null }

@Composable
private fun settingsColors() = ListItemDefaults.segmentedColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
)

// Resolve the first and last shapes after conditional settings have been collected.
internal class SettingsRows {
    val items = mutableListOf<@Composable (ListItemShapes) -> Unit>()
    fun item(content: @Composable (ListItemShapes) -> Unit) { items.add(content) }

    fun action(title: String, summary: String, open: () -> Unit) = item { shapes ->
        SegmentedListItem(onClick = open, shapes = shapes, colors = settingsColors(), supportingContent = { Text(summary) },
            trailingContent = { Symbol(Glyph.Forward) }) { Text(title) }
    }

    fun clearHistory(title: String, count: String, explanation: String, clear: () -> Unit) = item { shapes ->
        var confirm by remember(title) { mutableStateOf(false) }
        val error = MaterialTheme.colorScheme.error
        SegmentedListItem(onClick = { confirm = true }, shapes = shapes, colors = settingsColors(),
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Symbol(Glyph.Discard, Modifier.size(18.dp), error)
                    Text("清空", color = error, style = MaterialTheme.typography.labelLarge)
                }
            }) { Text(count) }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清空$title？") },
            text = { Text(explanation) },
            confirmButton = { TextButton(onClick = { confirm = false; clear() }) { Text("清空", color = error) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
    }

    fun toggle(label: String, checked: Boolean, description: String? = null, change: (Boolean) -> Unit) = item { shapes ->
        // The switch already conveys on/off. Keep adjacent rows visually connected.
        val cs = MaterialTheme.colorScheme
        SegmentedListItem(checked = checked, onCheckedChange = change, shapes = shapes.copy(selectedShape = shapes.shape),
            colors = ListItemDefaults.segmentedColors(containerColor = cs.surfaceContainerHigh,
                selectedContainerColor = cs.surfaceContainerHigh, selectedContentColor = cs.onSurface,
                selectedSupportingContentColor = cs.onSurfaceVariant),
            modifier = Modifier.semantics { role = Role.Switch },
            supportingContent = description?.let { { Text(it) } },
            trailingContent = { Switch(checked, onCheckedChange = null) }) { Text(label) }
    }

    fun <T> choice(label: String, options: List<T>, selected: T, optionLabel: (T) -> String,
        description: String? = null, optionContent: (@Composable (T) -> Unit)? = null, choose: (T) -> Unit) = item { shapes ->
        ChoiceRow(label, options, selected, optionLabel, description, shapes, optionContent, choose)
    }
}

@Composable
internal fun SegmentedSettings(title: String, rows: SettingsRows.() -> Unit) {
    val items = SettingsRows().apply(rows).items
    Text(title, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        items.forEachIndexed { index, item ->
            val shapes = ListItemDefaults.segmentedShapes(index, items.size)
            val single = RoundedCornerShape(20.dp)
            item(if (items.size == 1) shapes.copy(shape = single, selectedShape = single, pressedShape = single) else shapes)
        }
    }
}

@Composable
private fun <T> ChoiceRow(label: String, options: List<T>, selected: T, optionLabel: (T) -> String,
    description: String? = null, shapes: ListItemShapes = ListItemDefaults.shapes(), optionContent: (@Composable (T) -> Unit)?, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 256.dp * LocalDensity.current.fontScale
        val value = optionLabel(selected)
        val supporting = listOfNotNull(description, value.takeIf { stack }).joinToString("\n")
        SegmentedListItem(onClick = { expanded = true }, shapes = shapes, colors = settingsColors(),
            modifier = Modifier.semantics { role = Role.DropdownList },
            supportingContent = if (supporting.isEmpty()) null else ({ Text(supporting) }),
            trailingContent = {
                Box {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!stack) Text(value, style = MaterialTheme.typography.bodyMedium)
                        Symbol(Glyph.Down, Modifier.size(20.dp))
                    }
                    IeyMenu(expanded, onDismissRequest = { expanded = false }) {
                        options.forEach { option ->
                            IeyMenuItem(text = { if (optionContent == null) Text(optionLabel(option)) else optionContent(option) },
                                trailingIcon = if (selected == option) ({ SegmentedButtonDefaults.ActiveIcon() }) else null,
                                onClick = { choose(option); expanded = false })
                        }
                    }
                }
            }) { Text(label) }
    }
}

internal fun SettingsRows.lyricChoices(s: PlayerState) {
    choice("歌词对齐", LyricAlignment.entries, s.lyricAlignment, { it.label }) { s.lyricAlignment = it }
    toggle("柔化远处歌词", s.lyricBlur) { s.lyricBlur = it }
    choice("歌词字号", LyricSize.entries, s.lyricSize, { it.label }) { s.lyricSize = it }
    toggle("显示译文", s.lyricTranslations) { s.lyricTranslations = it }
    toggle("显示音译", s.lyricRomanization) { s.lyricRomanization = it }
    toggle("逐字高亮", s.lyricWordTiming) { s.lyricWordTiming = it }
}

@Composable
internal fun supportsSideLyrics() = !LocalMobileUi.current || LocalSpaciousWindow.current

internal fun SettingsRows.playerLayoutChoices(s: PlayerState, wide: Boolean, desktop: Boolean) {
    if (!wide) item { shapes ->
        SegmentedListItem(selected = false, onClick = { s.openOnLyrics = !s.openOnLyrics },
            shapes = shapes, colors = settingsColors(), supportingContent = {
                ConnectedButtonGroup(listOf("封面", "歌词"), if (s.openOnLyrics) 1 else 0,
                    Modifier.fillMaxWidth().padding(top = 8.dp), tag = "player-start", linkedPress = !s.reduced) { s.openOnLyrics = it == 1 }
            }) { Text("展开播放器时显示") }
    }
    if (desktop)
        toggle("桌面歌词与迷你播放器", s.floatingPlayer) { s.floatingPlayer = it }
    toggle("歌手与专辑", s.showPlayerCredits) { s.showPlayerCredits = it }
    if (wide) toggle("宽屏并排显示歌词", s.showSideLyrics) { s.showSideLyrics = it }

}
