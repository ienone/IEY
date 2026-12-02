package studio.iey

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import studio.iey.navigation.LocalWindowDragArea
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import java.io.File
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.StringSelection
import java.util.prefs.Preferences
import okio.Path.Companion.toOkioPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import studio.iey.bindings.IeyCore
import studio.iey.feature.LocalMusicLinks
import studio.iey.feature.MusicLinkAction
import studio.iey.data.MacSessionKeychain
import studio.iey.data.SearchHistory
import studio.iey.data.SearchHistoryStore
import studio.iey.data.PlaybackPreferences
import studio.iey.data.PlaybackMode
import studio.iey.data.FilePlaybackSessions
import studio.iey.data.Quality
import studio.iey.data.ListeningTimeStore
import studio.iey.data.recordedDate
import studio.iey.data.RustIeyRepository
import studio.iey.navigation.IeyApp
import studio.iey.navigation.LocalPlaybackKeyboard
import studio.iey.navigation.PlaybackKeyboard
import studio.iey.navigation.PlayerState
import studio.iey.theme.AppearanceSettings
import studio.iey.theme.AppearanceStore
import studio.iey.theme.ThemeMode

internal fun desktopMusicLinks(clipboard: () -> Clipboard = { Toolkit.getDefaultToolkit().systemClipboard }) =
    MusicLinkAction(copy = true) { url, _ -> clipboard().setContents(StringSelection(url), null) }

internal fun configureRustLibrary(): File? {
    val name = System.mapLibraryName("iey_ffi")
    val configured =
        System.getProperty("jna.library.path")
            .orEmpty()
            .split(File.pathSeparatorChar)
            .filter { it.isNotBlank() }
            .map(::File)
    val workspace =
        generateSequence(File("").canonicalFile) { it.parentFile }
            .map { it.resolve("rust/target/release") }
    val packaged = System.getProperty("compose.application.resources.dir")?.let(::File)
    val directory =
        (listOfNotNull(packaged).asSequence() + configured.asSequence() + workspace).firstOrNull { it.resolve(name).isFile } ?: return null
    System.setProperty(
        "jna.library.path",
        (listOf(directory) + configured).distinct().joinToString(File.pathSeparator),
    )
    return directory.resolve(name)
}

internal class DesktopListeningTime(private val preferences: Preferences = Preferences.userRoot().node("studio/iey/listening")) : ListeningTimeStore {
    override fun seconds(day: LocalDate): Long {
        val saved = preferences.getLong("day.$day", -1L)
        if (saved >= 0) return saved
        val slot = preferences.get(day.dayOfWeek.name, "").split('/')
        return if (slot.first() == day.toString()) slot.getOrNull(1)?.toLongOrNull() ?: 0L else 0L
    }

    override fun save(day: LocalDate, seconds: Long) {
        if (seconds <= 0L) return
        val first = recordedDate(preferences.get("firstDay", null))
        if (first == null || day < first) preferences.put("firstDay", day.toString())
        preferences.putLong("day.$day", seconds)
    }

    override fun firstRecordedDay(): LocalDate? {
        val old = kotlinx.datetime.DayOfWeek.entries.mapNotNull {
            recordedDate(preferences.get(it.name, "").substringBefore('/'))
        }
        return (old + listOfNotNull(recordedDate(preferences.get("firstDay", null)))).minOrNull()
    }
}

internal class DesktopAppearanceStore(
    private val preferences: Preferences = Preferences.userRoot().node("studio/iey/appearance"),
) : AppearanceStore {
    override fun read() = AppearanceSettings(
        themeMode = ThemeMode.restore(preferences.get("themeMode", null), preferences.get("dark", null)?.toBooleanStrictOrNull()),
        style = AppearanceSettings.restoredStyle(preferences.get("style", null)),
        reducedMotion = preferences.getBoolean("reducedMotion", false),
        appPalette = AppearanceSettings.restoredPalette(preferences.get("palette", null)),
        startupTab = AppearanceSettings.restoredStartup(preferences.get("startupTab", null)),
        lyricSize = AppearanceSettings.restoredLyricSize(preferences.get("lyricSize", null)),
        lyricTranslations = preferences.getBoolean("lyricTranslations", true),
        lyricRomanization = preferences.getBoolean("lyricRomanization", false),
        systemMedia = preferences.getBoolean("systemMedia", true),
        openWithLyrics = preferences.getBoolean("openWithLyrics", false),
        autoResume = preferences.getBoolean("autoResume", false),
        lyricAlignment = studio.iey.theme.LyricAlignment.entries.firstOrNull { it.name == preferences.get("lyricAlignment", null) } ?: studio.iey.theme.LyricAlignment.Left,
        lyricBlur = preferences.getBoolean("lyricBlur", true),
        showPlayerCredits = preferences.getBoolean("showPlayerCredits", true),
        playerTools = studio.iey.theme.PlayerTool.restore(preferences.get("playerTools", null)),
        showPlayerTools = preferences.getBoolean("showPlayerTools", true),
        showSideLyrics = preferences.getBoolean("showSideLyrics", true),
        lyricWordTiming = preferences.getBoolean("lyricWordTiming", true),
    )

    override fun save(settings: AppearanceSettings) {
        preferences.put("themeMode", settings.themeMode.name)
        preferences.put("style", settings.style.name)
        preferences.putBoolean("reducedMotion", settings.reducedMotion)
        preferences.put("palette", settings.appPalette.name)
        preferences.put("startupTab", settings.startupTab.name)
        preferences.put("lyricSize", settings.lyricSize.name)
        preferences.putBoolean("lyricTranslations", settings.lyricTranslations)
        preferences.putBoolean("lyricRomanization", settings.lyricRomanization)
        preferences.putBoolean("systemMedia", settings.systemMedia)
        preferences.putBoolean("openWithLyrics", settings.openWithLyrics)
        preferences.putBoolean("autoResume", settings.autoResume)
        preferences.put("lyricAlignment", settings.lyricAlignment.name)
        preferences.putBoolean("lyricBlur", settings.lyricBlur)
        preferences.putBoolean("showPlayerCredits", settings.showPlayerCredits)
        preferences.put("playerTools", "v2:" + settings.playerTools.joinToString(",") { it.name })
        preferences.putBoolean("showPlayerTools", settings.showPlayerTools)
        preferences.putBoolean("showSideLyrics", settings.showSideLyrics)
        preferences.putBoolean("lyricWordTiming", settings.lyricWordTiming)
    }
}

internal class DesktopSearchHistory(
    private val preferences: Preferences = Preferences.userRoot().node("studio/iey/search"),
) : SearchHistoryStore {
    override fun read() = SearchHistory.restore(preferences.getBoolean("enabled", true), preferences.get("terms", ""))
    override fun save(value: SearchHistory) {
        preferences.put("terms", value.terms.joinToString("\n"))
        preferences.putBoolean("enabled", value.enabled)
    }
}

internal class DesktopPlaybackPreferences(
    private val preferences: Preferences = Preferences.userRoot().node("studio/iey/playback"),
) : PlaybackPreferences {
    override var rememberPosition: Boolean
        get() = preferences.getBoolean("rememberPosition", true)
        set(value) = preferences.putBoolean("rememberPosition", value)
    override var mode: PlaybackMode
        get() = PlaybackMode.restore(preferences.get("mode", null))
        set(value) = preferences.put("mode", value.name)
    override var quality: Quality?
        get() = Quality.entries.find { it.name == preferences.get("quality", null) }
        set(value) {
            if (value == null) preferences.remove("quality") else preferences.put("quality", value.name)
        }
    override var volume: Float
        get() = preferences.getFloat("volume", 1f)
        set(value) = preferences.putFloat("volume", value)
    override var muted: Boolean
        get() = preferences.getBoolean("muted", false)
        set(value) = preferences.putBoolean("muted", value)
}

internal suspend fun restoreDesktopSession(repository: RustIeyRepository): String? {
    val stored = withContext(Dispatchers.IO) {
        try { MacSessionKeychain.read() } catch (error: Exception) { throw SessionStorageFailure(error) }
    }
    return stored?.let { repository.restoreSession(it) }
}

private fun desktopPlaybackSessions(): FilePlaybackSessions {
    val user = File(System.getProperty("user.home"))
    val root = when {
        com.sun.jna.Platform.isMac() -> user.resolve("Library/Application Support")
        com.sun.jna.Platform.isWindows() -> System.getenv("LOCALAPPDATA")?.let(::File) ?: user.resolve("AppData/Local")
        else -> System.getenv("XDG_STATE_HOME")?.let(::File)?.takeIf(File::isAbsolute) ?: user.resolve(".local/state")
    }
    return FilePlaybackSessions(root.resolve("studio.iey/playback").toOkioPath())
}

fun main(args: Array<String>) = runBlocking {
    studio.iey.feature.configureArtworkCache()
    val library = configureRustLibrary()
    val keychain = MacSessionKeychain.takeIf { com.sun.jna.Platform.isMac() }
    val repository = library?.let {
        withContext(Dispatchers.IO) {
            RustIeyRepository(IeyCore(), keychain?.let { it::save }, keychain?.let { it::remove })
        }
    }
    val audio = repository?.let { DesktopAudioController() }
    val appearance = DesktopAppearanceStore()
    val searches = DesktopSearchHistory()
    val sessions = desktopPlaybackSessions()
    val state =
        if (repository == null) {
            System.err.println("IEY 未找到 ${System.mapLibraryName("iey_ffi")}，使用本地离线曲库")
            PlayerState(appearanceStore = appearance, playbackPreferences = DesktopPlaybackPreferences(),
                searchHistoryStore = searches, sessionStore = sessions)
        } else {
            println("IEY 网易云桌面模式 $library")
            PlayerState(
                repository = repository,
                audio = audio,
                listeningTime = DesktopListeningTime(),
                appearanceStore = appearance,
                playbackPreferences = DesktopPlaybackPreferences(),
                searchHistoryStore = searches,
                sessionStore = sessions,
            )
        }
    val loginRequested = "--login" in args
    val keyboard = PlaybackKeyboard(mac = com.sun.jna.Platform.isMac())
    if (loginRequested && keychain == null && repository != null) state.requestLogin()
    try {
        awaitApplication {
            val windowState = rememberWindowState(width = 1280.dp, height = 850.dp)
            val customChrome = com.sun.jna.Platform.isMac()
            Window(
                onCloseRequest = ::exitApplication,
                title = "IEY 音乐",
                onPreviewKeyEvent = { keyboard.handle(it, state, preview = true) },
                onKeyEvent = { keyboard.handle(it, state, preview = false) },
                undecorated = customChrome,
                transparent = customChrome,
                state = windowState,
            ) {
                if (audio != null) MacMediaSession(state)
                val systemDark = isSystemInDarkTheme()
                SideEffect { state.systemDark = systemDark }
                val focused = LocalWindowInfo.current.isWindowFocused
                LaunchedEffect(focused) { if (!focused) keyboard.lostWindowFocus() }
                val musicLinks = remember(repository) { repository?.let { desktopMusicLinks() } }
                val dragArea: (@androidx.compose.runtime.Composable (Modifier) -> Unit)? =
                    if (customChrome) { modifier -> WindowDragArea(modifier, windowState) } else null
                CompositionLocalProvider(LocalWindowDragArea provides dragArea, LocalPlaybackKeyboard provides keyboard, LocalMusicLinks provides musicLinks,
                    studio.iey.theme.LocalVisualActivity provides !windowState.isMinimized,
                    studio.iey.feature.LocalSystemMediaSettings provides remember {
                        if (com.sun.jna.Platform.isMac() && audio != null) studio.iey.feature.SystemMediaSettings() else null
                    }) {
                    val floating = customChrome && windowState.placement == WindowPlacement.Floating
                    Box(if (floating) Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)) else Modifier.fillMaxSize()) {
                        if (repository != null && keychain != null) {
                            AccountSessionGate(state, loginRequested, restore = { restoreDesktopSession(repository) },
                                discardInMemory = repository::abandonRestoration) { IeyApp(state) }
                        } else IeyApp(state)
                        if (customChrome) {
                            if (!state.sessionChecked) WindowDragArea(Modifier.fillMaxWidth().height(56.dp), windowState)
                            WindowControls(windowState, ::exitApplication)
                        }
                    }
                }
            }
        }
    } finally {
        state.savePlaybackOnExit()
        withContext(Dispatchers.IO) {
            audio?.close()
            repository?.close()
        }
    }
}
