package studio.iey

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import studio.iey.navigation.LocalWindowDragArea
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
import kotlin.time.Duration.Companion.seconds
import okio.Path.Companion.toOkioPath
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
import studio.iey.navigation.PlayerContent
import studio.iey.navigation.PlayerEffects
import studio.iey.navigation.LocalPlaybackKeyboard
import studio.iey.navigation.PlaybackKeyboard
import studio.iey.navigation.PlayerState
import studio.iey.theme.AppearanceSettings
import studio.iey.theme.AppearanceStore
import studio.iey.theme.readAppearance
import studio.iey.theme.writeAppearance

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
    private val written = mutableMapOf<String, String>()

    override fun read() = readAppearance(
        { preferences.get(it, null) }, preferences::getBoolean, preferences.get("dark", null)?.toBooleanStrictOrNull(),
    ).also { written.clear() }

    override fun save(settings: AppearanceSettings) {
        // The first save also migrates legacy defaults. Later edits only cross the
        // native Preferences boundary for keys that changed since a successful write.
        fun putChanged(key: String, value: String) {
            if (written[key] == value) return
            preferences.put(key, value)
            written[key] = value
        }
        settings.writeAppearance(::putChanged) { key, value -> putChanged(key, value.toString()) }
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
    val directory = desktopDataDirectory().resolve("account").toPath()
    when {
        com.sun.jna.Platform.isWindows() -> studio.iey.data.WindowsLoginStore(directory)
        com.sun.jna.Platform.isMac() && java.lang.Boolean.getBoolean("iey.useKeychain") -> MacSessionKeychain
        else -> FileLoginStore(directory)
    }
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
    if (com.sun.jna.Platform.isMac()) {
        // Decoded copies of encoded covers use Skia's CPU cache, separate from Metal.
        org.jetbrains.skia.Graphics.resourceCacheTotalLimit = 8 * 1024 * 1024
        studio.iey.feature.configureArtworkCache(studio.iey.feature.CoverDecoder)
    } else studio.iey.feature.configureArtworkCache()
    val library = configureRustLibrary()
    val loginStore = desktopLoginStore
    val repository = library?.let {
        RustIeyRepository(IeyCore(), loginStore::save, loginStore::remove)
    }
    val audio = library?.let { DesktopAudioController() }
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
                deviceMusic = studio.iey.data.deviceMusicSource(dataDir.resolve("music")),
                listeningTime = DesktopListeningTime(),
                appearanceStore = appearance,
                playbackPreferences = DesktopPlaybackPreferences(),
                searchHistoryStore = searches,
                sessionStore = sessions,
            )
        }
    val restoration = if (repository != null) AccountRestoration(
        state, loginRequested,
        restore = { restoreDesktopSession(repository, interactive = false) },
        discardInMemory = repository::abandonRestoration,
        unlock = { restoreDesktopSession(repository) },
    ) else null
    return DesktopPlayer(state, repository, audio, restoration)
}

fun main(args: Array<String>) {
    runBlocking { desktopApplication(args) }
    kotlin.system.exitProcess(0)
}

private suspend fun desktopApplication(args: Array<String>) = kotlinx.coroutines.coroutineScope {
    val mac = com.sun.jna.Platform.isMac()
    if (mac) System.setProperty("apple.laf.useScreenMenuBar", "true")
    val windows = com.sun.jna.Platform.isWindows()
    val loginRequested = "--login" in args
    val loading = async(Dispatchers.IO) { prepareDesktopPlayer(loginRequested) }
    // Start restoration alongside window creation. The window can show the result directly
    // when the local lookup finishes before its first composition.
    val ui = Executor(EventQueue::invokeLater).asCoroutineDispatcher()
    val restoring = launch(ui) { loading.await().restoration?.run() }
    val keyboard = PlaybackKeyboard(mac = mac)
    try {
        awaitApplication {
            val windowState = rememberWindowState(width = 1280.dp, height = 850.dp)
            val player by produceState<DesktopPlayer?>(null, loading) { value = loading.await() }
            player?.let { loaded ->
                val state = loaded.state
                if (loaded.restoration == null || state.sessionChecked) {
                    if (loaded.audio != null) MacMediaSession(state)
                    PlayerEffects(state)
                }
                if (state.floatingPlayer) FloatingPlayerWindow(state)
            }
            val pages = rememberSaveableStateHolder()
            var visible by remember { mutableStateOf(true) }
            var mainWindow by remember { mutableStateOf<ComposeWindow?>(null) }
            if (mac) DisposableEffect(Unit) {
                val app = installMacApplication({
                    visible = true
                    windowState.isMinimized = false
                    mainWindow?.toFront()
                }, ::exitApplication)
                onDispose { app.close() }
            }
            // Closing only affects the main scene. The player, its effects and
            // the macOS application stay alive, including when the queue is idle.
            if (!visible) {
                val released by produceState(false) {
                    kotlinx.coroutines.delay(30.seconds)
                    if (player?.audio != null) mainWindow?.let(::releaseWindowBuffers)
                    value = true
                }
                if (released) {
                    if (player?.state?.floatingPlayer == false) LaunchedEffect(Unit) {
                        coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).memoryCache?.clear()
                        // Let disposal and the queued Metal layer flush finish first.
                        kotlinx.coroutines.delay(1.seconds)
                        withContext(Dispatchers.Default) { System.gc() }
                    }
                    return@awaitApplication
                }
            }
            val close = { if (mac) visible = false else exitApplication() }
            Window(
                undecorated = windows,
                visible = visible,
                onCloseRequest = close,
                title = "IEY 音乐",
                onPreviewKeyEvent = { player?.let { loaded -> keyboard.handle(it, loaded.state, preview = true) } ?: false },
                onKeyEvent = { player?.let { loaded -> keyboard.handle(it, loaded.state, preview = false) } ?: false },
                state = windowState,
            ) {
                val loaded = player
                if (mac) MacWindowResources(window, loaded?.audio != null)
                DisposableEffect(window) {
                    if (!mac) window.minimumSize = java.awt.Dimension(600, 480)
                    mainWindow = window
                    val integration = if (mac) installMacWindow(window, close) else if (windows) trackWorkArea(window) else null
                    onDispose {
                        mainWindow = null
                        integration?.close()
                    }
                }
                if (loaded == null) {
                    val dark = isSystemInDarkTheme()
                    androidx.compose.material3.Surface(Modifier.fillMaxSize(),
                        color = if (dark) androidx.compose.ui.graphics.Color(0xff202023) else androidx.compose.ui.graphics.Color(0xfffaf8fa)) {
                        Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                            androidx.compose.material3.CircularProgressIndicator()
                        }
                    }
                    if (mac || windows) {
                        WindowDragArea(Modifier.fillMaxWidth().height(56.dp), windowState)
                    }
                    if (windows) Box(Modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.TopEnd) { WindowsCaption(windowState, dark, close) }
                    return@Window
                }
                val (state, repository, audio) = loaded
                if (mac && audio != null && visible) MacPageResources(state)
                val systemDark = isSystemInDarkTheme()
                SideEffect { state.systemDark = systemDark }
                val focused = LocalWindowInfo.current.isWindowFocused
                LaunchedEffect(focused) { if (!focused) keyboard.lostWindowFocus() }
                val musicLinks = remember(repository) { repository?.let { desktopMusicLinks() } }
                val dragArea: (@androidx.compose.runtime.Composable (Modifier) -> Unit)? =
                    if (mac || windows) { modifier -> WindowDragArea(modifier, windowState, state) } else null
                val importMusic = desktopMusicPicker(state)
                CompositionLocalProvider(studio.iey.navigation.LocalCaptionSize provides (if (windows) captionSize else androidx.compose.ui.unit.DpSize.Zero),
                    studio.iey.data.LocalImportMusic provides importMusic, LocalWindowDragArea provides dragArea, LocalPlaybackKeyboard provides keyboard, LocalMusicLinks provides musicLinks,
                    studio.iey.feature.LocalBuild provides remember {
                        studio.iey.feature.AppBuild(System.getProperty("iey.version", "开发版"), System.getProperty("iey.revision", ""),
                            when {
                                mac -> "macOS-arm64.dmg"
                                com.sun.jna.Platform.isWindows() -> "Windows-x64.msi"
                                else -> "Ubuntu-amd64.deb"
                            })
                    },
                    studio.iey.theme.LocalVisualActivity provides (visible && !windowState.isMinimized),
                    studio.iey.feature.LocalSystemMediaSettings provides remember {
                        if (com.sun.jna.Platform.isMac() && audio != null) studio.iey.feature.SystemMediaSettings() else null
                    }) {
                    val restoration = loaded.restoration
                    pages.SaveableStateProvider("main") {
                        if (restoration == null) PlayerContent(state, warmPlayer = true)
                        else restoration.Content { PlayerContent(state, warmPlayer = true) }
                    }
                    if ((mac || windows) && restoration != null && !state.sessionChecked)
                        WindowDragArea(Modifier.fillMaxWidth().height(56.dp), windowState)
                    if (windows) Box(Modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.TopEnd) {
                        WindowsCaption(windowState, state.dark, close)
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
