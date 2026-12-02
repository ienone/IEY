package studio.iey.feature

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import studio.iey.data.AccountLoginRepository
import studio.iey.data.Quality
import studio.iey.data.QrLoginRepository
import studio.iey.navigation.PlayerState
import studio.iey.navigation.LocalPlaybackKeyboard
import studio.iey.navigation.PlayerShortcut
import studio.iey.navigation.Tab
import studio.iey.theme.*

internal enum class SettingsPane(val route: String, val title: String, val icon: Glyph) {
    Appearance("settings/appearance", "外观与动效", Glyph.Sun),
    Lyrics("settings/lyrics", "歌词显示", Glyph.Lyrics),
    Playback("settings/playback", "启动与播放", Glyph.Play),
    Player("settings/player", "播放器与系统", Glyph.Radio),
    History("settings/search", "历史记录", Glyph.History),
    Storage("settings/storage", "存储空间", Glyph.Storage),
    Keyboard("settings/keyboard", "键盘快捷键", Glyph.Keyboard),
}

@Composable
internal fun ListenerPage(s: PlayerState, compact: Boolean) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("我的", MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
            if (compact) Action(Glyph.Settings, "设置", { s.open("settings") }, ActionTone.Ghost, size = 48.dp)
        }
        Row(Modifier.fillMaxWidth().background(cs.secondaryContainer, RoundedCornerShape(28.dp))
            .padding(22.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            AccountAvatar(s.account?.avatarUrl, Modifier.size(72.dp), 32.dp)
            Column {
                Label(s.nickname ?: "我的音乐空间", MaterialTheme.typography.headlineSmall, color = cs.onSecondaryContainer)
                if (s.nickname == null) TextButton(onClick = s::requestLogin) { Text("登录网易云音乐") }
                else Label("${s.likedCount} 首喜欢的音乐", MaterialTheme.typography.bodyMedium, color = cs.onSecondaryContainer)
            }
        }
        SettingsGroup("我的音乐") {
            libraryLinks.forEachIndexed { index, item ->
                if (index > 0) RowDivider()
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { s.open(item.route) }
                    .heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Symbol(item.icon, Modifier.size(22.dp), cs.primary)
                    Label(item.title, modifier = Modifier.weight(1f))
                    Symbol(Glyph.Forward, Modifier.size(16.dp))
                }
            }
        }
        if (s.libraryPlaylists.isNotEmpty()) {
            SectionTitle("我的歌单") { s.open("userplaylists") }
            for (playlist in s.libraryPlaylists.take(4)) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { s.openPlaylist(playlist) }
                    .padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Artwork(playlist.sleeve, Modifier.size(48.dp), radius = 8.dp, decodePixels = 128)
                    Column { Label(playlist.name); Label("${playlist.trackCount} 首", MaterialTheme.typography.bodySmall, muted = true) }
                }
            }
        }
    }
}

@Composable
internal fun SettingsPage(s: PlayerState, pane: SettingsPane?, t: IeyDensityTokens, dockInset: Dp) {
    val top = if (t.size == SizeClass.Compact) 12.dp else 16.dp
    val bottom = t.gutter + dockInset
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter),
        contentAlignment = Alignment.TopCenter) {
        var currentName by androidx.compose.runtime.saveable.rememberSaveable(pane) {
            mutableStateOf((pane ?: SettingsPane.Appearance).name)
        }
        val current = SettingsPane.valueOf(currentName)
        if (maxWidth >= 720.dp) {
            Row(Modifier.widthIn(max = 960.dp).fillMaxSize().testTag("settings-list"),
                horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.weight(.36f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = top, bottom = bottom)) {
                    SettingsTitle("设置")
                    SettingsIndex(s, current) { currentName = it.name }
                }
                key(current) {
                    Column(Modifier.weight(.64f).fillMaxHeight().testTag("settings-detail")
                        .verticalScroll(rememberScrollState()).padding(top = top, bottom = bottom)) {
                        SettingsTitle(current.title, detail = true)
                        SettingsDetail(s, current)
                    }
                }
            }
        } else {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().testTag("settings-list")
                .verticalScroll(rememberScrollState()).padding(top = top, bottom = bottom)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (pane != null) Action(Glyph.Back, "返回设置", s::pop, ActionTone.Ghost)
                    SettingsTitle(pane?.title ?: "设置")
                }
                if (pane == null) SettingsIndex(s, null) { s.open(it.route) } else SettingsDetail(s, pane)
            }
        }
    }
}

@Composable
private fun SettingsTitle(text: String, detail: Boolean = false) {
    Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
        val type = MaterialTheme.typography
        Label(text, (if (detail) type.headlineSmall else type.headlineLarge).copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.semantics { heading() })
    }
}

@Composable
private fun SettingsIndex(s: PlayerState, selected: SettingsPane?, choose: (SettingsPane) -> Unit) {
    SettingsGroup("账号") { AccountRow(s) }
    SettingsGroup("偏好设置") {
        val keyboard = LocalPlaybackKeyboard.current
        val panes = SettingsPane.entries.filter { it != SettingsPane.Keyboard || keyboard != null }
        for ((index, pane) in panes.withIndex()) {
            if (index > 0) RowDivider()
            val active = selected == pane
            val cs = MaterialTheme.colorScheme
            Row(Modifier.fillMaxWidth()
                .background(if (active) cs.secondaryContainer else cs.surfaceContainer)
                .clickable(role = Role.Button) {
                    if (pane != selected) choose(pane)
                }.semantics { this.selected = active }
                .heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(pane.icon, Modifier.size(23.dp), if (active) cs.onSecondaryContainer else cs.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Label(pane.title, MaterialTheme.typography.titleMedium)
                    val summary = when (pane) {
                        SettingsPane.Player -> "播放页、系统媒体控制与一起听"
                        SettingsPane.History -> if (s.history.persistent) "播放与搜索" else "最近搜索"
                        SettingsPane.Storage -> "封面与头像缓存"
                        SettingsPane.Keyboard -> "桌面播放与导航"
                        SettingsPane.Appearance -> s.themeMode.label + " · " + s.appPalette.label
                        SettingsPane.Lyrics -> s.lyricSize.label + "字号 · " + if (s.lyricTranslations) "显示译文" else "仅原文"
                        SettingsPane.Playback -> (if (s.startupTab == Tab.Library) "音乐库" else s.startupTab.label) +
                            if (s.audio == null) "" else " · " + s.preferredQuality.label
                    }
                    Label(summary, MaterialTheme.typography.bodySmall, muted = true)
                }
                Symbol(Glyph.Forward, Modifier.size(16.dp), cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SettingsDetail(s: PlayerState, pane: SettingsPane) {
    when (pane) {
        SettingsPane.Player -> {
            SettingsGroup("播放页") {
                PlayerLayoutChoices(s)
                RowDivider()
                SwitchRow("启动时优先显示歌词", s.openWithLyrics, "下次启动后，展开播放器时先看歌词") { s.openWithLyrics = it }
            }
            val system = LocalSystemMediaSettings.current
            if (system != null) SettingsGroup("系统媒体控制") {
                if (system.notifications == null) SwitchRow("在控制中心显示播放信息", s.systemMedia,
                    "显示歌曲与封面，支持键盘媒体键和进度控制") { s.systemMedia = it }
                else SettingsAction("系统播放通知", "管理通知栏与锁屏上的媒体控件", system.notifications)
            }
            s.together?.let { session ->
                SettingsGroup("一起听") {
                    SettingsAction("一起听房间", if (session.room == null) "创建房间或加入好友的邀请" else "查看成员与邀请链接", session::open)
                }
            }
        }
        SettingsPane.Storage -> ArtworkStorageSettings()
        SettingsPane.Keyboard -> LocalPlaybackKeyboard.current?.let { keyboard ->
            for (navigation in listOf(false, true)) {
                SettingsGroup(if (navigation) "导航" else "播放控制") {
                    PlayerShortcut.entries.filter { it.navigation == navigation }.forEachIndexed { index, command ->
                        if (index > 0) RowDivider()
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Label(command.title, MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            if (command.modified) KeyboardCap(keyboard.modifierLabel)
                            KeyboardCap(command.cap)
                        }
                    }
                }
            }
        }
        SettingsPane.Appearance -> {
            SettingsGroup("主题") {
                ThemeModeRow(s)
                RowDivider()
                PaletteRow(s)
            }
            SettingsGroup("动效") {
                ChoiceRow("动态背景", BackgroundStyle.entries, s.style, { it.label }) { s.style = it }
                RowDivider()
                SwitchRow("减少动态效果", s.reduced) { s.reduced = it }
            }
        }
        SettingsPane.Lyrics -> {
            val lines = s.verses?.lines.orEmpty()
            val sample = remember(s.track?.id, lines) { lines.firstOrNull { !it.translation.isNullOrBlank() && it.translation != it.text }
                ?: lines.firstOrNull { it.text.isNotBlank() } }
            if (sample != null) {
                SettingsGroup("歌词预览") {
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).padding(20.dp)) {
                        LyricPreviewHeadline(sample.text, s.lyricSize)
                        val translation = sample.translation
                        if (s.lyricTranslations && !translation.isNullOrBlank() && translation != sample.text) {
                            Text(translation, Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onTertiaryContainer,
                                fontSize = (14f * s.lyricSize.scale).sp, lineHeight = (20f * s.lyricSize.scale).sp)
                        }
                    }
                }
            }
            SettingsGroup("排版") {
                LyricChoices(s)
            }
        }
        SettingsPane.History -> {
            if (s.history.persistent) LocalHistorySettings(s)
            SettingsGroup("搜索记录") {
                SwitchRow("保存最近搜索", s.searchHistory.enabled, description = "关闭后清除已保存的搜索词",
                    change = s::setSearchHistoryEnabled)
                if (s.searchHistory.terms.isNotEmpty()) {
                    RowDivider()
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = s::clearSearchHistory)
                        .heightIn(min = 58.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Label("清空搜索记录", MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Label("${s.searchHistory.terms.size} 条", MaterialTheme.typography.bodyMedium, muted = true)
                    }
                }
            }
        }
        SettingsPane.Playback -> {
            SettingsGroup("启动") {
                ChoiceRow("启动时打开", AppearanceSettings.startupTabs, s.startupTab,
                    { if (it == Tab.Library) "音乐库" else it.label }) { s.startupTab = it }
                if (s.canRememberPlayback) {
                    RowDivider()
                    SwitchRow("记住上次播放", s.rememberPosition, "在本机保存队列与进度", s::rememberPlayback)
                    if (s.rememberPosition && s.audio != null) {
                        RowDivider()
                        SwitchRow("启动时继续播放", s.autoResume, "打开应用后从上次停下的位置开始播放") { s.autoResume = it }
                    }
                }
            }
            if (s.audio != null) SettingsGroup("播放") {
                ChoiceRow("首选音质", Quality.entries, s.preferredQuality, { it.label },
                    description = "从下一首歌开始生效", choose = s::preferQuality)
            }
        }
    }
}

@Composable
private fun LocalHistorySettings(s: PlayerState) {
    val history = s.history
    val count = history.value.plays.size
    var confirm by remember(history) { mutableStateOf(false) }
    SettingsGroup("播放记录") {
        if (!history.ready) {
            StatusLine(if (history.readFailed) "加载失败" else "正在读取本机记录") { history.retry++ }
        } else {
            SwitchRow("记录本机播放", history.value.enabled, "按账号保存最近听过的 100 首歌", change = history::enable)
            if (count > 0) {
                RowDivider()
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { confirm = true }
                    .heightIn(min = 58.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("清空本机播放记录", MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Label("$count 首", MaterialTheme.typography.bodyMedium, muted = true)
                }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清空本机播放记录？") },
        text = { Text(if (s.nickname != null) "将清除本机为这个账号保存的 $count 首歌。网易云同步的记录仍会显示。"
            else "将清除本机保存的 $count 首歌。") },
        confirmButton = { TextButton(onClick = { history.clear(); confirm = false }) { Text("清空") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}

@Composable
private fun LyricPreviewHeadline(text: String, size: LyricSize) {
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = (26f * size.scale).sp,
        lineHeight = (34f * size.scale).sp, fontWeight = FontWeight.Bold))
    BalancedText(text, style, MaterialTheme.colorScheme.onTertiaryContainer)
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
internal fun AccountAvatar(avatarUrl: String?, modifier: Modifier, iconSize: Dp) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.clip(CircleShape).background(colors.secondaryContainer), contentAlignment = Alignment.Center) {
        Symbol(Glyph.Profile, Modifier.size(iconSize), colors.onSecondaryContainer)
        if (LocalRemoteArtwork.current && !avatarUrl.isNullOrBlank()) {
            AsyncImage(avatarUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun AccountRow(s: PlayerState) {
    val name = s.account?.nickname ?: s.nickname
    val canLogin = name == null && s.repository is QrLoginRepository
    var confirm by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).testTag("profile-account").padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AccountAvatar(s.account?.avatarUrl, Modifier.size(40.dp).testTag("account-avatar"), 22.dp)
        Column(Modifier.weight(1f)) {
            Label(name ?: if (canLogin) "尚未登录" else "本地曲库", MaterialTheme.typography.titleMedium)
            if (canLogin || name != null) Label("网易云音乐账号", MaterialTheme.typography.bodySmall, muted = true)
        }
        if (canLogin) TextButton(onClick = s::requestLogin) { Text("登录网易云") }
        else if (name != null && s.repository is AccountLoginRepository) {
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

@Composable
private fun ThemeModeRow(s: PlayerState) {
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("theme-mode-row")) {
        val available = maxWidth - 32.dp
        val textScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (available < 300.dp * textScale) {
            ChoiceRow("明暗模式", ThemeMode.entries, s.themeMode, { it.label }) { s.themeMode = it }
            return@BoxWithConstraints
        }
        val groupWidth = 306.dp * textScale
        val stacked = available < groupWidth + 88.dp * textScale
        val chooser: @Composable () -> Unit = {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.width(if (stacked) available else groupWidth)) {
                ThemeMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(selected = s.themeMode == mode, onClick = { s.themeMode = mode },
                        shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                        modifier = Modifier.heightIn(min = 44.dp), contentPadding = PaddingValues(horizontal = 8.dp),
                        label = { Text(mode.label, maxLines = 1) })
                }
            }
        }
        val padding = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        if (stacked) Column(padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label("明暗模式", MaterialTheme.typography.bodyLarge)
            chooser()
        } else Row(padding, horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Label("明暗模式", MaterialTheme.typography.bodyLarge)
            chooser()
        }
    }
}

internal class SystemMediaSettings(val notifications: (() -> Unit)? = null)
internal val LocalSystemMediaSettings = staticCompositionLocalOf<SystemMediaSettings?> { null }

@Composable
private fun SettingsAction(title: String, summary: String, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).heightIn(min = 64.dp)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(title, MaterialTheme.typography.bodyLarge, maxLines = 2)
            Label(summary, MaterialTheme.typography.bodySmall, muted = true, maxLines = 2)
        }
        Symbol(Glyph.Forward, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, description: String? = null, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change)
        .heightIn(min = 58.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp, horizontal = 0.dp)) {
            Label(label, MaterialTheme.typography.bodyLarge, maxLines = 2)
            if (description != null) Label(description, MaterialTheme.typography.bodySmall, muted = true, maxLines = 2)
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun PaletteRow(s: PlayerState) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        val caption: @Composable () -> Unit = {
            Label("应用配色", MaterialTheme.typography.bodyLarge)
        }
        val choices: @Composable () -> Unit = {
            Row(Modifier.selectableGroup()) {
                for (choice in AppPalette.entries) {
                    val selected = s.appPalette == choice
                    val scheme = remember(choice, s.dark) { ambientScheme(choice.palette, s.dark) }
                    Column(Modifier.width(52.dp).clip(RoundedCornerShape(12.dp))
                        .selectable(selected, role = Role.RadioButton) { s.appPalette = choice }
                        .semantics { contentDescription = choice.label }.padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(38.dp).then(if (selected) Modifier.border(2.dp, scheme.primary, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center) {
                            Column(Modifier.size(30.dp).clip(CircleShape)) {
                                Spacer(Modifier.weight(1f).fillMaxWidth().background(scheme.primary))
                                Row(Modifier.weight(1f)) {
                                    Spacer(Modifier.weight(1f).fillMaxHeight().background(scheme.secondary))
                                    Spacer(Modifier.weight(1f).fillMaxHeight().background(scheme.tertiary))
                                }
                            }
                            if (selected) Box(Modifier.size(16.dp).clip(CircleShape).background(scheme.primary),
                                contentAlignment = Alignment.Center) {
                                CompositionLocalProvider(LocalContentColor provides scheme.onPrimary) {
                                    SegmentedButtonDefaults.ActiveIcon()
                                }
                            }
                        }
                        Label(choice.label, MaterialTheme.typography.labelSmall, muted = !selected)
                    }
                }
            }
        }
        if (maxWidth >= 208.dp + 82.dp * LocalDensity.current.fontScale) {
            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                caption()
                choices()
            }
        } else {
            Column {
                caption()
                choices()
            }
        }
    }
}

@Composable
private fun <T> ChoiceRow(label: String, options: List<T>, selected: T, optionLabel: (T) -> String,
    description: String? = null, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { expanded = true }
        .heightIn(min = if (description == null) 58.dp else 66.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Label(label, MaterialTheme.typography.bodyLarge, maxLines = 2)
            if (description != null) Label(description, MaterialTheme.typography.bodyMedium, muted = true, maxLines = 2)
        }
        Box {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(optionLabel(selected), MaterialTheme.typography.bodyMedium, muted = true)
                Symbol(Glyph.Down, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IeyMenu(expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(optionLabel(option)) },
                        trailingIcon = if (selected == option) ({ SegmentedButtonDefaults.ActiveIcon() }) else null,
                        onClick = {
                            choose(option)
                            expanded = false
                        })
                }
            }
        }
    }
}

@Composable
internal fun LyricChoices(s: PlayerState) {
    ChoiceRow("歌词对齐", LyricAlignment.entries, s.lyricAlignment, { it.label }) { s.lyricAlignment = it }
    RowDivider()
    SwitchRow("柔化远处歌词", s.lyricBlur) { s.lyricBlur = it }
    RowDivider()
    ChoiceRow("歌词字号", LyricSize.entries, s.lyricSize, { it.label }) { s.lyricSize = it }
    RowDivider()
    SwitchRow("显示译文", s.lyricTranslations) { s.lyricTranslations = it }
    RowDivider()
    SwitchRow("显示音译", s.lyricRomanization, "有音译时，在原词下方显示读音") { s.lyricRomanization = it }
    RowDivider()
    SwitchRow("逐字高亮", s.lyricWordTiming) { s.lyricWordTiming = it }
}

@Composable
internal fun PlayerLayoutChoices(s: PlayerState) {
    SwitchRow("歌手与专辑", s.showPlayerCredits) { s.showPlayerCredits = it }
    RowDivider()
    SwitchRow("展开辅助按钮", s.showPlayerTools) { s.showPlayerTools = it }
    RowDivider()
    SwitchRow("宽屏并排显示歌词", s.showSideLyrics) { s.showSideLyrics = it }
    if (s.showPlayerTools) {
        RowDivider()
        var menu by remember { mutableStateOf(false) }
        Box {
            SettingsAction("快捷按钮", PlayerTool.entries.filter { it in s.playerTools &&
                (it != PlayerTool.Together || s.together != null) }.joinToString("、") { it.label }.ifEmpty { "全部隐藏" }) { menu = true }
            IeyMenu(menu, { menu = false }) {
                PlayerTool.entries.filter { it != PlayerTool.Together || s.together != null }.forEach { tool ->
                    val checked = tool in s.playerTools
                    DropdownMenuItem(text = { Text(tool.label) }, trailingIcon = { Checkbox(checked, onCheckedChange = null) },
                        onClick = { s.playerTools = if (checked) s.playerTools - tool else s.playerTools + tool })
                }
            }
        }
    }
}
