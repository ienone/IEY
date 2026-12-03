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
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.StringSelection
import java.util.prefs.Preferences
import java.util.concurrent.Executor
import okio.Path.Companion.toOkioPath
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import studio.iey.bindings.IeyCore
import studio.iey.feature.LocalMusicLinks
import studio.iey.feature.MusicLinkAction
import studio.iey.data.DesktopLoginStore
import studio.iey.data.FileLoginStore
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
        squareArtistPhoto = preferences.getBoolean("squareArtistPhoto", true),
        highContrastDark = preferences.getBoolean("highContrastDark", false),
        paletteStyle = studio.iey.theme.PaletteStyle.restore(preferences.get("colorVariant", null)),
        appPalette = AppearanceSettings.restoredPalette(preferences.get("palette", null)),
        startupTab = AppearanceSettings.restoredStartup(preferences.get("startupTab", null)),
        lyricSize = AppearanceSettings.restoredLyricSize(preferences.get("lyricSize", null)),
        lyricTranslations = preferences.getBoolean("lyricTranslations", true),
        lyricRomanization = preferences.getBoolean("lyricRomanization", false),
        systemMedia = preferences.getBoolean("systemMedia", true),
        openWithLyrics = preferences.getBoolean("openWithLyrics", false),
        equalizer = preferences.get("equalizer", ""),
        compactRail = preferences.getBoolean("compactRail", false),
        pinnedLists = preferences.get("pinnedLists", ""),
        syncListens = preferences.getBoolean("syncListens", false),
        lyricOffsets = preferences.get("lyricOffsets", ""),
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
        preferences.put("equalizer", settings.equalizer)
        preferences.putBoolean("squareArtistPhoto", settings.squareArtistPhoto)
        preferences.putBoolean("highContrastDark", settings.highContrastDark)
        preferences.put("colorVariant", settings.paletteStyle.name)
        preferences.putBoolean("compactRail", settings.compactRail)
        preferences.put("pinnedLists", settings.pinnedLists)
        preferences.putBoolean("syncListens", settings.syncListens)
        preferences.put("lyricOffsets", settings.lyricOffsets)
        preferences.putBoolean("autoResume", settings.autoResume)
        preferences.put("lyricAlignment", settings.lyricAlignment.name)
        preferences.putBoolean("lyricBlur", settings.lyricBlur)
        preferences.putBoolean("showPlayerCredits", settings.showPlayerCredits)
        preferences.put("playerTools", "v3:" + settings.playerTools.joinToString(",") { it.name })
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

// Select exactly one backend. Never silently import credentials or revive a signed-out account.
internal val desktopLoginStore: DesktopLoginStore by lazy {
    if (java.lang.Boolean.getBoolean("iey.useKeychain")) MacSessionKeychain
    else FileLoginStore(desktopDataDirectory().resolve("account").toPath())
}

internal suspend fun restoreDesktopSession(repository: RustIeyRepository, interactive: Boolean = true): String? {
    val stored = withContext(Dispatchers.IO) {
        try {
            desktopLoginStore.read(interactive)
        } catch (error: MacSessionKeychain.InteractionRequired) {
            throw SessionUnlockRequired(error)
        } catch (error: Exception) {
            throw SessionStorageFailure(error)
        }
    }
    return stored?.let { repository.restoreSession(it) }
}

private fun desktopDataDirectory(): File {
    val user = File(System.getProperty("user.home"))
    val root = when {
        com.sun.jna.Platform.isMac() -> user.resolve("Library/Application Support")
        com.sun.jna.Platform.isWindows() -> System.getenv("LOCALAPPDATA")?.let(::File) ?: user.resolve("AppData/Local")
        else -> System.getenv("XDG_STATE_HOME")?.let(::File)?.takeIf(File::isAbsolute) ?: user.resolve(".local/state")
    }
    return root.resolve("studio.iey")
}

private data class DesktopPlayer(
    val state: PlayerState,
    val repository: RustIeyRepository?,
    val audio: DesktopAudioController?,
    val restoration: AccountRestoration?,
)

private fun prepareDesktopPlayer(loginRequested: Boolean): DesktopPlayer {
    studio.iey.feature.configureArtworkCache()
    val library = configureRustLibrary()
    val loginStore = if (com.sun.jna.Platform.isMac()) desktopLoginStore else null
    val repository = library?.let {
        RustIeyRepository(IeyCore(), loginStore?.let { it::save }, loginStore?.let { it::remove })
    }
    val audio = repository?.let { DesktopAudioController() }
    val appearance = DesktopAppearanceStore()
    val searches = DesktopSearchHistory()
    val dataDir = desktopDataDirectory()
    val sessions = FilePlaybackSessions(dataDir.resolve("playback").toOkioPath())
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
                deviceMusic = studio.iey.data.FileMusicLibrary(dataDir.resolve("music")),
                listeningTime = DesktopListeningTime(),
                appearanceStore = appearance,
                playbackPreferences = DesktopPlaybackPreferences(),
                searchHistoryStore = searches,
                sessionStore = sessions,
            )
        }
    val restoration = if (loginStore != null && repository != null) AccountRestoration(
        state, loginRequested,
        restore = { restoreDesktopSession(repository, interactive = false) },
        discardInMemory = repository::abandonRestoration,
        unlock = { restoreDesktopSession(repository) },
    ) else null
    return DesktopPlayer(state, repository, audio, restoration)
}

fun main(args: Array<String>) = runBlocking {
    val loginRequested = "--login" in args
    val loading = async(Dispatchers.IO) { prepareDesktopPlayer(loginRequested) }
    // Start restoration alongside window creation. The window can show the result directly
    // when the local lookup finishes before its first composition.
    val ui = Executor(EventQueue::invokeLater).asCoroutineDispatcher()
    val restoring = launch(ui) { loading.await().restoration?.run() }
    val customChrome = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)
    val keyboard = PlaybackKeyboard(mac = customChrome)
    try {
        awaitApplication {
            val windowState = rememberWindowState(width = 1280.dp, height = 850.dp)
            val player by produceState<DesktopPlayer?>(null, loading) { value = loading.await() }
            player?.state?.let { if (it.floatingPlayer) FloatingPlayerWindow(it) }
            Window(
                onCloseRequest = ::exitApplication,
                title = "IEY 音乐",
                onPreviewKeyEvent = { player?.let { loaded -> keyboard.handle(it, loaded.state, preview = true) } ?: false },
                onKeyEvent = { player?.let { loaded -> keyboard.handle(it, loaded.state, preview = false) } ?: false },
                undecorated = customChrome,
                transparent = customChrome,
                state = windowState,
            ) {
                val loaded = player
                if (loaded == null) {
                    val dark = isSystemInDarkTheme()
                    androidx.compose.material3.Surface(Modifier.fillMaxSize(),
                        color = if (dark) androidx.compose.ui.graphics.Color(0xff202023) else androidx.compose.ui.graphics.Color(0xfffaf8fa),
                        shape = RoundedCornerShape(if (customChrome) WindowRadius else 0.dp)) {
                        Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                            androidx.compose.material3.CircularProgressIndicator()
                        }
                    }
                    if (customChrome) {
                        WindowDragArea(Modifier.fillMaxWidth().height(56.dp), windowState)
                        WindowControls(windowState, ::exitApplication)
                    }
                    return@Window
                }
                val (state, repository, audio) = loaded
                LaunchedEffect(loaded) {
                    if (loginRequested && !customChrome && repository != null) state.requestLogin()
                }
                if (audio != null) MacMediaSession(state)
                val systemDark = isSystemInDarkTheme()
                SideEffect { state.systemDark = systemDark }
                val focused = LocalWindowInfo.current.isWindowFocused
                LaunchedEffect(focused) { if (!focused) keyboard.lostWindowFocus() }
                val musicLinks = remember(repository) { repository?.let { desktopMusicLinks() } }
                val dragArea: (@androidx.compose.runtime.Composable (Modifier) -> Unit)? =
                    if (customChrome) { modifier -> WindowDragArea(modifier, windowState) } else null
                val importMusic = desktopMusicPicker(state)
                CompositionLocalProvider(studio.iey.data.LocalImportMusic provides importMusic, LocalWindowDragArea provides dragArea, LocalPlaybackKeyboard provides keyboard, LocalMusicLinks provides musicLinks,
                    studio.iey.theme.LocalVisualActivity provides !windowState.isMinimized,
                    studio.iey.feature.LocalSystemMediaSettings provides remember {
                        if (com.sun.jna.Platform.isMac() && audio != null) studio.iey.feature.SystemMediaSettings() else null
                    }) {
                    val floating = customChrome && windowState.placement == WindowPlacement.Floating
                    Box(if (floating) Modifier.fillMaxSize().clip(RoundedCornerShape(WindowRadius)) else Modifier.fillMaxSize()) {
                        val restoration = loaded.restoration
                        if (restoration == null) IeyApp(state) else restoration.Content { IeyApp(state) }
                        if (customChrome) {
                            if (!state.sessionChecked) WindowDragArea(Modifier.fillMaxWidth().height(56.dp), windowState)
                            WindowControls(windowState, ::exitApplication)
                        }
                    }
                }
            }
        }
    } finally {
        restoring.cancelAndJoin()
        val loaded = loading.await()
        loaded.state.savePlaybackOnExit()
        withContext(Dispatchers.IO) {
            loaded.audio?.close()
            loaded.repository?.close()
        }
    }
}
