package studio.iey.theme

import androidx.compose.ui.graphics.Color
import studio.iey.navigation.Tab

enum class LyricSize(val label: String, val scale: Float) {
    Small("小", .84f), Standard("标准", 1f), Large("大", 1.24f),
}

enum class AppPalette(val label: String, val palette: AmbientPalette) {
    Ocean("海蓝", AmbientPalette(Color(0xff397dc3), Color(0xff268c8c), Color(0xffd38b47), Color(0xff354765))),
    Bamboo("竹青", AmbientPalette(Color(0xff388563), Color(0xff91a447), Color(0xffba6b87), Color(0xff304e44))),
    Iris("鸢紫", AmbientPalette(Color(0xff8963b5), Color(0xffb96d97), Color(0xff369e93), Color(0xff4c425f))),
    Apricot("杏橙", AmbientPalette(Color(0xffc77947), Color(0xffad6d7e), Color(0xff3a8ea6), Color(0xff664b50))),
}

data class AppearanceSettings(
    val dark: Boolean = true,
    val style: BackgroundStyle = BackgroundStyle.PlayerStageOnly,
    val reducedMotion: Boolean = false,
    val appPalette: AppPalette = AppPalette.Ocean,
    val startupTab: Tab = Tab.Home,
    val lyricSize: LyricSize = LyricSize.Standard,
    val lyricTranslations: Boolean = true,
    val lyricWordTiming: Boolean = true,
) {
    companion object {
        val startupTabs = listOf(Tab.Home, Tab.Discover, Tab.Library)
        internal fun restoredStartup(value: String?) = startupTabs.firstOrNull { it.name == value } ?: Tab.Home
        internal fun restoredLyricSize(value: String?) = LyricSize.entries.firstOrNull { it.name == value } ?: LyricSize.Standard

        internal fun restoredStyle(value: String?) =
            BackgroundStyle.entries.firstOrNull { it.name == value } ?: BackgroundStyle.PlayerStageOnly

        internal fun restoredPalette(value: String?) =
            AppPalette.entries.firstOrNull { it.name == value } ?: AppPalette.Ocean
    }
}

interface AppearanceStore {
    fun read(defaultDark: Boolean): AppearanceSettings
    fun save(settings: AppearanceSettings)
}
