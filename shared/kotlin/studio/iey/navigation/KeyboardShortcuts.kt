package studio.iey.navigation

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*

internal enum class PlayerShortcut(val title: String, val key: Key, val cap: String, val modified: Boolean = true,
    val navigation: Boolean = false) {
    Back("返回", Key.LeftBracket, "[", navigation = true),
    Forward("前进", Key.RightBracket, "]", navigation = true),
    Search("搜索", Key.K, "K", navigation = true),
    Settings("打开设置", Key.Comma, ",", navigation = true),
    Toggle("播放或暂停", Key.Spacebar, "空格", modified = false),
    Previous("上一首", Key.DirectionLeft, "←"),
    Next("下一首", Key.DirectionRight, "→"),
    Louder("提高音量", Key.DirectionUp, "↑"),
    Quieter("降低音量", Key.DirectionDown, "↓"),
    Collapse("收起播放面板", Key.Escape, "Esc", modified = false),
}

internal class PlaybackKeyboard(val mac: Boolean) {
    val modifierLabel = if (mac) "⌘" else "Ctrl"
    private val pressed = mutableSetOf<Key>()
    private var editor: Any? = null

    fun focusEditor(token: Any, focused: Boolean) {
        if (focused) editor = token else if (token === editor) editor = null
    }

    fun lostWindowFocus() = pressed.clear()

    fun handle(event: KeyEvent, state: PlayerState, preview: Boolean): Boolean {
        if (event.type == KeyEventType.KeyUp) return pressed.remove(event.key)
        if (event.type != KeyEventType.KeyDown || state.loginVisible || state.playlistDestination != null || state.playlistDraft != null ||
            state.commentsTrack != null && !state.paneDocked) return false
        val primary = if (mac) event.isMetaPressed else event.isCtrlPressed
        val alternate = if (mac) event.isCtrlPressed else event.isMetaPressed
        val modified = primary || alternate && event.key == Key.K
        if (alternate && (primary || event.key != Key.K) || event.isAltPressed || event.isShiftPressed) return false
        val command = PlayerShortcut.entries.firstOrNull { it.navigation == preview && it.key == event.key && it.modified == modified }
            ?: return false
        if (!preview && (editor != null || state.track == null && command != PlayerShortcut.Collapse)) return false
        if (command == PlayerShortcut.Collapse && !state.queue && state.pane == null && state.expansionTarget == 0f) return false
        if (!pressed.add(event.key)) return true
        when (command) {
            PlayerShortcut.Back, PlayerShortcut.Forward -> state.navigateHistory(command == PlayerShortcut.Back)
            PlayerShortcut.Search, PlayerShortcut.Settings -> {
                state.expansionTarget = 0f
                if (!state.paneDocked) state.closePane()
                if (command == PlayerShortcut.Search) state.openSearch() else state.showSettings()
            }
            PlayerShortcut.Toggle -> state.togglePlayback()
            PlayerShortcut.Previous -> state.skip(-1)
            PlayerShortcut.Next -> state.skip(1)
            PlayerShortcut.Louder, PlayerShortcut.Quieter -> {
                state.adjustVolume(state.volume + if (command == PlayerShortcut.Louder) .05f else -.05f)
                state.saveVolume()
            }
            PlayerShortcut.Collapse -> when {
                state.queue -> state.queue = false
                state.pane != null -> state.closePane()
                else -> state.expansionTarget = 0f
            }
        }
        return true
    }
}

internal fun PlayerState.canNavigateHistory(back: Boolean): Boolean {
    if (loginVisible || playlistDestination != null || playlistDraft != null) return false
    if (pane != null && !paneDocked) return back && pane == ListeningPane.Queue
    if (expansionTarget != 0f || (currentVisit as? PageVisit.Settings)?.hasLocalDetail == true) return back
    return if (back) canGoBack else canGoForward
}

internal fun PlayerState.navigateHistory(back: Boolean) {
    if (!canNavigateHistory(back)) return
    val settings = currentVisit as? PageVisit.Settings
    when {
        pane == ListeningPane.Queue && !paneDocked -> closePane()
        expansionTarget != 0f -> expansionTarget = 0f
        settings?.hasLocalDetail == true -> settings.selected = null
        back -> goBack()
        else -> goForward()
    }
}

internal val LocalPlaybackKeyboard = staticCompositionLocalOf<PlaybackKeyboard?> { null }

@Composable
internal fun Modifier.editingPlaybackText(): Modifier {
    val keyboard = LocalPlaybackKeyboard.current ?: return this
    val token = remember(keyboard) { Any() }
    DisposableEffect(keyboard, token) { onDispose { keyboard.focusEditor(token, false) } }
    return onFocusChanged { keyboard.focusEditor(token, it.hasFocus) }
}
