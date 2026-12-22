package studio.iey.navigation

import androidx.compose.runtime.*
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import studio.iey.theme.AmbientPalette
import studio.iey.theme.AppearanceSettings
import studio.iey.theme.AppearanceStore

internal class PlayerSettings(private val appearanceStore: AppearanceStore, darkMode: Boolean) {
    private var appearance by mutableStateOf(appearanceStore.read())
    var systemDark by mutableStateOf(darkMode)
    var syncListens by preference(AppearanceSettings::syncListens) { copy(syncListens = it) }

    private val pins = appearance.pinnedLists.split(',').filter { '/' in it }.toMutableStateList()
    fun pinOrder(owner: ULong): Map<ULong, Int> {
        val prefix = "$owner/"
        return buildMap {
            pins.forEachIndexed { rank, key ->
                if (key.startsWith(prefix)) key.removePrefix(prefix).toULongOrNull()?.let { put(it, rank) }
            }
        }
    }
    fun togglePin(owner: ULong, id: ULong) {
        val key = "$owner/$id"
        if (!pins.remove(key)) pins.add(0, key)
        updateAppearance(appearance.copy(pinnedLists = pins.joinToString(",")))
    }

    // Keep edit order across restarts. Resolve the bounded list only on song or offset changes.
    private var offsets by mutableStateOf(appearance.lyricOffsets.split(',').mapNotNull { pair ->
        val id = pair.substringBefore(':').toULongOrNull() ?: return@mapNotNull null
        val offset = pair.substringAfter(':', "").toLongOrNull() ?: return@mapNotNull null
        id to offset.coerceIn(-15000L, 15000L)
    }.takeLast(200))
    fun offset(id: ULong?) = offsets.lastOrNull { it.first == id }?.second ?: 0L

    fun setOffset(id: ULong, value: Long) {
        val others = offsets.filterNot { it.first == id }
        offsets = if (value == 0L) others else others.takeLast(199) + (id to value.coerceIn(-15000L, 15000L))
        updateAppearance(appearance.copy(lyricOffsets = offsets.joinToString(",") { "${it.first}:${it.second}" }))
    }

    var startupTab by preference(AppearanceSettings::startupTab) { copy(startupTab = it) }
    var compactRail by preference(AppearanceSettings::compactRail) { copy(compactRail = it) }

    var lyricSize by preference(AppearanceSettings::lyricSize) { copy(lyricSize = it) }
    var lyricTranslations by preference(AppearanceSettings::lyricTranslations) { copy(lyricTranslations = it) }
    var lyricRomanization by preference(AppearanceSettings::lyricRomanization) { copy(lyricRomanization = it) }
    var autoResume by preference(AppearanceSettings::autoResume) { copy(autoResume = it) }
    var lyricAlignment by preference(AppearanceSettings::lyricAlignment) { copy(lyricAlignment = it) }
    var lyricBlur by preference(AppearanceSettings::lyricBlur) { copy(lyricBlur = it) }
    var showPlayerCredits by preference(AppearanceSettings::showPlayerCredits) { copy(showPlayerCredits = it) }
    var playerTools by preference(AppearanceSettings::playerTools) { copy(playerTools = it) }
    var showPlayerTools by preference(AppearanceSettings::showPlayerTools) { copy(showPlayerTools = it) }
    var openOnLyrics by preference(AppearanceSettings::openOnLyrics) { copy(openOnLyrics = it) }
    var showSideLyrics by preference(AppearanceSettings::showSideLyrics) { copy(showSideLyrics = it) }
    var lyricWordTiming by preference(AppearanceSettings::lyricWordTiming) { copy(lyricWordTiming = it) }
    var squareArtistPhoto by preference(AppearanceSettings::squareArtistPhoto) { copy(squareArtistPhoto = it) }

    var systemColors by preference(AppearanceSettings::systemColors) { copy(systemColors = it) }
    var highContrastDark by preference(AppearanceSettings::highContrastDark) { copy(highContrastDark = it) }
    var themeMode by preference(AppearanceSettings::themeMode) { copy(themeMode = it) }
    val dark get() = themeMode.isDark(systemDark)
    var reduced by preference(AppearanceSettings::reducedMotion) { copy(reducedMotion = it) }
    var style by preference(AppearanceSettings::style) { copy(style = it) }
    var paletteStyle by preference(AppearanceSettings::paletteStyle) { copy(paletteStyle = it) }

    var appPalette by preference(AppearanceSettings::appPalette) { copy(appPalette = it, useCustom = false) }
    val customRgb get() = appearance.customRgb
    val usingCustom get() = appearance.useCustom && customRgb != null
    val basePalette by derivedStateOf {
        val rgb = appearance.customRgb
        if (appearance.useCustom && rgb != null) AmbientPalette(androidx.compose.ui.graphics.Color(rgb or 0xff000000.toInt()))
        else appearance.appPalette.palette
    }
    fun useCustomColor(rgb: Int) {
        updateAppearance(appearance.copy(customRgb = rgb and 0xffffff, useCustom = true))
    }

    // Subscribe each reader to one setting. For example, adjusting lyric timing
    // should not invalidate every row that reads the motion preference.
    private fun <T> preference(
        read: (AppearanceSettings) -> T,
        write: AppearanceSettings.(T) -> AppearanceSettings,
    ) = object : ReadWriteProperty<PlayerSettings, T> {
        private val selected by derivedStateOf(structuralEqualityPolicy()) { read(appearance) }

        override fun getValue(thisRef: PlayerSettings, property: KProperty<*>) = selected

        override fun setValue(thisRef: PlayerSettings, property: KProperty<*>, value: T) {
            updateAppearance(appearance.write(value))
        }
    }

    private fun updateAppearance(settings: AppearanceSettings) {
        if (settings == appearance) return
        appearance = settings
        appearanceStore.save(settings)
    }
}
