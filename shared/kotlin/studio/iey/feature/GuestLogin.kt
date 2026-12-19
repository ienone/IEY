package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyDensityTokens

@Composable
internal fun LoginButton(s: PlayerState, label: String, onCover: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = s::requestLogin,
        contentPadding = PaddingValues(horizontal = if (onCover) 18.dp else 14.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (onCover) colors.onPrimaryContainer else colors.primaryContainer,
            contentColor = if (onCover) colors.primaryContainer else colors.onPrimaryContainer,
        ),
    ) { Text(label) }
}

@Composable
internal fun LoginCover(
    s: PlayerState,
    modifier: Modifier,
    title: String? = null,
    subtitle: String? = null,
    tools: Boolean = false,
) {
    val type = MaterialTheme.typography
    Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
        BoxWithConstraints(Modifier.padding(top = if (tools) 56.dp else 0.dp), contentAlignment = Alignment.CenterStart) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val roomy = maxWidth >= 390.dp * scale
            val narrow = maxWidth < 284.dp * scale
            val record = maxWidth >= 244.dp * scale
            if (record) {
                val inset = if (tools) 32.dp else 0.dp
                RecordLabel(Modifier.matchParentSize().padding(
                    start = if (narrow) maxWidth * .26f else 36.dp, top = inset, bottom = inset))
            }
            val vertical = if (title == null) 16.dp else 24.dp
            val textFraction = when { !record -> 1f; narrow -> .65f; else -> .57f }
            Column(Modifier.fillMaxWidth(textFraction)
                .padding(start = if (roomy) 28.dp else 20.dp, end = if (record) 0.dp else 20.dp, top = vertical, bottom = vertical),
                horizontalAlignment = if (record) Alignment.Start else Alignment.CenterHorizontally) {
                if (title != null) {
                    Text(title, Modifier.semantics { heading() },
                        style = if (roomy) type.headlineLarge else type.titleLarge, fontWeight = FontWeight.Bold)
                    if (subtitle != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(subtitle, style = type.bodyMedium)
                    }
                    Spacer(Modifier.height(20.dp))
                }
                LoginButton(s, "登录网易云音乐", onCover = true)
            }
        }
    }
}

@Composable
internal fun GuestCollectionPage(s: PlayerState, title: String, t: IeyDensityTokens, inset: Dp) {
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        val short = maxHeight - inset < 240.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column {
            if (short || !LocalToolbarNavigation.current) {
                Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailBack(s)
                    if (short) Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                }
            }
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = inset),
                contentAlignment = Alignment.Center) {
                LoginCover(s, Modifier.widthIn(max = 520.dp).fillMaxWidth(), title.takeUnless { short })
            }
        }
    }
}
