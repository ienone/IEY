package studio.iey

import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.core.view.WindowCompat
import studio.iey.data.SearchHistory
import studio.iey.data.SearchHistoryStore
import studio.iey.navigation.IeyApp
import studio.iey.navigation.PlayerState
import studio.iey.feature.LocalPhotoStatusBar
import studio.iey.theme.AppearanceSettings
import studio.iey.theme.AppearanceStore

private class AndroidAppearanceStore(private val preferences: SharedPreferences) : AppearanceStore {
    override fun read(defaultDark: Boolean) = AppearanceSettings(
        dark = preferences.getBoolean("dark", defaultDark),
        style = AppearanceSettings.restoredStyle(preferences.getString("style", null)),
        reducedMotion = preferences.getBoolean("reducedMotion", false),
        appPalette = AppearanceSettings.restoredPalette(preferences.getString("palette", null)),
        startupTab = AppearanceSettings.restoredStartup(preferences.getString("startupTab", null)),
        lyricSize = AppearanceSettings.restoredLyricSize(preferences.getString("lyricSize", null)),
        lyricTranslations = preferences.getBoolean("lyricTranslations", true),
        lyricWordTiming = preferences.getBoolean("lyricWordTiming", true),
    )

    override fun save(settings: AppearanceSettings) {
        preferences.edit()
            .putBoolean("dark", settings.dark)
            .putString("style", settings.style.name)
            .putBoolean("reducedMotion", settings.reducedMotion)
            .putString("palette", settings.appPalette.name)
            .putString("startupTab", settings.startupTab.name)
            .putString("lyricSize", settings.lyricSize.name)
            .putBoolean("lyricTranslations", settings.lyricTranslations)
            .putBoolean("lyricWordTiming", settings.lyricWordTiming)
            .apply()
    }
}

private class AndroidSearchHistory(private val preferences: SharedPreferences) : SearchHistoryStore {
    override fun read() = SearchHistory.restore(
        preferences.getBoolean("enabled", true), preferences.getString("terms", "").orEmpty()
    )
    override fun save(value: SearchHistory) {
        preferences.edit().putBoolean("enabled", value.enabled).putString("terms", value.terms.joinToString("\n")).apply()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val player = remember {
                PlayerState(
                    appearanceStore = AndroidAppearanceStore(getSharedPreferences("appearance", MODE_PRIVATE)),
                    searchHistoryStore = AndroidSearchHistory(getSharedPreferences("search", MODE_PRIVATE)),
                )
            }
            val dark = player.dark
            val photoUnderIcons = remember { mutableStateOf(false) }
            val setPhotoStatusBar = remember { { photo: Boolean -> photoUnderIcons.value = photo } }
            val darkStatusIcons = !dark && !photoUnderIcons.value
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = darkStatusIcons
                bars.isAppearanceLightNavigationBars = !dark
                if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            }
            CompositionLocalProvider(LocalPhotoStatusBar provides setPhotoStatusBar) { IeyApp(player) }
        }
    }
}
