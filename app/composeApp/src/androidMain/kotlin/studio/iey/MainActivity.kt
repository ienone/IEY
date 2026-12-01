package studio.iey

import android.content.SharedPreferences
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.core.view.WindowCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import okio.Path.Companion.toOkioPath
import studio.iey.data.FilePlaybackSessions
import studio.iey.data.SearchHistory
import studio.iey.data.SearchHistoryStore
import studio.iey.data.PlaybackMode
import studio.iey.data.PlaybackPreferences
import studio.iey.data.Quality
import studio.iey.navigation.IeyApp
import studio.iey.navigation.PlayerState
import studio.iey.feature.LocalPhotoStatusBar
import studio.iey.theme.AppearanceSettings
import studio.iey.theme.AppearanceStore
import studio.iey.theme.ThemeMode

private class AndroidAppearanceStore(private val preferences: SharedPreferences) : AppearanceStore {
    override fun read() = AppearanceSettings(
        themeMode = ThemeMode.restore(preferences.getString("themeMode", null),
            if (preferences.contains("dark")) preferences.getBoolean("dark", false) else null),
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
            .putString("themeMode", settings.themeMode.name)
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

private class AndroidPlaybackPreferences(private val preferences: SharedPreferences) : PlaybackPreferences {
    override var rememberPosition: Boolean
        get() = preferences.getBoolean("rememberPosition", true)
        set(value) = preferences.edit().putBoolean("rememberPosition", value).apply()
    override var mode: PlaybackMode
        get() = PlaybackMode.restore(preferences.getString("mode", null))
        set(value) = preferences.edit().putString("mode", value.name).apply()
    override var quality: Quality?
        get() = Quality.entries.find { it.name == preferences.getString("quality", null) }
        set(value) = preferences.edit().putString("quality", value?.name).apply()
    override var volume: Float
        get() = preferences.getFloat("volume", 1f)
        set(value) = preferences.edit().putFloat("volume", value).apply()
    override var muted: Boolean
        get() = preferences.getBoolean("muted", false)
        set(value) = preferences.edit().putBoolean("muted", value).apply()
}

class PlayerViewModel(app: Application) : AndroidViewModel(app) {
    val state = PlayerState(
        darkMode = (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES,
        appearanceStore = AndroidAppearanceStore(app.getSharedPreferences("appearance", Context.MODE_PRIVATE)),
        playbackPreferences = AndroidPlaybackPreferences(app.getSharedPreferences("playback", Context.MODE_PRIVATE)),
        searchHistoryStore = AndroidSearchHistory(app.getSharedPreferences("search", Context.MODE_PRIVATE)),
        sessionStore = FilePlaybackSessions(app.noBackupFilesDir.resolve("playback").toOkioPath()),
    )
    fun savePlayback() { viewModelScope.launch { state.savePlaybackOnExit() } }
}

class MainActivity : ComponentActivity() {
    private val player by lazy { ViewModelProvider(this)[PlayerViewModel::class.java] }

    override fun onStop() {
        super.onStop()
        player.savePlayback()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        studio.iey.feature.configureArtworkCache()
        enableEdgeToEdge()
        val player = this.player.state
        setContent {
            val systemDark = isSystemInDarkTheme()
            val dark = player.dark
            val photoUnderIcons = remember { mutableStateOf(false) }
            val setPhotoStatusBar = remember { { photo: Boolean -> photoUnderIcons.value = photo } }
            val darkStatusIcons = !dark && !photoUnderIcons.value
            SideEffect {
                player.systemDark = systemDark
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = darkStatusIcons
                bars.isAppearanceLightNavigationBars = !dark
                if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            }
            CompositionLocalProvider(LocalPhotoStatusBar provides setPhotoStatusBar) { IeyApp(player) }
        }
    }
}
