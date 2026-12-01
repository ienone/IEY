package studio.iey.feature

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
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import studio.iey.data.Quality
import studio.iey.data.QrLoginRepository
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

@Composable
internal fun ProfilePage(s: PlayerState) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().testTag("settings-list")) {
            Label("设置", MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Medium))
            SettingsGroup("账号") { AccountRow(s) }
            SettingsGroup("外观") {
                SwitchRow("深色模式", s.dark, Modifier.testTag("theme-switch")) { s.dark = it }
                RowDivider()
                PaletteRow(s)
                RowDivider()
                ChoiceRow("动态背景", BackgroundStyle.entries, s.style, { it.label }) { s.style = it }
                if (s.style != BackgroundStyle.PureTheme) {
                    RowDivider()
                    SwitchRow("减弱背景动画", s.reduced) { s.reduced = it }
                }
            }
            if (s.audio != null) {
                SettingsGroup("播放") {
                    ChoiceRow("首选音质", Quality.entries, s.preferredQuality, { it.label },
                        description = "从下一首歌开始生效", choose = s::preferQuality)
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TonalGroup(contentPadding = PaddingValues(0.dp), shape = RoundedCornerShape(20.dp), content = content)
}

@Composable
private fun RowDivider() {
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
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).testTag("profile-account").padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AccountAvatar(s.account?.avatarUrl, Modifier.size(40.dp).testTag("account-avatar"), 22.dp)
        Column(Modifier.weight(1f)) {
            Label(name ?: if (canLogin) "尚未登录" else "本地曲库", MaterialTheme.typography.titleMedium)
            if (canLogin || name != null) Label("网易云音乐账号", MaterialTheme.typography.bodySmall, muted = true)
        }
        if (canLogin) TextButton(onClick = s::requestLogin) { Text("登录网易云") }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, switchModifier: Modifier = Modifier, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change)
        .heightIn(min = 58.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(label, MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 2)
        Switch(checked, onCheckedChange = null, modifier = switchModifier)
    }
}

@Composable
private fun PaletteRow(s: PlayerState) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        val caption: @Composable () -> Unit = {
            Column {
                Label("应用配色", MaterialTheme.typography.bodyLarge)
                Label(s.appPalette.label, MaterialTheme.typography.bodySmall, muted = true)
            }
        }
        val choices: @Composable () -> Unit = {
            Row(Modifier.selectableGroup()) {
                for (choice in AppPalette.entries) {
                    val selected = s.appPalette == choice
                    val scheme = remember(choice, s.dark) { ambientScheme(choice.palette, s.dark) }
                    Box(Modifier.size(48.dp).clip(CircleShape)
                        .selectable(selected, role = Role.RadioButton) { s.appPalette = choice }
                        .semantics { contentDescription = choice.label }, contentAlignment = Alignment.Center) {
                        if (selected) Box(Modifier.size(34.dp).border(2.dp, scheme.primary, CircleShape))
                        Box(Modifier.size(25.dp).background(scheme.primary, CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (selected) CompositionLocalProvider(LocalContentColor provides scheme.onPrimary) {
                                SegmentedButtonDefaults.ActiveIcon()
                            }
                        }
                    }
                }
            }
        }
        if (maxWidth >= 192.dp + 100.dp * LocalDensity.current.fontScale) {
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
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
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
