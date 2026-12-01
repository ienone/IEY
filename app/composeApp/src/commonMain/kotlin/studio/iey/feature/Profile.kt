package studio.iey.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import studio.iey.navigation.PlayerState
import studio.iey.theme.AppPalette
import studio.iey.theme.BackgroundStyle
import studio.iey.theme.ambientScheme

@Composable
internal fun ProfilePage(s: PlayerState) {
    Label("设置", MaterialTheme.typography.headlineLarge)
    BoxWithConstraints(Modifier.widthIn(max = 960.dp).fillMaxWidth()) {
        if (maxWidth >= 712.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                AccountCard(s, Modifier.weight(.86f), stacked = true)
                AppearanceSection(s, Modifier.weight(1.5f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                AccountCard(s, Modifier.fillMaxWidth(), stacked = false)
                AppearanceSection(s, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun AccountAvatar(avatarUrl: String?, modifier: Modifier, iconSize: Dp) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.clip(CircleShape).background(colors.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(Glyph.Profile, Modifier.size(iconSize), colors.onSecondaryContainer)
        if (LocalRemoteArtwork.current && !avatarUrl.isNullOrBlank()) {
            AsyncImage(avatarUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun AccountCard(s: PlayerState, modifier: Modifier, stacked: Boolean) {
    val colors = MaterialTheme.colorScheme
    val name = s.account?.nickname ?: s.nickname
    val shape = RoundedCornerShape(28.dp)
    val card =
        modifier.testTag("profile-account").clip(shape).background(colors.primaryContainer)
            .then(if (name == null) Modifier.clickable(role = Role.Button, onClick = s::requestLogin) else Modifier)
            .padding(if (stacked) 24.dp else 18.dp)
    val avatar: @Composable () -> Unit = {
        AccountAvatar(s.account?.avatarUrl, Modifier.size(if (stacked) 76.dp else 60.dp).testTag("account-avatar"), if (stacked) 34.dp else 27.dp)
    }
    val identity: @Composable () -> Unit = {
        Label("网易云音乐账号", MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
        Label(name ?: "登录网易云", MaterialTheme.typography.headlineSmall, color = colors.onPrimaryContainer, maxLines = 2)
    }
    if (stacked) {
        Column(card) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                avatar()
                if (name == null) {
                    Spacer(Modifier.weight(1f))
                    Symbol(Glyph.Forward, Modifier.size(22.dp), colors.onPrimaryContainer)
                }
            }
            Spacer(Modifier.height(24.dp))
            identity()
        }
    } else {
        Row(card, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            avatar()
            Column(Modifier.weight(1f)) { identity() }
            if (name == null) Symbol(Glyph.Forward, Modifier.size(22.dp), colors.onPrimaryContainer)
        }
    }
}

@Composable
private fun AppearanceSection(s: PlayerState, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("外观与流光", MaterialTheme.typography.titleLarge)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            AppearanceToggle(
                "深色模式",
                if (s.dark) Glyph.Moon else Glyph.Sun,
                s.dark,
                RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 4.dp, bottomEnd = 4.dp),
            ) { s.dark = it }
            PaletteSelector(s)
            Column(
                Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(4.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Label("背景流光范围", MaterialTheme.typography.titleMedium)
                BoxWithConstraints {
                    val styles = BackgroundStyle.entries
                    if (maxWidth >= 260.dp * LocalDensity.current.fontScale) {
                        ConnectedButtonGroup(styles.map { it.label }, styles.indexOf(s.style)) { s.style = styles[it] }
                    } else {
                        Column(Modifier.selectableGroup()) {
                            styles.forEach { style ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                        .selectable(s.style == style, role = Role.RadioButton) { s.style = style }
                                        .heightIn(min = 48.dp).padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    RadioButton(s.style == style, onClick = null)
                                    Label(style.label, maxLines = 2)
                                }
                            }
                        }
                    }
                }
            }
            AppearanceToggle(
                "减弱背景流动",
                Glyph.Sparkle,
                s.reduced,
                RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 24.dp, bottomEnd = 24.dp),
            ) { s.reduced = it }
        }
    }
}

@Composable
private fun PaletteSelector(s: PlayerState) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(4.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Label("应用配色", MaterialTheme.typography.titleMedium)
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val columns = if (maxWidth >= 264.dp * LocalDensity.current.fontScale) 4 else 2
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AppPalette.entries.chunked(columns).forEach { choices ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (choice in choices) {
                            val selected = s.appPalette == choice
                            val sample = remember(choice, s.dark) { ambientScheme(choice.palette, s.dark) }
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                    .then(if (selected) Modifier.background(colors.primaryContainer) else Modifier)
                                    .selectable(selected, role = Role.RadioButton) { s.appPalette = choice }
                                    .padding(horizontal = 4.dp, vertical = 7.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(Modifier.size(44.dp, 26.dp).clip(CircleShape)) {
                                    Box(
                                        Modifier.weight(1.3f).fillMaxHeight().background(sample.primary),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (selected) CompositionLocalProvider(LocalContentColor provides sample.onPrimary) {
                                            SegmentedButtonDefaults.ActiveIcon()
                                        }
                                    }
                                    Column(Modifier.weight(1f).fillMaxHeight()) {
                                        Spacer(Modifier.weight(1f).fillMaxWidth().background(sample.secondaryContainer))
                                        Spacer(Modifier.weight(1f).fillMaxWidth().background(sample.tertiary))
                                    }
                                }
                                Label(choice.label, MaterialTheme.typography.labelLarge,
                                    color = if (selected) colors.onPrimaryContainer else colors.onSurface)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceToggle(
    name: String,
    icon: Glyph,
    value: Boolean,
    shape: RoundedCornerShape,
    set: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
            .toggleable(value, role = Role.Switch, onValueChange = set)
            .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Symbol(icon, Modifier.size(22.dp), colors.onSurfaceVariant)
        Label(name, MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 2)
        Switch(value, onCheckedChange = null)
    }
}
