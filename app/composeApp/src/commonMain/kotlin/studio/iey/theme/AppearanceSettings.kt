package studio.iey.theme

import androidx.compose.ui.graphics.Color

enum class AppPalette(val label: String, val palette: AmbientPalette) {
    Ocean("海蓝", AmbientPalette(Color(0xff5087c7), Color(0xff689bbf), Color(0xff8dc9c6), Color(0xff354765))),
    Bamboo("竹青", AmbientPalette(Color(0xff458466), Color(0xff90a96c), Color(0xff82b8a5), Color(0xff304e44))),
    Iris("鸢紫", AmbientPalette(Color(0xff9272bd), Color(0xff827cb1), Color(0xffd0a7bc), Color(0xff4c425f))),
    Apricot("杏橙", AmbientPalette(Color(0xffc5744b), Color(0xffd4a06d), Color(0xffc18a91), Color(0xff664b50))),
}

data class AppearanceSettings(
    val dark: Boolean = true,
    val style: BackgroundStyle = BackgroundStyle.PlayerStageOnly,
    val reducedMotion: Boolean = false,
    val appPalette: AppPalette = AppPalette.Ocean,
) {
    companion object {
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
