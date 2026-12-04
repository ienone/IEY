package studio.iey.feature

import android.os.Build
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView

// A modal has its own window. Commit there once, without scaling the sheet
// during the gesture or forwarding a second back event to the page underneath.
@Composable
internal actual fun SheetBack(onBack: () -> Unit) {
    if (Build.VERSION.SDK_INT < 33) {
        BackHandler(onBack = onBack)
        return
    }
    val current by rememberUpdatedState(onBack)
    val view = LocalView.current
    DisposableEffect(view) {
        val dispatcher = view.findOnBackInvokedDispatcher()
        val callback = OnBackInvokedCallback { current() }
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
        onDispose { dispatcher?.unregisterOnBackInvokedCallback(callback) }
    }
}
