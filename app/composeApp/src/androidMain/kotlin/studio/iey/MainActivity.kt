package studio.iey

import android.app.Application
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.lifecycle.lifecycleScope
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.doOnPreDraw
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import studio.iey.bindings.IeyCore
import studio.iey.data.FilePlaybackSessions
import studio.iey.data.PlaybackMode
import studio.iey.data.PlaybackPreferences
import studio.iey.data.Quality
import studio.iey.data.RustIeyRepository
import studio.iey.data.SearchHistory
import studio.iey.data.SearchHistoryStore
import studio.iey.feature.LocalPhotoStatusBar
import studio.iey.feature.LocalMobileUi
import studio.iey.feature.LocalListSampler
import studio.iey.feature.listSamplePainter
import studio.iey.feature.LocalMusicLinks
import studio.iey.feature.MusicLinkAction
import studio.iey.navigation.IeyApp
import studio.iey.navigation.PlayerState
import studio.iey.navigation.followPlayback
import studio.iey.theme.AppearanceSettings
import studio.iey.theme.AppearanceStore
import studio.iey.theme.ThemeMode

private class AndroidAppearanceStore(private val preferences: SharedPreferences) : AppearanceStore {
    override fun read() = AppearanceSettings(
        themeMode = ThemeMode.restore(preferences.getString("themeMode", null),
            if (preferences.contains("dark")) preferences.getBoolean("dark", false) else null),
        style = AppearanceSettings.restoredStyle(preferences.getString("style", null)),
        reducedMotion = preferences.getBoolean("reducedMotion", false),
        squareArtistPhoto = preferences.getBoolean("squareArtistPhoto", true),
        highContrastDark = preferences.getBoolean("highContrastDark", false),
        paletteStyle = studio.iey.theme.PaletteStyle.restore(preferences.getString("colorVariant", null)),
        appPalette = AppearanceSettings.restoredPalette(preferences.getString("palette", null)),
        startupTab = AppearanceSettings.restoredStartup(preferences.getString("startupTab", null)),
        lyricSize = AppearanceSettings.restoredLyricSize(preferences.getString("lyricSize", null)),
        lyricTranslations = preferences.getBoolean("lyricTranslations", true),
        lyricRomanization = preferences.getBoolean("lyricRomanization", false),
        systemMedia = preferences.getBoolean("systemMedia", true),
        openWithLyrics = preferences.getBoolean("openWithLyrics", false),
        compactRail = preferences.getBoolean("compactRail", false),
        pinnedLists = preferences.getString("pinnedLists", "").orEmpty(),
        syncListens = preferences.getBoolean("syncListens", false),
        lyricOffsets = preferences.getString("lyricOffsets", "").orEmpty(),
        autoResume = preferences.getBoolean("autoResume", false),
        lyricAlignment = studio.iey.theme.LyricAlignment.entries.firstOrNull { it.name == preferences.getString("lyricAlignment", null) } ?: studio.iey.theme.LyricAlignment.Left,
        lyricBlur = preferences.getBoolean("lyricBlur", true),
        showPlayerCredits = preferences.getBoolean("showPlayerCredits", true),
        playerTools = studio.iey.theme.PlayerTool.restore(preferences.getString("playerTools", null)),
        showPlayerTools = preferences.getBoolean("showPlayerTools", true),
        showSideLyrics = preferences.getBoolean("showSideLyrics", true),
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
            .putBoolean("lyricRomanization", settings.lyricRomanization)
            .putBoolean("systemMedia", settings.systemMedia)
            .putBoolean("openWithLyrics", settings.openWithLyrics)
            .putBoolean("squareArtistPhoto", settings.squareArtistPhoto)
            .putBoolean("highContrastDark", settings.highContrastDark)
            .putString("colorVariant", settings.paletteStyle.name)
            .putBoolean("compactRail", settings.compactRail)
            .putString("pinnedLists", settings.pinnedLists)
            .putBoolean("syncListens", settings.syncListens)
            .putString("lyricOffsets", settings.lyricOffsets)
            .putBoolean("autoResume", settings.autoResume)
            .putString("lyricAlignment", settings.lyricAlignment.name)
            .putBoolean("lyricBlur", settings.lyricBlur)
            .putBoolean("showPlayerCredits", settings.showPlayerCredits)
            .putString("playerTools", "v3:" + settings.playerTools.joinToString(",") { it.name })
            .putBoolean("showPlayerTools", settings.showPlayerTools)
            .putBoolean("showSideLyrics", settings.showSideLyrics)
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

internal data class AndroidPlayer(val state: PlayerState, val repository: RustIeyRepository)

class IeyApplication : Application() {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val audio by lazy { AndroidAudioController(this) }
    internal val sessions by lazy { AndroidSessionStore(this) }
    internal val listening by lazy { AndroidListeningTime(getSharedPreferences("listening", MODE_PRIVATE)) }
    internal val player by lazy {
        scope.async(Dispatchers.IO) {
            studio.iey.feature.configureArtworkCache()
            val appearancePrefs = getSharedPreferences("appearance", MODE_PRIVATE)
            val playbackPrefs = getSharedPreferences("playback", MODE_PRIVATE)
            val searchPrefs = getSharedPreferences("search", MODE_PRIVATE)
            val time = listening
            val guest = !sessions.hasStoredSession()
            val repo = RustIeyRepository(IeyCore(), sessions::save, sessions::clear)
            val music = studio.iey.data.FileMusicLibrary(noBackupFilesDir.resolve("music"))
            val state = withContext(Dispatchers.Main.immediate) {
                PlayerState(
                    darkMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES,
                    repository = repo, audio = audio, listeningTime = time, deviceMusic = music,
                    appearanceStore = AndroidAppearanceStore(appearancePrefs),
                    playbackPreferences = AndroidPlaybackPreferences(playbackPrefs),
                    searchHistoryStore = AndroidSearchHistory(searchPrefs),
                    sessionStore = FilePlaybackSessions(noBackupFilesDir.resolve("playback").toOkioPath()),
                ).apply { sessionChecked = guest }
            }
            scope.launch {
                snapshotFlow { state.sessionChecked }.first { it }
                state.followPlayback()
            }
            AndroidPlayer(state, repo)
        }
    }
}

class MainActivity : ComponentActivity() {
    private val app get() = application as IeyApplication
    private val windowVisible = mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        windowVisible.value = true
    }

    override fun onStop() {
        windowVisible.value = false
        super.onStop()
        app.listening.flush()
        app.scope.launch { app.player.await().state.savePlaybackOnExit() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val loading = app.player
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (loading.isCompleted) {
            lifecycleScope.launch {
                val active = loading.await()
                setContentView(ComposeView(this@MainActivity).apply { showPlayer(active) })
            }
            return
        }

        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val progress = ProgressBar(this)
        val panel = FrameLayout(this).apply {
            setBackgroundColor(if (dark) 0xff202023.toInt() else 0xfffaf8fa.toInt())
            addView(progress, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        setContentView(panel)
        // Submit the cheap native frame first, then initialize Compose while the repository
        // is opening. Reuse that composition and keep the spinner visible until data is ready.
        panel.doOnPreDraw {
            panel.post {
                lifecycleScope.launch {
                    val view = ComposeView(this@MainActivity)
                    panel.addView(view, 0)
                    if (!loading.isCompleted) view.setContent {}
                    view.showPlayer(loading.await())
                    panel.removeView(progress)
                }
            }
        }
    }

    private fun ComposeView.showPlayer(active: AndroidPlayer) {
        setContent {
            val systemDark = isSystemInDarkTheme()
            val player = active.state
            val dark = player.dark
            val photoUnderIcons = remember { mutableStateOf(false) }
            val setPhotoStatusBar = remember { { photo: Boolean -> photoUnderIcons.value = photo } }
            val darkStatusIcons = !dark && (!photoUnderIcons.value || player.expansionTarget > .5f)
            SideEffect {
                player.systemDark = systemDark
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = darkStatusIcons
                bars.isAppearanceLightNavigationBars = !dark
                if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            }
            val musicLinks = remember {
                MusicLinkAction(copy = false) { url, title ->
                    val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TITLE, title).putExtra(Intent.EXTRA_TEXT, url)
                    startActivity(Intent.createChooser(share, null))
                }
            }
            val importMusic = androidMusicPicker(player)
            CompositionLocalProvider(
                studio.iey.data.LocalImportMusic provides importMusic, LocalListSampler provides ::listSamplePainter,
                LocalMobileUi provides true, LocalPhotoStatusBar provides setPhotoStatusBar, LocalMusicLinks provides musicLinks,
                studio.iey.theme.LocalVisualActivity provides windowVisible.value,
                studio.iey.feature.LocalSystemMediaSettings provides remember {
                    studio.iey.feature.SystemMediaSettings {
                        val settings = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                        startActivity(settings)
                    }
                }) {
                AccountSessionGate(player, loginRequested = false, restore = {
                    val stored = withContext(Dispatchers.IO) {
                        try { app.sessions.read() } catch (error: Exception) { throw SessionStorageFailure(error) }
                    }
                    stored?.let { active.repository.restoreSession(it) }
                }, discardInMemory = active.repository::abandonRestoration) {
                    InteractiveBack { IeyApp(player, playbackHosted = true) }
                }
            }
        }
    }
}
