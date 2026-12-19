package studio.iey.navigation

import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import studio.iey.theme.DesktopContentEdge
import studio.iey.theme.IeyDensityTokens

// Window posture is independent of the IME and the space occupied by a pinned pane.
internal class WorkspaceLayout(val info: WindowAdaptiveInfo, window: DpSize, mobile: Boolean) {
    val spacious = window.width >= 780.dp && window.height > 540.dp && !info.windowPosture.isTabletop
    val phone = mobile && !spacious
    val landscape = phone && window.height <= 540.dp && window.width > window.height
    val supportsPin = !phone && info.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)

    // Expanding the rail must not force a two-column settings page back to one column.
    fun canExpandRail(workspace: Dp, tokens: IeyDensityTokens, fontScale: Float) = !landscape &&
        workspace - ExpandedRail - DesktopContentEdge - tokens.gutter * 2 >= SettingsColumns * fontScale.coerceAtLeast(1f)

    companion object {
        val CompactRail = 84.dp
        val ExpandedRail = 224.dp
        val PinWidth = 1120.dp
        val SettingsColumns = 720.dp
    }
}
