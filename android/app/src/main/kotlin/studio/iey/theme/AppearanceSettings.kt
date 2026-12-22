package studio.iey.theme

import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import studio.iey.navigation.Tab

enum class PlayerTool(val label: String) {
    Together("一起听"), Timer("定时关闭"), Info("音质"), Comments("歌曲评论"),
    Favorite("喜欢"), Queue("待播队列"), Volume("音量"), Settings("播放器显示");

    companion object {
        val defaults = listOf(Favorite, Queue, Comments)

        fun restore(value: String?): List<PlayerTool> {
            if (value == null) return defaults
            val names = value.substringAfter(':').split(',')
            val selected = names.mapNotNull { name -> entries.find { it.name == name } }.distinct()
            if (value.startsWith("v3:")) return selected
            // Earlier builds saved every tool by default and displayed them in a fixed order.
            val legacy = if (value.startsWith("v2:")) selected
                else selected + listOf(Favorite, Queue, Volume)
            val order = listOf(Favorite, Queue, Info, Comments, Together, Timer, Volume)
            return if (legacy.containsAll(order)) defaults else order.filter { it in legacy }
        }
    }
}

enum class LyricAlignment(val label: String, val alignment: TextAlign) {
    Left("左对齐", TextAlign.Left),
    Center("居中", TextAlign.Center),
    Right("右对齐", TextAlign.Right),
}

enum class LyricSize(val label: String, val scale: Float) {
    Small("小", .84f), Standard("标准", 1f), Large("大", 1.24f),
}

enum class ThemeMode(val label: String) {
    System("跟随系统"), Light("浅色"), Dark("深色");

    fun isDark(systemDark: Boolean) = when (this) {
        System -> systemDark
        Light -> false
        Dark -> true
    }

    companion object {
        fun restore(value: String?, legacyDark: Boolean?): ThemeMode =
            entries.firstOrNull { it.name == value } ?: when (legacyDark) {
                true -> Dark
                false -> Light
                null -> System
            }
    }
}

enum class AppPalette(val label: String, val palette: AmbientPalette) {
    Leaf("嫩绿", AmbientPalette(Color(0xff82a443), Color(0xffdb9252))),
    Bamboo("竹青", AmbientPalette(Color(0xff388563), Color(0xffba6b87), Color(0xff91a447))),
    Lagoon("湖青", AmbientPalette(Color(0xff079caa), Color(0xffcd7258))),
    Ocean("海蓝", AmbientPalette(Color(0xff397dc3), Color(0xffd38b47), Color(0xff268c8c))),
    Indigo("靛蓝", AmbientPalette(Color(0xff5459bd), Color(0xffd58a91))),
    Iris("鸢紫", AmbientPalette(Color(0xff8963b5), Color(0xff369e93), Color(0xffb96d97))),
    Rose("蔷薇", AmbientPalette(Color(0xffc44584), Color(0xff538eb9))),
    Coral("珊瑚", AmbientPalette(Color(0xffd65145), Color(0xff499791))),
    Apricot("杏橙", AmbientPalette(Color(0xffc77947), Color(0xff3a8ea6), Color(0xffad6d7e))),
    Amber("琥珀", AmbientPalette(Color(0xffbd910d), Color(0xff8067b3))),
}

data class AppearanceSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val squareArtistPhoto: Boolean = true,
    val systemColors: Boolean = false,
    val highContrastDark: Boolean = false,
    val style: BackgroundStyle = BackgroundStyle.PlayerStageOnly,
    val reducedMotion: Boolean = false,
    val paletteStyle: PaletteStyle = PaletteStyle.Cmf,
    val appPalette: AppPalette = AppPalette.Ocean,
    val customRgb: Int? = null,
    val useCustom: Boolean = false,
    val startupTab: Tab = Tab.Home,
    val lyricSize: LyricSize = LyricSize.Standard,
    val lyricTranslations: Boolean = true,
    val lyricRomanization: Boolean = false,
    val autoResume: Boolean = false,
    val lyricAlignment: LyricAlignment = LyricAlignment.Center,
    val lyricBlur: Boolean = true,
    val showPlayerCredits: Boolean = true,
    val playerTools: List<PlayerTool> = PlayerTool.defaults,
    val showPlayerTools: Boolean = true,
    val showSideLyrics: Boolean = true,
    val lyricWordTiming: Boolean = true,
    val pinnedLists: String = "",
    val compactRail: Boolean = false,
    val syncListens: Boolean = false,
    val lyricOffsets: String = "",
    val openOnLyrics: Boolean = false,
) {
    companion object {
        val startupTabs = Tab.destinations
        internal fun restoredStartup(value: String?) =
            if (value == "Library") Tab.Profile else startupTabs.firstOrNull { it.name == value } ?: Tab.Home
        internal fun restoredLyricSize(value: String?) = LyricSize.entries.firstOrNull { it.name == value } ?: LyricSize.Standard

        internal fun restoredStyle(value: String?) =
            BackgroundStyle.entries.firstOrNull { it.name == value } ?: BackgroundStyle.PlayerStageOnly

        internal fun restoredPalette(value: String?) =
            AppPalette.entries.firstOrNull { it.name == value } ?: AppPalette.Ocean
    }
}

internal class AppearanceStore(private val preferences: SharedPreferences) {
    fun read() = readAppearance(
        { preferences.getString(it, null) }, preferences::getBoolean,
        if (preferences.contains("dark")) preferences.getBoolean("dark", false) else null,
    )

    fun save(settings: AppearanceSettings) {
        val editor = preferences.edit()
        settings.writeAppearance(editor::putString, editor::putBoolean)
        editor.apply()
    }
}

internal fun readAppearance(
    text: (String) -> String?,
    flag: (String, Boolean) -> Boolean,
    legacyDark: Boolean?,
) = AppearanceSettings(
    themeMode = ThemeMode.restore(text("themeMode"), legacyDark),
    style = AppearanceSettings.restoredStyle(text("style")),
    reducedMotion = flag("reducedMotion", false),
    squareArtistPhoto = flag("squareArtistPhoto", true),
    systemColors = flag("systemColors", false),
    highContrastDark = flag("highContrastDark", false),
    paletteStyle = PaletteStyle.restore(text("colorVariant")),
    appPalette = AppearanceSettings.restoredPalette(text("palette")),
    customRgb = text("customRgb")?.toIntOrNull(16)?.takeIf { it in 0..0xffffff },
    useCustom = flag("useCustom", false),
    startupTab = AppearanceSettings.restoredStartup(text("startupTab")),
    lyricSize = AppearanceSettings.restoredLyricSize(text("lyricSize")),
    lyricTranslations = flag("lyricTranslations", true),
    lyricRomanization = flag("lyricRomanization", false),
    compactRail = flag("compactRail", false),
    pinnedLists = text("pinnedLists").orEmpty(),
    syncListens = flag("syncListens", false),
    lyricOffsets = text("lyricOffsets").orEmpty(),
    autoResume = flag("autoResume", false),
    lyricAlignment = text("lyricAlignment")?.let { name -> LyricAlignment.entries.firstOrNull { it.name == name } } ?: LyricAlignment.Center,
    lyricBlur = flag("lyricBlur", true),
    showPlayerCredits = flag("showPlayerCredits", true),
    playerTools = PlayerTool.restore(text("playerTools")),
    showPlayerTools = flag("showPlayerTools", true),
    openOnLyrics = flag("openOnLyrics", false),
    showSideLyrics = flag("showSideLyrics", true),
    lyricWordTiming = flag("lyricWordTiming", true),
)

internal fun AppearanceSettings.writeAppearance(
    text: (String, String) -> Unit,
    flag: (String, Boolean) -> Unit,
) {
    text("themeMode", themeMode.name)
    text("style", style.name)
    flag("reducedMotion", reducedMotion)
    text("palette", appPalette.name)
    text("customRgb", customRgb?.toString(16).orEmpty())
    flag("useCustom", useCustom)
    text("startupTab", startupTab.name)
    text("lyricSize", lyricSize.name)
    flag("lyricTranslations", lyricTranslations)
    flag("lyricRomanization", lyricRomanization)
    flag("squareArtistPhoto", squareArtistPhoto)
    flag("systemColors", systemColors)
    flag("highContrastDark", highContrastDark)
    text("colorVariant", paletteStyle.name)
    flag("compactRail", compactRail)
    text("pinnedLists", pinnedLists)
    flag("syncListens", syncListens)
    text("lyricOffsets", lyricOffsets)
    flag("autoResume", autoResume)
    text("lyricAlignment", lyricAlignment.name)
    flag("lyricBlur", lyricBlur)
    flag("showPlayerCredits", showPlayerCredits)
    text("playerTools", "v3:" + playerTools.joinToString(",") { it.name })
    flag("showPlayerTools", showPlayerTools)
    flag("showSideLyrics", showSideLyrics)
    flag("openOnLyrics", openOnLyrics)
    flag("lyricWordTiming", lyricWordTiming)
}
