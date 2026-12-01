@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.consumeAsFlow
import studio.iey.bindings.BridgeException
import studio.iey.feature.Glyph
import studio.iey.feature.Symbol
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyTheme

internal class KeychainReadFailure(cause: Exception) : Exception(cause)

private enum class StartupAction { Restore, Browse, Login }
private enum class StartupFailure(val title: String) {
    Expired("登录状态已过期"), Keychain("无法读取钥匙串中的账号"), Service("暂时无法恢复网易云账号"),
}

@Composable
internal fun DesktopSessionGate(
    state: PlayerState,
    loginRequested: Boolean,
    restore: suspend () -> String?,
    discardInMemory: suspend () -> Unit,
    content: @Composable () -> Unit,
) {
    var ready by remember(state) { mutableStateOf(false) }
    if (ready) {
        content()
        return
    }
    val actions = remember(state) { Channel<StartupAction>(Channel.CONFLATED).apply { trySend(StartupAction.Restore) } }
    var failure by remember(state) { mutableStateOf<StartupFailure?>(null) }
    LaunchedEffect(state) {
        actions.consumeAsFlow().collectLatest { action ->
            failure = null
            try {
                if (action == StartupAction.Restore) {
                    val name = restore()
                    if (name != null) state.signedIn(name) else if (loginRequested) state.requestLogin()
                } else {
                    // collectLatest has joined the cancelled verification. Invalidate its Rust epoch
                    // without removing the user's saved Keychain item.
                    discardInMemory()
                    if (action == StartupAction.Login) state.requestLogin()
                }
                ready = true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                failure = when (error) {
                    is BridgeException.InvalidCredentials, is BridgeException.LoginRequired -> StartupFailure.Expired
                    is KeychainReadFailure -> StartupFailure.Keychain
                    else -> StartupFailure.Service
                }
            }
        }
    }
    IeyTheme(state.appPalette.palette, state.dark, state.reduced) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Box(contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val problem = failure
                    if (problem == null && !state.reduced) LoadingIndicator()
                    else Symbol(if (problem == null) Glyph.Library else Glyph.Info, Modifier.size(42.dp),
                        MaterialTheme.colorScheme.primary)
                    Text(problem?.title ?: "正在恢复网易云账号", style = MaterialTheme.typography.titleLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { actions.trySend(StartupAction.Browse) }) { Text("先逛逛") }
                        if (problem != null) {
                            val expired = problem == StartupFailure.Expired
                            Button(onClick = { actions.trySend(if (expired) StartupAction.Login else StartupAction.Restore) }) {
                                Text(if (expired) "重新登录" else "重试")
                            }
                        }
                    }
                }
            }
        }
    }
}
