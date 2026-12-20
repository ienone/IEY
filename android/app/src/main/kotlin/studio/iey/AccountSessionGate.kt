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
import studio.iey.data.Listener
import studio.iey.feature.Glyph
import studio.iey.feature.Symbol
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyTheme

internal class SessionStorageFailure(cause: Exception) : Exception(cause)

internal class SessionUnlockRequired(cause: Exception) : Exception(cause)

private enum class StartupAction { Restore, Unlock, Browse, Login }
private enum class StartupFailure(val title: String) {
    Locked("需要授权才能恢复已保存的账号"), Expired("登录状态已过期"), Storage("无法读取已保存的账号"), Service("暂时无法恢复网易云账号"),
}

@Composable
internal fun AccountSessionGate(
    state: PlayerState,
    loginRequested: Boolean,
    restore: suspend () -> Listener?,
    discardInMemory: suspend () -> Unit,
    unlock: suspend () -> Listener? = restore,
    content: @Composable () -> Unit,
) {
    if (state.sessionChecked) {
        content()
        return
    }
    val session = remember(state) { AccountRestoration(state, loginRequested, restore, discardInMemory, unlock) }
    LaunchedEffect(session) { session.run() }
    session.Content(content)
}

internal class AccountRestoration(
    private val state: PlayerState,
    private val loginRequested: Boolean,
    private val restore: suspend () -> Listener?,
    private val discardInMemory: suspend () -> Unit,
    private val unlock: suspend () -> Listener?,
) {
    private val actions = Channel<StartupAction>(Channel.CONFLATED).apply { trySend(StartupAction.Restore) }
    private var failure by mutableStateOf<StartupFailure?>(null)

    suspend fun run() {
        actions.consumeAsFlow().collectLatest { action ->
            failure = null
            try {
                if (action == StartupAction.Restore || action == StartupAction.Unlock) {
                    val listener = if (action == StartupAction.Unlock) unlock() else restore()
                    if (listener != null) state.signedIn(listener) else if (loginRequested) state.requestLogin()
                } else {
                    // collectLatest has joined the cancelled verification. Invalidate its Rust epoch
                    // without removing locally saved credentials.
                    discardInMemory()
                    if (action == StartupAction.Login) state.requestLogin()
                }
                state.sessionChecked = true
                actions.close()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                failure = when (error) {
                    is BridgeException.InvalidCredentials, is BridgeException.LoginRequired -> StartupFailure.Expired
                    is SessionUnlockRequired -> StartupFailure.Locked
                    is SessionStorageFailure -> StartupFailure.Storage
                    else -> StartupFailure.Service
                }
            }
        }
    }

    @Composable
    fun Content(content: @Composable () -> Unit) {
        if (state.sessionChecked) {
            content()
            return
        }
        IeyTheme(state.basePalette, state.dark, state.reduced, state.paletteStyle, state.highContrastDark) {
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
                                val (action, label) = when (problem) {
                                    StartupFailure.Expired -> StartupAction.Login to "重新登录"
                                    StartupFailure.Locked -> StartupAction.Unlock to "授权恢复"
                                    else -> StartupAction.Restore to "重试"
                                }
                                Button(onClick = { actions.trySend(action) }) { Text(label) }
                            }
                        }
                    }
                }
            }
        }
    }
}
