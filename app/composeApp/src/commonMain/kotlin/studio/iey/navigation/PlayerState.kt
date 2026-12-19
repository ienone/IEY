package studio.iey.navigation

import androidx.compose.runtime.*
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import studio.iey.data.*
import studio.iey.feature.Glyph
import studio.iey.feature.CommentDrafts
import studio.iey.feature.SettingsPane
import studio.iey.feature.Sleeve
import studio.iey.feature.sleeve
import studio.iey.theme.AmbientPalette
import studio.iey.theme.AppearanceSettings
import studio.iey.theme.AppearanceStore
import studio.iey.theme.BackgroundStyle
import studio.iey.theme.ThemeMode

internal class SongContext {
    val sections = mutableStateMapOf<String, Map<String, String>>()
    val portraits = mutableStateMapOf<ULong, String?>()
    var similar by mutableStateOf<List<TrackSummary>?>(null)
    var lists by mutableStateOf<List<PlaylistSummary>?>(null)
    var albums by mutableStateOf<List<CatalogEntry>?>(null)
}

private class RecentDetails<T : Any>(private val limit: Int) {
    private val entries = linkedMapOf<ULong, Pair<kotlin.time.TimeMark, T>>()

    operator fun get(id: ULong): T? {
        val entry = entries.remove(id) ?: return null
        if (entry.first.elapsedNow().inWholeMinutes >= 5) return null
        entries[id] = entry
        return entry.second
    }

    fun put(id: ULong, value: T) {
        entries.remove(id)
        entries[id] = kotlin.time.TimeSource.Monotonic.markNow() to value
        if (entries.size > limit) entries.remove(entries.keys.first())
    }

    fun remove(id: ULong) { entries.remove(id) }
    fun clear() = entries.clear()
}

enum class Tab(val label: String, val icon: Glyph) {
    Home("首页", Glyph.Home),
    Discover("发现", Glyph.Discover),
    Search("搜索", Glyph.Search),
    Profile("我的", Glyph.Profile);

    companion object {
        val destinations = listOf(Home, Discover, Profile)
    }
}

private enum class RecommendationState {
    Loading, Ready, Failed, Retrying;

    val unavailable get() = this == Failed || this == Retrying
    fun start() = if (unavailable) Retrying else Loading
    fun label(noun: String, empty: Boolean) = when (this) {
        Loading -> "正在加载$noun"
        Retrying -> "正在重试"
        Failed -> "${noun}加载失败"
        Ready -> if (empty) "暂无推荐$noun" else ""
    }
}

internal enum class Feed {
    Account,
    Profile,
    Likes,
    Recent,
    Stats,
    AllTimeRanking,
    Lists,
    Charts,
    NewSongs,
}

internal class OfficialChart(val playlist: PlaylistSummary) {
    var preview by mutableStateOf<ChartPreview?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    suspend fun load(repository: IeyRepository) {
        if (preview != null) return
        failed = false
        request({ repository.chartTracks(playlist.id) }, { preview = ChartPreview(playlist, it) }, { failed = true })
    }
}

internal data class PlayerNotice(val message: String, val openQueue: Boolean = false, val undo: (() -> Unit)? = null)

internal class PlaylistDestination(val song: TrackSummary) {
    var pending by mutableStateOf<ULong?>(null)
    var failed by mutableStateOf<ULong?>(null)
}

class PlayerState(
    darkMode: Boolean = true,
    expanded: Float = 0f,
    root: Tab? = null,
    val repository: IeyRepository = LocalIeyRepository,
    initialPositionSeconds: Int = 0,
    val audio: AudioController? = null,
    val deviceMusic: DeviceMusicSource? = null,
    private val listeningTime: ListeningTimeStore? = null,
    private val appearanceStore: AppearanceStore? = null,
    private val playbackPreferences: PlaybackPreferences? = null,
    private val searchHistoryStore: SearchHistoryStore? = null,
    private val sessionStore: PlaybackSessionStore? = null,
    private val historyStore: PlaybackHistoryStore? = sessionStore as? PlaybackHistoryStore,
) {
    private var appearance by mutableStateOf(appearanceStore?.read() ?: AppearanceSettings())
    internal var systemDark by mutableStateOf(darkMode)
    internal var pageMotion by mutableStateOf(PageMotion.Open)
        private set
    private var visitSequence = 0L
    private fun visit(route: String): PageVisit {
        val serial = ++visitSequence
        SettingsPane.entries.firstOrNull { it.route == route }?.let { return PageVisit.Settings(serial, it) }
        SavedMedia.entries.firstOrNull { it.route == route }?.let { return PageVisit.Saved(serial, it) }
        when (route) {
            Tab.Home.name -> return PageVisit.Home(serial)
            Tab.Discover.name -> return PageVisit.Discover(serial)
            Tab.Search.name -> return PageVisit.Search(serial)
            Tab.Profile.name -> return PageVisit.Profile(serial)
            "settings" -> return PageVisit.Settings(serial, null)
            "playlists" -> return PageVisit.Plaza(serial, PlaylistDiscovery(repository, discovery))
            "userplaylists" -> return PageVisit.UserPlaylists(serial)
            "daily" -> return PageVisit.Daily(serial)
            "stats" -> return PageVisit.Stats(serial)
            "device" -> return PageVisit.Device(serial)
            "cloud" -> return PageVisit.Cloud(serial)
            "liked", "recent" -> return PageVisit.Collection(serial, liked = route == "liked")
            "new" -> return PageVisit.NewSongs(serial)
        }
        val parts = route.split('/')
        val kind = parts.first()
        require(parts.size == (if (kind == "heart") 3 else 2)) { "Invalid page route: $route" }
        val media = parts[1].toULong()
        return when (kind) {
            "heart" -> PageVisit.Heart(serial, media, parts[2].toULong())
            "similar" -> PageVisit.Similar(serial, media)
            "shared-song" -> PageVisit.SharedSong(serial, media)
            "user" -> PageVisit.Person(serial, media)
            "list" -> PageVisit.Playlist(serial, media).also { it.detail = firstPages[media] }
            "album" -> PageVisit.Album(serial, media).also { it.detail = albums[media] }
            "artist" -> PageVisit.Artist(serial, ArtistBrowse(media, repository, artists[media], ::artistDetail))
            else -> throw IllegalArgumentException("Unknown page route: $route")
        }
    }
    private fun newTabStacks() = Tab.entries.associateWith { mutableStateListOf(visit(it.name)) }
    internal var tabStacks by mutableStateOf(newTabStacks())
        private set
    var tab by mutableStateOf(root ?: appearance.startupTab)
        private set
    internal val currentVisit get() = tabStacks.getValue(tab).last()
    val stack by derivedStateOf { tabStacks.getValue(tab).map { it.route } }
    var daily by mutableStateOf(emptyList<TrackSummary>())
        private set
    internal val together = (repository as? TogetherRepository)?.let { TogetherSession(this, it) }
    internal fun adoptRoomQueue(tracks: List<TrackSummary>) {
        if (tracks.isEmpty()) return
        rows = tracks.mapIndexed(::sourceRow)
        originalOrder = null
        manualPlaylistTracks.clear()
        playlistOrder = null
        playlistTracksFetched = tracks.size
        queueSource = "together"
        fmActive = false
    }

    internal fun applyRoomPlayback(song: TrackSummary, play: Boolean, at: Long) {
        roomSample = null
        // A same-song sync skips playSelection. Discard the restored playhead
        // here too, or the first pause will restart local playback at that point.
        resumeSeek = null
        stoppedAtQueueEnd = false
        stoppedAfterSong = false
        val different = track?.id != song.id
        if (different) {
            val sequence = if (upcoming.any { it.id == song.id }) upcoming else listOf(song)
            playSelection(song, sequence, if (sequence === upcoming) queueSource else "together", replaceQueue = false, fromRoom = true)
        }
        if (audio == null) { positionMs = at; playing = play; return }
        if (audio is RequestedAudioController) {
            audio.followRoom(song.id, at, play)
        } else if (different || play && !playing) {
            audio.playFrom(song.id, at)
            if (!play) audio.pause()
        } else {
            if (!play) audio.pause()
            audio.seek(song.id, at)
        }
        positionMs = at
    }

    internal var dailyReasons by mutableStateOf(emptyMap<ULong, String>())
        private set
    internal var dailyDate by mutableStateOf(today())
        private set

    var playlists by mutableStateOf(emptyList<PlaylistSummary>())
        private set

    internal var draggingQueue by mutableStateOf(false)
    private var nextRowKey = 0L
    private fun row(song: TrackSummary) = QueueRow(nextRowKey++, song)
    private fun sourceRow(index: Int, song: TrackSummary) = QueueRow(nextRowKey++, song, index)
    // All edits publish a new immutable order. Readers can keep a snapshot without copying it.
    private var queueSongs by mutableStateOf(QueueSongs(emptyList()), referentialEqualityPolicy())
    private var rows: List<QueueRow>
        get() = queueSongs.rows
        set(value) { queueSongs = QueueSongs(value) }
    val upcoming: List<TrackSummary> get() = queueSongs
    var playbackMode by mutableStateOf(playbackPreferences?.mode ?: PlaybackMode.ListLoop)
        private set
    private var originalOrder by mutableStateOf<List<QueueRow>?>(null, referentialEqualityPolicy())
    private var stoppedAtQueueEnd = false
    internal var sleepTimer by mutableStateOf<SleepTimer?>(null)
        private set
    private var stoppedAfterSong = false
    private var resumeSeek: Long? = null
    private var resumeReadyOwner: String? = null
    var rememberPosition by mutableStateOf(playbackPreferences?.rememberPosition ?: true)
        private set
    internal val canRememberPlayback get() = sessionStore != null
    internal val resumeOwner get() = listenerOwner.takeIf { sessionStore != null }
    internal val listenerOwner: String?
        get() = when {
            repository !is QrLoginRepository -> "local"
            nickname == null -> "guest"
            else -> account?.id?.toString()
        }

    private val savedQueue by derivedStateOf {
        val slots = originalOrder?.let { original ->
            val positions = rows.indices.associateBy { rows[it] }
            original.map(positions::getValue)
        }
        val order = originalOrder ?: rows
        val positions = if (order.indices.all { order[it].sourceIndex == it }) null else order.map { it.sourceIndex }
        SavedQueue(upcoming, source = queueSource, fetched = playlistTracksFetched, manualIds = manualPlaylistTracks.toSet(),
            playlistOrder = playlistOrder, originalSlots = slots, sourcePositions = positions)
    }

    // A song can occur more than once. Keep the exact slot when advancing, but
    // verify it against the song after queue replacement or loading an older save.
    private var selectedSlot by mutableIntStateOf(-1)
    private val queueIndex by derivedStateOf {
        val id = track?.id ?: return@derivedStateOf -1
        if (upcoming.getOrNull(selectedSlot)?.id == id) selectedSlot
        else upcoming.indexOfFirst { it.id == id }
    }

    // A queue is replaced on edit. Keep a read-only view of that snapshot so preloading
    // one cover never copies the entire tail and prefix of a long playlist.
    internal val nextInQueue: List<TrackSummary> get() = QueueSongs(pendingRows)
    internal val pendingRows by derivedStateOf {
        val songs = rows
        val start = queueIndex + 1
        when {
            start == 0 -> songs
            fmActive || playbackMode == PlaybackMode.InOrder -> songs.subList(start, songs.size)
            else -> object : AbstractList<QueueRow>() {
                override val size = songs.size - 1
                override fun get(index: Int): QueueRow {
                    if (index !in indices) throw IndexOutOfBoundsException(index.toString())
                    return songs[(start + index) % songs.size]
                }
            }
        }
    }

    var track by mutableStateOf<TrackSummary?>(null)
        private set

    private val trackPalettes = mutableStateMapOf<String, AmbientPalette>()

    internal fun trackPalette(sleeve: Sleeve) =
        trackPalettes[sleeve.sampleKey]

    internal fun artworkPalette(sleeve: Sleeve): AmbientPalette =
        trackPalette(sleeve) ?: if (repository === LocalIeyRepository) sleeve.palette else basePalette

    private val paletteOrder = ArrayDeque<String>()

    internal fun cacheTrackPalette(sleeve: Sleeve, palette: AmbientPalette) {
        val key = sleeve.sampleKey
        if (key !in trackPalettes) {
            if (paletteOrder.size >= 512) {
                // The player may stay open while hundreds of other covers are sampled.
                if (paletteOrder.first() == track?.sleeve?.sampleKey) paletteOrder.addLast(paletteOrder.removeFirst())
                trackPalettes.remove(paletteOrder.removeFirst())
            }
            paletteOrder.addLast(key)
        }
        trackPalettes[key] = palette
    }

    internal val sampledPalette get() = track?.sleeve?.let(::trackPalette)

    internal val playbackPalette
        get() = if (style == BackgroundStyle.PureTheme) basePalette else ambientPalette

    internal val ambientPalette
        get() = track?.sleeve?.let(::artworkPalette) ?: basePalette

    var stream by mutableStateOf<StreamResolution?>(null)
        private set

    var verses by mutableStateOf<LyricDocument?>(null)
        private set

    var lyricsFailed by mutableStateOf(false)
        private set

    internal var dailyRetry by mutableIntStateOf(0)
    internal var playlistsRetry by mutableIntStateOf(0)
    private var songsLoad by mutableStateOf(RecommendationState.Loading)
    private var playlistsLoad by mutableStateOf(RecommendationState.Loading)
    val songsStatus get() = songsLoad.label("曲目", daily.isEmpty())
    val playlistsStatus get() = playlistsLoad.label("歌单", playlists.isEmpty())
    internal val recommendationsUnavailable get() = daily.isEmpty() && playlists.isEmpty() &&
        songsLoad.unavailable && playlistsLoad.unavailable
    internal val retryingRecommendations get() = songsLoad == RecommendationState.Retrying ||
        playlistsLoad == RecommendationState.Retrying

    var positionMs by mutableLongStateOf(initialPositionSeconds * 1000L)
        private set

    val seconds
        get() = (positionMs / 1000).toInt()

    var playbackError by mutableStateOf<String?>(null)
        private set

    var nickname by mutableStateOf<String?>(null)
        private set

    internal val isGuest: Boolean
        get() = nickname == null && repository is QrLoginRepository

    var account by mutableStateOf<Listener?>(null)
        private set
    internal var savedCatalog by mutableStateOf<SavedCatalogLibrary?>(null)
        private set

    var userLists by mutableStateOf(emptyList<PlaylistSummary>())
        private set
    val libraryPlaylists by derivedStateOf { userLists.filterNot { it.isLikedPlaylist } }
    private val playlistLock = Mutex()
    private val playlistEdits = mutableStateMapOf<ULong, PlaylistSummary?>()
    internal var libraryListsReady by mutableStateOf(false)
        private set
    internal var playlistDestination by mutableStateOf<PlaylistDestination?>(null)
    internal var playlistDraft by mutableStateOf<PlaylistDraft?>(null)
    internal val editablePlaylists get() = libraryPlaylists.filter { it.libraryKind == PlaylistKind.Created }
    internal var changingPlaylist by mutableStateOf<ULong?>(null)
        private set

    internal fun ownsPlaylist(list: PlaylistSummary) = list.isLikedPlaylist || list.libraryKind == PlaylistKind.Created ||
        userLists.any { it.id == list.id && (it.isLikedPlaylist || it.libraryKind == PlaylistKind.Created) }

    internal fun isPlaylistSaved(list: PlaylistSummary): Boolean = when {
        list.id in playlistEdits -> playlistEdits[list.id] != null
        libraryListsReady -> userLists.any { it.id == list.id }
        else -> list.libraryKind == PlaylistKind.Saved
    }

    internal var charts by mutableStateOf(emptyList<OfficialChart>())
        private set

    var newSongs by mutableStateOf(emptyList<TrackSummary>())
        private set

    private var recorded by mutableStateOf(emptyList<RecentPlay>())
    internal var history by mutableStateOf(ListeningHistory(historyStore))
        private set
    internal val recentHistory by derivedStateOf {
        (history.value.plays + recorded).sortedByDescending { it.playedAtMs }.distinctBy { it.track.id }
    }
    val recent by derivedStateOf { recentHistory.map { it.track } }

    var date by mutableStateOf(today())
        private set

    private var weekly by mutableStateOf<PlayStats?>(null)
    internal val weeklyRanking get() = weekly?.ranking.orEmpty()
    internal var allTimeRanking by mutableStateOf<List<ListeningRank>?>(null)
        private set

    internal fun firstListeningDay() = listeningTime?.firstRecordedDay()

    internal fun storedWeek(monday: kotlinx.datetime.LocalDate = date.minus(date.dayOfWeek.ordinal, DateTimeUnit.DAY)): List<Long> {
        return List(7) { index ->
            listeningTime?.seconds(monday.plus(index, DateTimeUnit.DAY)) ?: 0L
        }
    }

    private var deviceSeconds by mutableStateOf(storedWeek())
    internal val awaitingWeekStats: Boolean
        get() = weekly == null && feedStatus[Feed.Stats] == "正在加载" && deviceSeconds.all { it == 0L }

    val stats: PlayStats
        get() =
            PlayStats(
                List(7) { index ->
                    (weekly?.secondsByDay?.get(index) ?: 0L) + deviceSeconds[index]
                },
                weekly?.ranking.orEmpty(),
            )

    internal fun refreshDate() {
        val now = today()
        if (now == date) return
        val monday = now.minus(now.dayOfWeek.ordinal, DateTimeUnit.DAY)
        val changedWeek = date !in monday..monday.plus(6, DateTimeUnit.DAY)
        date = now
        allTimeRanking = null
        if (changedWeek) {
            deviceSeconds = storedWeek()
            weekly = null
        }
    }

    // A missing status means the request succeeded, including a genuinely empty result.
    private val initialFeedStatus = Feed.entries.associateWith { "正在加载" }
    internal val feedStatus = mutableStateMapOf<Feed, String>().apply { putAll(initialFeedStatus) }
    private val favoriteEdits = mutableMapOf<ULong, Boolean>()
    private val likesLock = Mutex()
    private var likedIds by mutableStateOf(emptySet<ULong>())
    val likedCount
        get() = likedIds.size

    fun isLiked(id: ULong) = id in likedIds

    private val heartCounts = RecentDetails<Long>(256)
    private val heartRequests = Semaphore(3)
    private val heartLocks = Array(32) { Mutex() }
    private val songContexts = RecentDetails<SongContext>(16)
    internal fun songContext(id: ULong) = songContexts[id] ?: SongContext().also { songContexts.put(id, it) }
    private val lyricCache = RecentDetails<LyricDocument>(12)
    internal var lyricsRetry by mutableIntStateOf(0)

    internal fun cachedHearts(id: ULong) = heartCounts[id]

    internal suspend fun loadHearts(id: ULong): Long? = heartLocks[(id % 32uL).toInt()].withLock {
        heartCounts[id] ?: heartRequests.withPermit {
            val liked = isLiked(id)
            val generation = accountGeneration
            repository.songHearts(id)?.also {
                if (generation == accountGeneration && liked == isLiked(id)) heartCounts.put(id, it)
            }
        }
    }

    internal var notice by mutableStateOf<PlayerNotice?>(null)

    var fmActive by mutableStateOf(false)
        private set

    var fmLoading by mutableStateOf(false)
        private set

    internal var selectionVersion = 0
        private set

    internal var accountGeneration by mutableLongStateOf(0L)
        private set

    private suspend fun <T> sessionRequest(loader: suspend () -> T, accept: (T) -> Unit, failure: () -> Unit) {
        val generation = accountGeneration
        request(loader, { if (accountGeneration == generation) accept(it) }, {
            if (accountGeneration == generation) failure()
        })
    }

    private suspend fun <T> load(feed: Feed, loader: suspend () -> T, accept: (T) -> Unit) {
        feedStatus[feed] = "正在加载"
        sessionRequest(
            loader,
            {
                accept(it)
                feedStatus.remove(feed)
            },
            { feedStatus[feed] = "加载失败" },
        )
    }

    private val retries = mutableStateMapOf<Feed, Int>()
    internal fun retryFeed(feed: Feed) { retries[feed] = (retries[feed] ?: 0) + 1 }
    internal fun feedVersion(feed: Feed) = accountGeneration to retries[feed]

    internal val libraryRequests = mapOf<Feed, suspend () -> Unit>(
        Feed.Account to {
            load(
                Feed.Account,
                repository::listener,
                {
                    if (repository is QrLoginRepository && it != null &&
                        (nickname == null || account?.id?.let { old -> old != it.id } == true)) {
                        history = ListeningHistory(historyStore)
                    }
                    account = it
                    if (savedCatalog?.owner != it?.id) {
                        savedCatalog = if (it != null && repository is SavedCatalogRepository)
                            SavedCatalogLibrary(it.id, repository) else null
                    }
                    nickname = it?.nickname ?: nickname
                },
            )
        },
        Feed.Recent to { load(Feed.Recent, repository::recentHistory) { recorded = it } },
        Feed.Lists to {
            val generation = accountGeneration
            playlistLock.withLock {
                if (generation != accountGeneration) return@withLock
                load(Feed.Lists, repository::userPlaylists) { fetched ->
                    if (repository is QrLoginRepository) playlistEdits.clear()
                    userLists = fetched.filterNot { it.id in playlistEdits } + playlistEdits.values.filterNotNull()
                    libraryListsReady = true
                }
            }
        },
        Feed.Likes to {
            val generation = accountGeneration
            likesLock.withLock {
                if (generation != accountGeneration) return@withLock
                load(Feed.Likes, repository::likedSongs) { collection ->
                    val offline = repository !is QrLoginRepository
                    val merged =
                        if (offline)
                            (favorites + collection.tracks)
                                .distinctBy { it.id }
                                .filter { favoriteEdits[it.id] != false }
                        else collection.tracks
                    favorites.clear()
                    favorites.addAll(merged)
                    likedIds =
                        if (offline) merged.mapTo(mutableSetOf()) { it.id } else collection.ids
                }
            }
        },
    )

    internal var listenerDetails by mutableStateOf<ListenerDetails?>(null)
        private set

    internal suspend fun loadListenerDetails(owner: ULong) {
        if (account?.id != owner || listenerDetails != null) return
        load(Feed.Profile, { repository.listenerDetails(owner) }) {
            if (account?.id == owner) listenerDetails = it
        }
    }

    private var statsRequest: Pair<Long, LocalDate>? = null
    // The cloud endpoint walks every page. Reuse the desktop preview when opening the collection.
    private val cloudDetails = RecentDetails<CloudContents>(1)

    internal fun invalidateCloud(owner: ULong) = cloudDetails.remove(owner)

    internal suspend fun cloudContents(owner: ULong): CloudContents {
        cloudDetails[owner]?.let { return it }
        val generation = accountGeneration
        return (repository as TrackCollections).cloudTracks(owner).also {
            if (generation == accountGeneration) cloudDetails.put(owner, it)
        }
    }

    private val statsLock = Mutex()
    internal suspend fun loadStats() = statsLock.withLock {
        val key = accountGeneration to date
        if (statsRequest != key) load(Feed.Stats, repository::playStats) {
            weekly = it
            statsRequest = key
        }
    }

    internal suspend fun loadAllTimeRanking() {
        val source = repository as? ListeningRankRepository ?: return
        if (nickname != null && allTimeRanking == null) load(Feed.AllTimeRanking, source::allTimeRanking) { allTimeRanking = it }
    }

    private var chartsRequest: Pair<Long, LocalDate>? = null
    private val chartsLock = Mutex()
    internal suspend fun loadCharts() = chartsLock.withLock {
        val key = accountGeneration to date
        if (chartsRequest != key) load(Feed.Charts, repository::chartCatalog) {
            charts = it.map(::OfficialChart)
            chartsRequest = key
        }
    }

    private var newSongsRequest: Pair<Long, LocalDate>? = null
    private val newSongsLock = Mutex()

    private suspend fun recommendedSongs(): List<TrackSummary> {
        val key = accountGeneration to date
        return newSongsLock.withLock {
            if (newSongsRequest == key) return@withLock newSongs
            val tracks = repository.newSongs()
            if (key == (accountGeneration to date)) {
                newSongs = tracks
                newSongsRequest = key
            }
            tracks
        }
    }

    internal suspend fun loadNewSongs() = load(Feed.NewSongs, ::recommendedSongs) {}

    private var listeningSelection = 0

    internal fun listened(song: TrackSummary) {
        history.record(song, Clock.System.now().toEpochMilliseconds(), listeningSelection)
    }

    internal fun countSecond() {
        refreshDate()
        val index = date.dayOfWeek.ordinal
        val next = deviceSeconds[index] + 1
        deviceSeconds = deviceSeconds.toMutableList().apply { this[index] = next }
        listeningTime?.save(date, next)
    }

    private var fmSongs by mutableStateOf(emptyList<TrackSummary>())
    private val discardedFm = mutableSetOf<ULong>()
    private val fmLock = Mutex()
    internal var pendingFmNext by mutableStateOf<Int?>(null)
        private set
    private var fmIndex by mutableIntStateOf(0)
    internal val fmTrack
        get() = if (fmActive) track else fmSongs.getOrNull(fmIndex)

    internal var fmStatus by mutableStateOf("")
        private set

    internal var radioMode by mutableStateOf(RadioMode.DEFAULT)
        private set


    private suspend fun nextRadioBatch(): List<TrackSummary> =
        if (radioMode == RadioMode.DEFAULT) repository.personalFm()
        else (repository as MoreDiscovery).radioMode(checkNotNull(account).id, radioMode)

    internal suspend fun chooseRadio(mode: RadioMode) {
        val api = repository as? MoreDiscovery ?: return
        val owner = account?.id ?: return
        val version = selectionVersion
        fmLock.withLock {
            if (owner != account?.id || mode == radioMode) return
            fmLoading = true
            try {
                sessionRequest({
                    if (mode == RadioMode.DEFAULT) repository.personalFm() else api.radioMode(owner, mode)
                }, { batch ->
                    val fresh = batch.distinctBy { it.id }.filterNot { it.id in discardedFm }
                    if (fresh.isEmpty()) notice = PlayerNotice("这个模式暂时没有推荐")
                    else if (version == selectionVersion) {
                        radioMode = mode
                        fmSongs = fresh
                        fmIndex = 0
                        fmStatus = ""
                        if (fmActive) play(fresh.first(), fresh, "fm")
                        notice = PlayerNotice("私人 FM　${mode.label}")
                    }
                }, { notice = PlayerNotice("暂时无法切换 FM 模式") })
            } finally { fmLoading = false }
        }
    }

    internal suspend fun dislikeDaily(song: TrackSummary) {
        val api = repository as? MoreDiscovery ?: return
        val owner = account?.id ?: return
        if (daily.none { it.id == song.id }) return
        sessionRequest({ api.dislikeDaily(owner, song.id) }, {
            daily = daily.filterNot { it.id == song.id }
            notice = PlayerNotice("已向每日推荐反馈")
        }, { notice = PlayerNotice("每日推荐反馈失败") })
    }

    internal suspend fun prepareFm() {
        val generation = accountGeneration
        fmLock.withLock {
            if (generation != accountGeneration || fmSongs.isNotEmpty()) return@withLock
            fmLoading = true
            try {
                sessionRequest(
                    ::nextRadioBatch,
                    { batch ->
                        fmSongs = batch.distinctBy { it.id }.filterNot { it.id in discardedFm }
                        fmIndex = 0
                        fmStatus = if (fmSongs.isEmpty()) "暂无 FM 曲目" else ""
                    },
                    { fmStatus = "私人 FM 加载失败" },
                )
            } finally {
                if (generation == accountGeneration) fmLoading = false
            }
        }
    }

    internal suspend fun toggleFm() {
        if (fmActive) {
            togglePlayback()
            return
        }
        val version = selectionVersion
        prepareFm()
        if (version != selectionVersion) return
        val song = fmTrack
        if (song == null) playbackError = fmStatus else play(song, fmSongs, "fm")
    }

    internal suspend fun advanceFm(discard: Boolean) {
        val current = fmTrack ?: return
        val version = selectionVersion
        val generation = accountGeneration
        fmLock.withLock {
            if (version != selectionVersion || generation != accountGeneration || current.id != fmTrack?.id) return
            if (discard && nickname == null && repository is AccountLoginRepository) {
                requestLogin()
                return
            }
            fmLoading = true
            try {
                val index = fmSongs.indexOfFirst { it.id == current.id }
                val played = fmSongs.take(index + 1).filterNot { it.id in discardedFm || discard && it.id == current.id }
                var pending = fmSongs.drop(index + 1).filterNot { it.id in discardedFm }
                if (discard) {
                    var accepted = false
                    val listened = if (fmActive) seconds.coerceAtLeast(0).toUInt() else 0u
                    sessionRequest({ repository.discardFmTrack(current.id, listened) }, { accepted = true }, {
                        notice = PlayerNotice("这首歌未能从私人 FM 移除，请重试")
                    })
                    if (!accepted) return
                    discardedFm += current.id
                    val selected = fmSongs.getOrNull(fmIndex)
                    if (selected?.id == current.id) {
                        fmSongs = pending
                        fmIndex = 0
                    } else {
                        fmSongs = fmSongs.filterNot { it.id == current.id }
                        fmIndex = fmSongs.indexOfFirst { it.id == selected?.id }.coerceAtLeast(0)
                    }
                    if (fmActive && track?.id == current.id) {
                        audio?.stop()
                        playing = false
                        stoppedAtQueueEnd = true
                        rows = pending.map(::row)
                    } else if (fmActive) rows = rows.filterNot { it.song.id == current.id }
                }
                if (version != selectionVersion || generation != accountGeneration) return
                if (pending.isEmpty()) {
                    var fresh = emptyList<TrackSummary>()
                    var failed = false
                    sessionRequest(::nextRadioBatch, { fresh = it.distinctBy(TrackSummary::id) }, { failed = true })
                    if (version != selectionVersion || generation != accountGeneration) return
                    val eligible = fresh.filterNot { it.id == current.id || it.id in discardedFm }
                    val heard = played.mapTo(mutableSetOf()) { it.id }
                    pending = eligible.filterNot { it.id in heard }.ifEmpty { eligible }
                    if (pending.isEmpty()) {
                        fmStatus = if (failed) "私人 FM 加载失败" else "暂时没有新的 FM 推荐"
                        notice = PlayerNotice(fmStatus)
                        return
                    }
                }
                val pendingIds = pending.mapTo(mutableSetOf()) { it.id }
                fmSongs = played.filterNot { it.id in pendingIds }.takeLast(30) + pending
                fmStatus = ""
                play(pending.first(), fmSongs, "fm")
            } finally {
                if (generation == accountGeneration) fmLoading = false
            }
        }
    }

    internal suspend fun bufferFmTail(id: ULong) {
        val owner = accountGeneration
        fmLock.withLock {
            fun atTail() = owner == accountGeneration && fmActive && track?.id == id && upcoming.lastOrNull()?.id == id
            if (!atTail()) return
            sessionRequest(::nextRadioBatch, { batch ->
                if (atTail()) {
                    val past = fmSongs.mapTo(mutableSetOf()) { it.id }
                    val eligible = batch.distinctBy { it.id }.filterNot { it.id == id || it.id in discardedFm }
                    val fresh = eligible.filterNot { it.id in past }
                    if (fresh.isNotEmpty()) {
                        fmSongs = fmSongs.takeLast(30) + fresh
                        rows = fmSongs.map(::row)
                        fmIndex = fmSongs.indexOfFirst { it.id == id }
                    }
                }
            }, { /* The end-of-track request will retry if prefetch was offline. */ })
        }
    }

    internal suspend fun finishFmStep() {
        val version = pendingFmNext ?: return
        try {
            if (fmActive && version == selectionVersion) advanceFm(false)
        } finally {
            if (pendingFmNext == version) pendingFmNext = null
        }
    }

    internal var queueSource by mutableStateOf<String?>("daily")
        private set
    internal var playlistQueueVersion by mutableIntStateOf(0)
        private set
    private var playlistTracksFetched by mutableIntStateOf(0)
    private val manualPlaylistTracks = mutableSetOf<ULong>()
    private var playlistOrder by mutableStateOf<List<ULong>?>(null)

    val recommendationTitle
        get() = if (isGuest) "推荐新歌" else "每日推荐"

    var playing by mutableStateOf(audio == null && sessionStore == null)
        private set

    var preferredQuality by mutableStateOf(playbackPreferences?.quality ?: repository.defaultQuality)
        private set

    internal class QualityChange(val id: ULong, val quality: Quality, val generation: Long,
        val previous: RequestedAudioController.Request?)
    internal var qualityChange by mutableStateOf<QualityChange?>(null)
        private set
    internal var qualityMessage by mutableStateOf<String?>(null)
        private set

    private val qualityOptions = RecentDetails<Set<Quality>>(32)
    internal fun cachedQualities(id: ULong) = qualityOptions[id]

    internal suspend fun loadQualities(id: ULong): Set<Quality> {
        val generation = accountGeneration
        val levels = repository.songQualities(id) ?: Quality.entries.toSet()
        if (generation == accountGeneration) qualityOptions.put(id, levels)
        return levels
    }

    internal fun switchQuality(quality: Quality) {
        val id = track?.id?.takeUnless { it.isDeviceSong } ?: return
        preferQuality(quality)
        if (stream?.actualQuality == quality && stream?.availability == Availability.Playable && playbackError == null) return
        val previous = (audio as? RequestedAudioController)?.requests?.value
        qualityChange = QualityChange(id, quality, accountGeneration, previous)
    }

    internal suspend fun applyQuality(change: QualityChange) {
        fun current() = qualityChange === change && track?.id == change.id && accountGeneration == change.generation
        try {
            if (!current()) return
            val next = repository.streamInfo(change.id, change.quality)
            if (!current()) return
            val old = stream?.takeIf { it.songId == change.id }
            val full = old?.availability == Availability.Playable
            qualityMessage = when {
                next.songId != change.id || next.availability !in listOf(Availability.Playable, Availability.TrialOnly) ||
                    (audio != null && next.url.isNullOrBlank()) -> "本曲暂时无法切换到该音质"
                full && next.availability == Availability.TrialOnly -> "未能切换，已保留当前音质"
                old?.actualQuality != null && next.actualQuality != change.quality && (full || next.availability == old.availability) ->
                    "未获得所选音质，继续使用${old.actualQuality.label}"
                else -> {
                    val controller = audio as? RequestedAudioController
                    if (controller == null || controller.replaceStream(change.previous, next, positionMs, playing)) {
                        stream = next
                        playbackError = null
                        resumeSeek = null
                    }
                    null
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (current()) qualityMessage = "音质切换失败，请重试"
        } finally {
            if (qualityChange === change) qualityChange = null
        }
    }

    fun preferQuality(quality: Quality) {
        qualityChange = null
        qualityMessage = null
        preferredQuality = quality
        playbackPreferences?.quality = quality
    }

    private var lastAudibleVolume = playbackPreferences?.volume?.takeIf { it > 0f && it <= 1f } ?: 1f
    var volume by mutableFloatStateOf(if (playbackPreferences?.muted == true) 0f else lastAudibleVolume)
        private set

    internal var equalizer by mutableStateOf(EqualizerSettings.decode(appearance.equalizer))
        private set

    internal fun equalize(value: EqualizerSettings, save: Boolean = true) {
        equalizer = value
        (audio as? EqualizerOutput)?.equalize(value.bands, value.balance)
        if (save) updateAppearance(appearance.copy(equalizer = value.encode()))
    }

    init {
        equalize(equalizer, save = false)
        if (volume != 1f) audio?.setVolume(volume)
    }

    fun saveVolume() {
        playbackPreferences?.volume = lastAudibleVolume
        playbackPreferences?.muted = volume == 0f
    }

    internal fun rememberPlayback(enabled: Boolean) {
        playbackPreferences?.rememberPosition = enabled
        rememberPosition = enabled
    }

    private fun checkpoint(periodic: Boolean): PlaybackSession? {
        val song = track ?: return null
        if (upcoming.isEmpty()) return null
        val position = if (periodic && playing) positionMs / 15_000L * 15_000L else positionMs
        return PlaybackSession(savedQueue, Playhead(song.id, position, queueIndex))
    }

    internal suspend fun savePlaybackOnExit() {
        try { history.flush() } catch (_: okio.IOException) { }
        val owner = resumeOwner ?: return
        if (!rememberPosition || resumeReadyOwner != owner) return
        val saved = checkpoint(periodic = false) ?: return
        try { sessionStore?.save(owner, saved) } catch (_: okio.IOException) { }
    }

    internal suspend fun observePlaybackSession() {
        val store = sessionStore ?: return
        val owner = resumeOwner ?: return
        if (!rememberPosition) {
            resumeReadyOwner = null
            try { store.clear(owner) } catch (_: okio.IOException) { notice = PlayerNotice("上次播放记录未能清除") }
            return
        }
        val version = selectionVersion
        val saved = store.read(owner)
        if (owner != resumeOwner || !rememberPosition) return
        if (saved != null && version == 0 && selectionVersion == version) {
            restorePlayback(saved)
            if (autoResume && !stoppedAtQueueEnd && track != null && audio != null) togglePlayback()
        }
        resumeReadyOwner = owner
        var reported = false
        var storedQueue = saved != null
        // Dragging can cross dozens of rows. Persist the final order on release or cancellation.
        // savePlaybackOnExit still takes a live checkpoint if the app closes mid-gesture.
        snapshotFlow { if (draggingQueue) null else resumeOwner to checkpoint(periodic = true) }.collect { update ->
            val (listener, value) = update ?: return@collect
            if (listener == owner && resumeOwner == owner && rememberPosition && resumeReadyOwner == owner) try {
                if (value != null) store.save(owner, value)
                else if (storedQueue) store.clear(owner)
                storedQueue = value != null
                reported = false
            } catch (_: okio.IOException) {
                if (!reported) notice = PlayerNotice("播放进度未能保存到本机")
                reported = true
            }
        }
    }

    private fun restorePlayback(saved: PlaybackSession) {
        val data = saved.queue
        val slot = saved.head.queueIndex.takeIf { data.tracks.getOrNull(it)?.id == saved.head.songId }
            ?: data.tracks.indexOfFirst { it.id == saved.head.songId }
        val song = data.tracks.getOrNull(slot) ?: return
        val radio = data.source == "fm"
        val restored = data.tracks.map(::row)
        val current = restored[slot]
        val originals = if (radio) null else data.restoreOrder(restored)
        val positions = data.sourcePositions?.takeIf { it.size == restored.size }
        (originals ?: restored).forEachIndexed { index, row -> row.sourceIndex = positions?.get(index) ?: index }
        if (playbackMode == PlaybackMode.Shuffle && originals != null) {
            rows = restored
            originalOrder = originals
            selectedSlot = slot
        } else setPlaybackOrder(originals ?: restored, current, radio)
        queueSource = if (data.source == "profile-week") "stats/week" else data.source
        playlistTracksFetched = data.fetched
        playlistOrder = data.playlistOrder
        manualPlaylistTracks.clear()
        manualPlaylistTracks.addAll(data.manualIds)
        fmActive = radio
        if (radio) {
            fmSongs = data.tracks
            fmIndex = selectedSlot
        }
        if (track?.id != song.id) {
            qualityChange = null
            qualityMessage = null
            stream = null
            verses = null
        }
        track = song
        playbackError = null
        lyricsFailed = false
        playing = false
        positionMs = saved.head.positionMs.coerceIn(0L, song.durationMs.coerceAtLeast(0L))
        stoppedAtQueueEnd = positionMs > 0 && positionMs == song.durationMs
        resumeSeek = positionMs.takeIf { audio != null && it > 0 && !stoppedAtQueueEnd }
    }

    fun adjustVolume(value: Float) {
        if (!value.isFinite()) return
        val next = value.coerceIn(0f, 1f)
        if (next == volume) return
        volume = next
        if (next > 0f) lastAudibleVolume = next
        audio?.setVolume(next)
    }

    fun toggleMute() {
        adjustVolume(if (volume == 0f) lastAudibleVolume else 0f)
        saveVolume()
    }

    var startupTab by preference(AppearanceSettings::startupTab) { copy(startupTab = it) }

    var compactRail by preference(AppearanceSettings::compactRail) { copy(compactRail = it) }

    private val pins = appearance.pinnedLists.split(',').filter { '/' in it }.toMutableStateList()
    private val pinOrder by derivedStateOf {
        val prefix = "${account?.id ?: 0uL}/"
        buildMap {
            pins.forEachIndexed { rank, key ->
                if (key.startsWith(prefix)) key.removePrefix(prefix).toULongOrNull()?.let { put(it, rank) }
            }
        }
    }
    internal fun pinned(id: ULong) = id in pinOrder
    internal fun togglePin(id: ULong) {
        val key = "${account?.id ?: 0uL}/$id"
        if (!pins.remove(key)) pins.add(0, key)
        updateAppearance(appearance.copy(pinnedLists = pins.joinToString(",")))
    }
    internal val orderedPlaylists by derivedStateOf {
        val ranks = pinOrder
        if (ranks.isEmpty()) libraryPlaylists else libraryPlaylists.sortedBy { ranks[it.id] ?: Int.MAX_VALUE }
    }
    internal val pinnedPlaylists by derivedStateOf { orderedPlaylists.takeWhile { pinned(it.id) } }

    var syncListens: Boolean
        get() = appearance.syncListens
        set(value) {
            heard.reset()
            updateAppearance(appearance.copy(syncListens = value))
        }

    // Keep edit order across restarts. Resolve the bounded list only on song or offset changes.
    private var offsets by mutableStateOf(appearance.lyricOffsets.split(',').mapNotNull { pair ->
        val id = pair.substringBefore(':').toULongOrNull() ?: return@mapNotNull null
        val offset = pair.substringAfter(':', "").toLongOrNull() ?: return@mapNotNull null
        id to offset.coerceIn(-15000L, 15000L)
    }.takeLast(200))
    private val currentOffset by derivedStateOf {
        val id = track?.id
        offsets.lastOrNull { it.first == id }?.second ?: 0L
    }
    var lyricOffset: Long
        get() = currentOffset
        set(value) {
            val id = track?.id ?: return
            val others = offsets.filterNot { it.first == id }
            offsets = if (value == 0L) others else others.takeLast(199) + (id to value.coerceIn(-15000L, 15000L))
            updateAppearance(appearance.copy(lyricOffsets = offsets.joinToString(",") { "${it.first}:${it.second}" }))
        }

    var lyricSize by preference(AppearanceSettings::lyricSize) { copy(lyricSize = it) }
    var lyricTranslations by preference(AppearanceSettings::lyricTranslations) { copy(lyricTranslations = it) }
    var lyricRomanization by preference(AppearanceSettings::lyricRomanization) { copy(lyricRomanization = it) }
    var systemMedia by preference(AppearanceSettings::systemMedia) { copy(systemMedia = it) }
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
    var dark: Boolean
        get() = themeMode.isDark(systemDark)
        set(value) { themeMode = if (value) ThemeMode.Dark else ThemeMode.Light }
    var reduced by preference(AppearanceSettings::reducedMotion) { copy(reducedMotion = it) }
    var style by preference(AppearanceSettings::style) { copy(style = it) }
    var paletteStyle by preference(AppearanceSettings::paletteStyle) { copy(paletteStyle = it) }

    var appPalette by preference(AppearanceSettings::appPalette) { copy(appPalette = it, useCustom = false) }
    internal val customRgb get() = appearance.customRgb
    internal val usingCustom get() = appearance.useCustom && customRgb != null
    internal val basePalette by derivedStateOf {
        val rgb = appearance.customRgb
        if (appearance.useCustom && rgb != null) AmbientPalette(androidx.compose.ui.graphics.Color(rgb or 0xff000000.toInt()))
        else appearance.appPalette.palette
    }
    internal fun useCustomColor(rgb: Int) {
        updateAppearance(appearance.copy(customRgb = rgb and 0xffffff, useCustom = true))
    }

    // Subscribe each reader to one setting. For example, adjusting lyric timing
    // should not invalidate every row that reads the motion preference.
    private fun <T> preference(
        read: (AppearanceSettings) -> T,
        write: AppearanceSettings.(T) -> AppearanceSettings,
    ) = object : ReadWriteProperty<PlayerState, T> {
        private val selected by derivedStateOf(structuralEqualityPolicy()) { read(appearance) }

        override fun getValue(thisRef: PlayerState, property: KProperty<*>) = selected

        override fun setValue(thisRef: PlayerState, property: KProperty<*>, value: T) {
            updateAppearance(appearance.write(value))
        }
    }

    private fun updateAppearance(settings: AppearanceSettings) {
        if (settings == appearance) return
        appearance = settings
        appearanceStore?.save(settings)
    }
    var expansionTarget by mutableFloatStateOf(expanded)
    internal var floatingPlayer by mutableStateOf(false)
    internal var commentDrafts: CommentDrafts? = null
    internal var pane by mutableStateOf<ListeningPane?>(null)
    internal var pinned by mutableStateOf(false)
    internal var paneDocked by mutableStateOf(false)
    internal var inspected by mutableStateOf<TrackSummary?>(null)
    internal var roomOrigin: androidx.compose.ui.geometry.Rect? = null
    internal var inboxOrigin: androidx.compose.ui.geometry.Offset? = null
    internal var inbox by mutableStateOf(InboxState())
        private set
    internal val inboxStore get() = sessionStore as? InboxReadStore
    internal val messageCount get() = inbox.counts.values.sum()
    internal var chatPeer by mutableStateOf<Correspondent?>(null)
    // A player destination survives a posture change, independent of transient sheets above it.
    internal var playerTool by mutableStateOf<ListeningPane?>(null)
        private set
    internal val playerQueue get() = playerTool == ListeningPane.Queue
    internal val detailPage get() = playerTool == ListeningPane.Details
    var queue: Boolean
        get() = pane == ListeningPane.Queue || playerQueue
        set(value) {
            if (value) showPane(ListeningPane.Queue)
            else {
                if (playerQueue) playerTool = null
                if (pane == ListeningPane.Queue) closePane()
            }
        }
    var lyrics by mutableStateOf(false)
    var commentsTrack: TrackSummary?
        get() = if (pane == ListeningPane.Comments) inspected ?: track else null
        set(value) {
            if (value != null) showPane(ListeningPane.Comments, value)
            else if (pane == ListeningPane.Comments) closePane()
        }
    internal fun showPane(next: ListeningPane, song: TrackSummary? = null) {
        if ((next == ListeningPane.Inbox || next == ListeningPane.Room) && nickname == null) {
            requestLogin()
            return
        }
        if (song != null || next != ListeningPane.Comments && next != ListeningPane.Details) inspected = song
        roomOrigin = null
        pane = next
    }
    internal fun closePane() {
        commentDrafts = null
        pane = null
        inspected = null
        pinned = false
    }
    internal var phonePage: Int
        get() = when {
            playerQueue -> -1
            detailPage -> 2
            lyrics -> 1
            else -> 0
        }
        set(value) {
            playerTool = when (value) {
                -1 -> ListeningPane.Queue
                2 -> ListeningPane.Details
                else -> null
            }
            lyrics = value == 1
        }
    internal fun openPlayer() {
        phonePage = if (openOnLyrics) 1 else 0
        expansionTarget = 1f
    }

    private var searchInput by mutableStateOf("")
    internal var discovery by mutableStateOf(PlaylistCategories(repository))
        private set
    internal var search by mutableStateOf(CatalogSearch("", repository))
        private set
    var query: String
        get() = searchInput
        set(value) {
            searchInput = value
            val term = value.trim()
            if (search.query != term) search = CatalogSearch(term, repository)
        }
    var searchHistory by mutableStateOf(searchHistoryStore?.read() ?: SearchHistory())
        private set
    var searchFocusRequest by mutableIntStateOf(0)
        private set

    fun openSearch() {
        searchFocusRequest++
        open(Tab.Search.name)
    }

    fun consumeSearchFocus() { searchFocusRequest = 0 }

    fun rememberSearch() = updateHistory(searchHistory.adding(query))

    fun setSearchHistoryEnabled(enabled: Boolean) {
        if (enabled != searchHistory.enabled) updateHistory(SearchHistory(enabled))
    }

    fun clearSearchHistory() = updateHistory(searchHistory.copy(terms = emptyList()))

    private fun updateHistory(value: SearchHistory) {
        if (value == searchHistory) return
        searchHistoryStore?.save(value)
        searchHistory = value
    }

    var facet by mutableIntStateOf(4)
    val favorites = mutableStateListOf<TrackSummary>()

    suspend fun loadDaily() {
        songsLoad = songsLoad.start()
        val editionDate = date
        sessionRequest(
            {
                if (repository is RecommendationArchive) repository.todaySelection() ?: DailySelection(recommendedSongs())
                else DailySelection(repository.dailySongs())
            },
            { edition ->
                daily = edition.tracks
                dailyReasons = edition.reasons
                dailyDate = editionDate
                songsLoad = RecommendationState.Ready
                if (track == null && daily.isNotEmpty()) {
                    installQueue(daily, daily.first(), radio = false)
                    track = daily.first()
                    positionMs = positionMs.coerceAtMost(daily.first().durationMs)
                }
            },
            { songsLoad = RecommendationState.Failed },
        )
    }

    // Keep metadata only. A revisit starts with the first page, never a retained
    // composition, decoded cover, or the entire paginated track list.
    private val previews = mutableStateMapOf<ULong, PlaylistDetail>()
    private val previewOrder = mutableListOf<ULong>()
    private val firstPages = RecentDetails<PlaylistDetail>(8)
    // Copies of a paginated detail share its summary. Keep only that small snapshot
    // marker, so finishing playback pagination can still release the full ID list.
    private var queuedSummary: PlaylistSummary? = null
    private val albums = RecentDetails<CatalogDetail>(6)

    internal fun homePreview(id: ULong?) = id?.let { previews[it] }

    internal fun cacheAlbum(id: ULong, detail: CatalogDetail, revision: Int) {
        if (revision == previewRevision && detail.tracks.size <= 100) albums.put(id, detail)
    }

    internal fun cachePlaylist(page: PlaylistDetail, revision: Int) {
        if (revision != previewRevision || page.offset != 0 || page.tracks.size > PageVisit.Playlist.PageSize ||
            (page.trackIds?.size ?: 0) > 10_000) return
        firstPages.put(page.summary.id, page)
    }

    internal suspend fun playlistPage(id: ULong, snapshot: PlaylistDetail?, offset: Int, limit: Int): PlaylistDetail {
        val loaded = if (queuedSummary != null && snapshot?.summary === queuedSummary && queueSource == "playlist/$id")
            originalOrder?.let(::QueueSongs) ?: upcoming else emptyList()
        return repository.playlistPage(id, snapshot, offset, limit, loaded)
    }

    internal var previewRevision by mutableIntStateOf(0)
        private set

    private fun invalidatePlaylistCache() {
        previews.clear()
        previewOrder.clear()
        firstPages.clear()
        queuedSummary = null
        albums.clear()
        previewRevision++
    }

    internal suspend fun loadHomePreview(id: ULong, failure: () -> Unit) {
        previewOrder.remove(id)
        if (id in previews) {
            previewOrder.add(id)
            return
        }
        val revision = previewRevision
        val context = currentCoroutineContext()
        val cached = firstPages[id]?.takeIf { it.tracks.size >= minOf(5, it.totalTracks) }
        request(
            { cached ?: repository.playlistDetail(id, 0, 5) },
            {
                context.ensureActive()
                if (revision == previewRevision) {
                    previewOrder.remove(id)
                    previewOrder.add(id)
                    // Keep large ID lists only in the bounded detail cache. Opening a
                    // preview or starting its queue can continue from that same order.
                    if (cached == null && repository is PlaylistSongReader) cachePlaylist(it, revision)
                    previews[id] = it.copy(tracks = it.tracks.take(5), trackIds = null)
                    if (previewOrder.size > 12) previews.remove(previewOrder.removeAt(0))
                }
            },
            { if (revision == previewRevision) failure() },
        )
    }

    suspend fun loadPlaylists() {
        invalidatePlaylistCache()
        playlistsLoad = playlistsLoad.start()
        sessionRequest(
            { repository.personalizedPlaylists() },
            {
                playlists = it
                playlistsLoad = RecommendationState.Ready
            },
            { playlistsLoad = RecommendationState.Failed },
        )
    }

    internal suspend fun importMusic(locations: suspend () -> List<String>, read: (String) -> DeviceTags) {
        val source = deviceMusic ?: return
        notice = PlayerNotice("正在读取本地音乐")
        request({ source.open().add(locations(), read) },
            { notice = PlayerNotice("已读取 $it 首本地音乐") },
            { notice = PlayerNotice("本地音乐读取失败") })
    }

    suspend fun loadLyrics(id: ULong) {
        if (track?.id != id) return
        lyricsFailed = false
        if (id.isDeviceSong) {
            sessionRequest({ deviceMusic?.open()?.lyrics(id) ?: LyricDocument(emptyList()) },
                { if (track?.id == id) verses = it }, { if (track?.id == id) lyricsFailed = true })
            return
        }
        val cloudSource = queueSource?.substringBefore('/') == "cloud"
        if (!cloudSource) lyricCache[id]?.let { verses = it; return }
        sessionRequest(
            {
                val owner = account?.id
                val api = repository as? ListeningServices
                if (queueSource?.substringBefore('/') == "cloud" && owner != null && api != null) {
                    val cloud = try { api.cloudLyrics(owner, id) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { null }
                    cloud?.takeIf { it.lines.isNotEmpty() } ?: repository.lyrics(id)
                } else repository.lyrics(id)
            },
            {
                if (!cloudSource && it.lines.isNotEmpty()) lyricCache.put(id, it)
                if (track?.id == id) verses = it
            },
            { if (track?.id == id) lyricsFailed = true },
        )
    }

    private data class PreparedStream(val generation: Long, val quality: Quality, val stream: StreamResolution)
    private var prepared: PreparedStream? = null

    internal suspend fun prepareNext(id: ULong) {
        if (id.isDeviceSong) return
        val generation = accountGeneration
        val quality = preferredQuality
        val stream = try { repository.streamInfo(id, quality) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { return }
        if (generation == accountGeneration && stream.availability == Availability.Playable &&
            stream.expiresAtEpochMs != null && stream.url != null) prepared = PreparedStream(generation, quality, stream)
    }

    internal suspend fun resolvePlayback(id: ULong): StreamResolution {
        val cached = prepared
        if (cached?.stream?.songId == id) {
            prepared = null
            if (cached.generation == accountGeneration && cached.quality == preferredQuality &&
                (cached.stream.expiresAtEpochMs ?: 0L) > Clock.System.now().toEpochMilliseconds() + 30_000) return cached.stream
        }
        return repository.streamInfo(id, preferredQuality)
    }

    suspend fun loadStream(id: ULong) =
        sessionRequest(
            { repository.streamInfo(id, preferredQuality) },
            {
                if (track?.id == id) {
                    stream = it
                    if (
                        it.availability == Availability.Playable ||
                            it.availability == Availability.TrialOnly
                    )
                        seekMs(positionMs)
                    else playing = false
                }
            },
            { if (track?.id == id) playing = false },
        )

    // Keep the visits themselves so a history traversal restores the same list positions.
    private data class Location(val owner: Tab, val visits: List<PageVisit>)
    private val past = mutableStateListOf<Location>()
    private val future = mutableStateListOf<Location>()
    internal var desktopHistory = false
    internal val canGoBack get() = past.isNotEmpty() || stack.size > 1
    internal val canGoForward get() = future.isNotEmpty()
    private fun location() = Location(tab, tabStacks.getValue(tab).toList())

    // Keep saveable scroll and filter state alive while a visit is reachable through history.
    internal fun retainedVisits(owner: Tab): List<PageVisit> =
        (past.asSequence() + future.asSequence()).filter { it.owner == owner }
            .flatMap { it.visits }.distinct().toList()

    private fun clearHistory() {
        past.clear()
        future.clear()
    }

    private fun MutableList<Location>.record() {
        if (size >= 24) removeAt(0)
        add(location())
    }

    private fun leavingPage() {
        if (desktopHistory) past.record() else past.clear()
        future.clear()
    }

    private fun restore(location: Location, motion: PageMotion) {
        pageMotion = motion
        val visits = tabStacks.getValue(location.owner)
        if (visits != location.visits) {
            visits.clear()
            visits.addAll(location.visits)
        }
        tab = location.owner
    }

    internal fun goBack() {
        if (!canGoBack) return
        val origin = currentVisit.listeningReturn
        future.record()
        if (past.isNotEmpty()) restore(past.removeAt(past.lastIndex), PageMotion.Back)
        else {
            pageMotion = PageMotion.Back
            tabStacks.getValue(tab).removeAt(stack.lastIndex)
        }
        restoreListening(origin)
    }

    internal fun goForward() {
        if (!canGoForward) return
        past.record()
        restore(future.removeAt(future.lastIndex), PageMotion.Open)
    }

    fun selectTab(next: Tab) {
        if (next != tab || stack.size > 1) leavingPage()
        pageMotion = when {
            next == tab -> PageMotion.Back
            next.ordinal > tab.ordinal -> PageMotion.NextTab
            else -> PageMotion.PreviousTab
        }
        if (next == tab) {
            val visits = tabStacks.getValue(next)
            if (visits.size > 1) visits.removeRange(1, visits.size)
        }
        tab = next
    }

    // Search previews and player credits already fetch the full artist response.
    private val artists = linkedMapOf<ULong, CatalogDetail>()
    internal suspend fun artistDetail(id: ULong): CatalogDetail {
        artists[id]?.let { return it }
        val detail = repository.artistTopSongs(id)
        if (artists.size >= 6) artists.remove(artists.keys.first())
        artists[id] = detail
        return detail
    }

    internal suspend fun artistPortrait(id: ULong): String? = try {
        artistDetail(id).let { it.portraitUrl ?: it.entry.coverUrl }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    internal fun showSettings() {
        if (!stack.last().startsWith("settings/")) open("settings")
    }

    internal fun browsePlaylists(category: String = "全部") {
        open("playlists")
        val browser = (currentVisit as PageVisit.Plaza).browser
        browser.recommended = false
        browser.filter(category)
    }

    internal fun openPerson(person: Correspondent, docked: Boolean = false) {
        openFromListening("user/${person.id}", docked)
        (currentVisit as PageVisit.Person).seed = person
    }

    // Hand off between the pager and a navigation entry without travelling via the mini player.
    internal var detailHandoff by mutableIntStateOf(0)
        private set

    internal fun openFromListening(route: String, docked: Boolean, list: PlaylistSummary? = null,
        scrollIndex: Int = 0, scrollOffset: Int = 0) {
        val origin = if (docked || (pane == null && expansionTarget == 0f)) null else
            ListeningReturn(pane, inspected ?: track, chatPeer, phonePage, expansionTarget > .5f, scrollIndex, scrollOffset,
                commentDrafts.takeIf { pane == ListeningPane.Comments })
        if (origin?.fromDetails == true) detailHandoff++
        if (!docked) closePane()
        expansionTarget = 0f
        if (list != null) playlistPreview = list
        // Even a link back to the visible collection has a distinct origin above it.
        if (origin == null) open(route) else {
            leavingPage()
            pageMotion = PageMotion.Open
            tabStacks.getValue(tab).add(visit(route).also { it.listeningReturn = origin })
        }
    }

    private fun restoreListening(origin: ListeningReturn?) {
        if (origin == null) return
        if (origin.fromDetails) detailHandoff++
        if (origin.expanded && track != null) {
            phonePage = origin.playerPage
            expansionTarget = 1f
        }
        if (origin.pane != null) {
            if (origin.pane == ListeningPane.Inbox) chatPeer = origin.peer
            commentDrafts = origin.comments
            showPane(origin.pane, origin.song.takeIf { origin.pane == ListeningPane.Details || origin.pane == ListeningPane.Comments })
        } else if (origin.playerPage == 2 && origin.song != null && origin.song.id != track?.id) {
            showPane(ListeningPane.Details, origin.song)
        }
    }

    fun open(route: String) {
        if (stack.last() == route) return
        leavingPage()
        pageMotion = PageMotion.Open
        tabStacks.getValue(tab).add(visit(route))
    }

    internal var playlistPreview by mutableStateOf<PlaylistSummary?>(null)
        private set

    internal fun openPlaylist(list: PlaylistSummary) {
        playlistPreview = list
        open("list/${list.id}")
    }

    internal var albumPreview by mutableStateOf<CatalogEntry?>(null)
        private set

    internal fun openAlbum(entry: CatalogEntry) {
        albumPreview = entry
        open("album/${entry.id}")
    }

    fun pop() {
        val visits = tabStacks.getValue(tab)
        if (visits.size <= 1) return
        leavingPage()
        pageMotion = PageMotion.Back
        restoreListening(visits.removeAt(visits.lastIndex).listeningReturn)
    }

    private fun installQueue(songs: List<TrackSummary>, first: TrackSummary, radio: Boolean, index: Int = -1) {
        val order = songs.mapIndexed(::sourceRow)
        val current = order.getOrNull(index) ?: order.firstOrNull { it.song.id == first.id }
        if (current == null && !radio && playbackMode == PlaybackMode.Shuffle) {
            val added = row(first)
            setPlaybackOrder(order + added, added, radio)
        } else setPlaybackOrder(order, current, radio)
    }

    private fun setPlaybackOrder(order: List<QueueRow>, current: QueueRow?, radio: Boolean) {
        originalOrder = order.takeIf { !radio && playbackMode == PlaybackMode.Shuffle }
        rows = if (originalOrder == null || current == null) order else order.toMutableList().apply {
            remove(current)
            shuffle()
            add(0, current)
        }
        selectedSlot = rows.indexOf(current)
    }

    internal fun changePlaybackMode(mode: PlaybackMode) {
        if (mode == playbackMode) return
        playbackMode = mode
        playbackPreferences?.mode = mode
        if (!fmActive) setPlaybackOrder(originalOrder ?: rows, rows.getOrNull(queueIndex), radio = false)
    }

    internal fun startShuffled(songs: List<TrackSummary>, source: String) {
        val index = songs.indices.randomOrNull() ?: return
        playbackMode = PlaybackMode.Shuffle
        playbackPreferences?.mode = playbackMode
        playSelection(songs[index], songs, source, replaceQueue = true, sourceIndex = index)
    }

    internal val currentSourceIndex get() = rows.getOrNull(queueIndex)?.sourceIndex ?: -1

    // Search overview and singles share a queue but return to distinct tabs.
    internal fun ownsQueue(source: String?): Boolean =
        source == queueSource || (source != null && queueSource != null &&
            source.removePrefix("combined-") == queueSource?.removePrefix("combined-"))

    internal fun hasQueueFor(source: String) = track != null && ownsQueue(source)

    internal fun playOrToggle(songs: List<TrackSummary>, source: String) {
        if (hasQueueFor(source)) togglePlayback()
        else songs.firstOrNull()?.let { play(it, songs, source) }
    }

    internal fun isCurrentRow(index: Int, songs: List<TrackSummary>, source: String?): Boolean {
        val id = songs[index].id
        if (track?.id != id) return false
        if (!ownsQueue(source)) return true
        val position = currentSourceIndex
        if (position == index) return true
        // A refreshed history can move a song. A playlist preview can also be
        // shorter than the queue, in which case the other copy is still offscreen.
        if (position >= songs.size && source?.startsWith("playlist/") == true) return false
        return songs.getOrNull(position)?.id != id && songs.indexOfFirst { it.id == id } == index
    }

    internal fun selectSong(index: Int, sequence: List<TrackSummary>, source: String?) {
        val song = sequence[index]
        if (ownsQueue(source) && isCurrentRow(index, sequence, source)) togglePlayback()
        else playSelection(song, sequence, source, replaceQueue = false, sourceIndex = index)
    }

    fun play(song: TrackSummary, sequence: List<TrackSummary>, source: String? = null) =
        playSelection(song, sequence, source, replaceQueue = false)

    private fun playSelection(
        song: TrackSummary, sequence: List<TrackSummary>, source: String?, replaceQueue: Boolean, slot: Int = -1, sourceIndex: Int = -1,
        fromRoom: Boolean = false,
    ) {
        if (!fromRoom && together?.multi != null) {
            notice = PlayerNotice("多人一起听中，可从歌曲菜单加入房间队列")
            return
        }
        pendingFmNext = null
        stoppedAtQueueEnd = false
        stoppedAfterSong = false
        if (sleepTimer is SleepTimer.AfterSong && song.id != track?.id) sleepTimer = null
        resumeSeek = null
        // An explicit selection supersedes a pending restore, even if the app exits
        // before the read completes. A default queue loaded by the home page does not.
        resumeReadyOwner = resumeOwner
        selectionVersion++
        listeningSelection++
        val fromPlaylist = source?.startsWith("playlist/") == true
        val reuse = !replaceQueue && ownsQueue(source) && (sequence === upcoming ||
            if (fromPlaylist) playlistTracksFetched >= sequence.size
            else originalOrder?.let { QueueSongs(it) == sequence } ?: queueSongs.matches(sequence))
        // A page may only expose a prefix. Match the original row even after shuffle,
        // drag or pagination. If it was removed, tapping it starts the source again.
        val target = when {
            !reuse -> -1
            slot >= 0 -> slot
            sourceIndex < 0 && track?.id == song.id -> queueIndex
            sourceIndex < 0 -> rows.indexOfFirst { it.song.id == song.id }
            rows.getOrNull(sourceIndex)?.let { it.sourceIndex == sourceIndex && it.song.id == song.id } == true -> sourceIndex
            else -> rows.indexOfFirst { it.sourceIndex == sourceIndex && it.song.id == song.id }
        }
        if (target >= 0) selectedSlot = target
        else {
            playlistTracksFetched = sequence.size
            manualPlaylistTracks.clear()
            val playlist = source?.takeIf { it.startsWith("playlist/") }?.substringAfter('/')?.toULongOrNull()
            queuedSummary = null
            playlistOrder = playlist?.let { id ->
                playlistQueueVersion++
                val page = matchingPage(id, sequence) ?: return@let null
                queuedSummary = page.summary
                page.pendingOrder(sequence.size)
            }
            installQueue(sequence, song, radio = source == "fm", index = sourceIndex)
        }
        queueSource = source
        fmActive = source == "fm"
        if (fmActive) fmIndex = if (slot >= 0) slot else sequence.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
        qualityChange = null
        qualityMessage = null
        if (track?.id != song.id) {
            verses = null
            lyricsFailed = false
            stream = null
        }
        val former = track?.id ?: song.id
        track = song
        roomSample = null
        positionMs = stream?.trialRange?.startMs ?: 0
        playbackError = null
        if (audio == null) playing = stream == null || canPlay()
        else {
            stream = null
            playing = false
            if (!fromRoom) audio.play(song.id)
        }
        // A waiting consumer can run inline on Main.immediate. It must see
        // the new selection's playback state, never the previous playhead.
        together?.record("GOTO", song.id, true, 0, former)
    }

    private fun matchingPage(id: ULong, order: List<TrackSummary>): PlaylistDetail? {
        val open = (currentVisit as? PageVisit.Playlist)?.detail
        return (open?.takeIf { it.summary.id == id } ?: firstPages[id])?.takeIf { page ->
            page.tracks === order || order.indices.all { index ->
                order[index].id == (page.trackIds?.getOrNull(index) ?: page.tracks.getOrNull(index)?.id)
            }
        }
    }

    private fun PlaylistDetail.pendingOrder(fetched: Int): List<ULong>? =
        if (fetched >= totalTracks) emptyList() else trackIds?.takeIf { it.size == totalTracks }

    private data class QueuePage(val tracks: List<TrackSummary>, val order: List<ULong>?)

    internal suspend fun completePreviewQueue(id: ULong) {
        val source = "playlist/$id"
        val version = playlistQueueVersion
        if (queueSource != source || playlistOrder?.isEmpty() == true) return
        val order = originalOrder?.let(::QueueSongs) ?: upcoming
        val cached = if (playlistTracksFetched == order.size) matchingPage(id, order) else null
        while (queueSource == source && playlistQueueVersion == version) {
            val offset = playlistTracksFetched
            val known = playlistOrder
            var loaded: QueuePage? = null
            sessionRequest(
                {
                    when {
                        cached != null && offset < cached.tracks.size && cached.trackIds == known ->
                            QueuePage(cached.tracks.drop(offset), cached.pendingOrder(cached.tracks.size))
                        known != null && offset in known.indices && repository is PlaylistSongReader -> {
                            val songs = repository.playlistSongs(known.subList(offset, minOf(offset + 500, known.size)))
                            QueuePage(songs, if (offset + songs.size >= known.size) emptyList() else known)
                        }
                        else -> {
                            val page = repository.playlistDetail(id, offset, 500)
                            QueuePage(page.tracks, page.pendingOrder(offset + page.tracks.size))
                        }
                    }
                },
                { loaded = it },
                { if (queueSource == source && playlistQueueVersion == version) playbackError = "歌单后续曲目加载失败" },
            )
            val page = loaded ?: return
            if (queueSource != source || playlistQueueVersion != version || offset != playlistTracksFetched) return
            playlistOrder = page.order
            if (page.tracks.isEmpty()) return
            val added = page.tracks.mapIndexedNotNull { index, song ->
                if (song.id in manualPlaylistTracks) null else sourceRow(offset + index, song)
            }
            val original = originalOrder
            if (original != null) originalOrder = original + added
            rows += if (original != null) added.shuffled() else added
            playlistTracksFetched += page.tracks.size
            if (page.order?.isEmpty() == true) return
        }
    }

    internal fun queueSong(song: TrackSummary, playNext: Boolean) {
        val current = track
        if (current?.id == song.id) return
        val existing = rows.firstOrNull { it.song.id == song.id }
        if (existing != null && !playNext) return
        val added = existing ?: row(song)
        val anchor = rows.getOrNull(queueIndex) ?: current?.let(::row)
        fun insert(order: List<QueueRow>) = order.toMutableList().apply {
            if (existing != null) remove(existing)
            if (anchor == null) add(0, added) else {
                var index = indexOf(anchor)
                if (index < 0) {
                    add(0, anchor)
                    index = 0
                }
                add(when {
                    playNext -> index + 1
                    playbackMode == PlaybackMode.InOrder -> size
                    else -> index
                }, added)
            }
        }
        if (current == null) {
            track = song
            positionMs = 0L
            playing = false
            queueSource = null
        }
        if (fmActive) {
            fmActive = false
            queueSource = null
        }
        if (existing == null && queueSource?.startsWith("playlist/") == true) manualPlaylistTracks += song.id
        originalOrder = originalOrder?.let(::insert)
        rows = insert(rows)
        selectedSlot = rows.indexOf(anchor ?: added)
        selectionVersion++
        notice = PlayerNotice(if (playNext && current != null) "下一首播放《${song.name}》" else "已将《${song.name}》加入队列",
            openQueue = true)
    }

    internal fun playbackOrigin(): Pair<String, String>? {
        val source = queueSource ?: return null
        val id = source.substringAfter('/', "").substringBefore('/').toULongOrNull()
        return when (source.substringBefore('/')) {
            "playlist", "playlist-view" -> id?.let { key ->
                val title = userLists.firstOrNull { it.id == key }?.name ?: playlists.firstOrNull { it.id == key }?.name
                    ?: playlistPreview?.takeIf { it.id == key }?.name ?: "歌单"
                title to "list/$key"
            }
            "album" -> id?.let { (track?.album?.takeIf(String::isNotBlank) ?: "专辑") to "album/$it" }
            "artist" -> id?.let { "歌手" to "artist/$it" }
            "similar" -> id?.let { "相似歌曲" to "similar/$it" }
            "stats" -> "听歌排行" to "stats"
            "new" -> "推荐新歌" to "new"
            "search", "combined-search", "lyric-search" -> "搜索：${source.substringAfter('/')}" to Tab.Search.name
            "heart" -> "心动模式" to source.split('/').take(3).joinToString("/")
            "shared-song" -> id?.let { "分享的歌曲" to "shared-song/$it" }
            "device" -> "本地音乐" to "device"
            "cloud" -> "音乐云盘" to "cloud"
            "daily" -> "每日推荐" to "daily"
            "liked" -> "我喜欢的音乐" to "liked"
            "recent" -> "最近播放" to "recent"
            else -> null
        }
    }

    internal fun returnToOrigin(route: String, song: ULong) {
        if (route == Tab.Search.name) {
            val source = queueSource ?: return
            facet = when {
                source.startsWith("combined-search/") -> 4
                source.startsWith("lyric-search/") && repository is MoreDiscovery -> 5
                else -> 0
            }
            query = source.substringAfter('/')
        }
        open(route)
        currentVisit.restoreSource = queueSource?.takeIf {
            currentVisit is PageVisit.Daily || currentVisit is PageVisit.Stats || currentVisit is PageVisit.Collection ||
                currentVisit is PageVisit.Device || currentVisit is PageVisit.Playlist || currentVisit is PageVisit.Remote
        }
        currentVisit.sourceIndex = currentSourceIndex
        currentVisit.locate = song
        (currentVisit as? PageVisit.Artist)?.browser?.let { browser ->
            val section = if (queueSource == "$route/all") ArtistSection.All else ArtistSection.Popular
            browser.show(section)
        }
    }

    internal fun clearUpcoming() {
        if (fmActive || nextInQueue.isEmpty()) return
        val current = queueIndex
        val keep = if (playbackMode == PlaybackMode.InOrder) rows.take(current + 1)
            else listOfNotNull(rows.getOrNull(current) ?: track?.let(::row))
        // Detach from playlist pagination so a late page cannot refill the cleared queue.
        queueSource = null
        playlistQueueVersion++
        playlistTracksFetched = 0
        playlistOrder = null
        manualPlaylistTracks.clear()
        originalOrder = originalOrder?.let { keep }
        rows = keep
        selectedSlot = keep.lastIndex
        notice = PlayerNotice("已清空待播歌曲")
    }

    internal fun removeQueuedSong(index: Int) {
        if (fmActive || index !in nextInQueue.indices) return
        val current = queueIndex
        val position = (current + 1 + index).mod(rows.size)
        val removed = rows[position]
        val order = rows.toMutableList().apply { removeAt(position) }
        val originalIndex = originalOrder?.indexOf(removed)
        originalOrder = originalOrder?.minus(removed)
        selectedSlot = if (position < current) current - 1 else current
        rows = order
        val version = playlistQueueVersion
        val source = queueSource
        notice = PlayerNotice("已从队列移除《${removed.song.name}》", undo = {
            // Allow appended pages, but never insert a stale row into a replacement queue.
            val original = originalOrder
            if (queueSource == source && playlistQueueVersion == version &&
                (original != null) == (originalIndex != null) &&
                rows.size >= order.size && rows.subList(0, order.size) == order &&
                rows.subList(order.size, rows.size).none { it.song.id == removed.song.id }) {
                val anchor = queueIndex
                selectedSlot = if (position <= anchor) anchor + 1 else anchor
                rows = rows.toMutableList().apply { add(position, removed) }
                if (original != null && originalIndex != null)
                    originalOrder = original.toMutableList().apply { add(originalIndex, removed) }
            }
        })
    }

    private fun canPlay() =
        stream?.availability.let { it == Availability.Playable || it == Availability.TrialOnly }

    internal fun changeSleepTimer(timer: SleepTimer?) {
        if (timer is SleepTimer.AfterSong && timer.id != track?.id) return
        sleepTimer = timer
    }

    internal fun expireSleepTimer(timer: SleepTimer, atEnd: Boolean = false) {
        if (sleepTimer != timer) return
        sleepTimer = null
        selectionVersion++
        pendingFmNext = null
        if (atEnd) {
            val song = track ?: return
            stoppedAfterSong = true
            stoppedAtQueueEnd = true
            positionMs = stream?.trialRange?.endMs ?: song.durationMs
            audio?.stop()
        } else audio?.pause()
        playing = false
        notice = PlayerNotice("定时已结束，播放已暂停")
    }

    fun togglePlayback() {
        if (together?.multi != null) together.pauseLocally(playing)
        selectionVersion++
        pendingFmNext = null
        if (stoppedAtQueueEnd) {
            if (stoppedAfterSong && nextInQueue.isNotEmpty() && (fmActive || playbackMode != PlaybackMode.RepeatTrack)) skip(1)
            else if (fmActive) pendingFmNext = selectionVersion
            else track?.let { play(it, upcoming, queueSource) }
            return
        }
        track?.let { together?.record(if (playing) "PAUSE" else "PLAY", it.id, !playing, positionMs) }
        if (audio == null) {
            if (playing || canPlay()) playing = !playing
        } else
            track?.let {
                playbackError = null
                val start = resumeSeek
                if (start != null) {
                    resumeSeek = null
                    audio.playFrom(it.id, start)
                } else audio.toggle(it.id)
            }
    }

    private fun skipTarget(delta: Int): Int? {
        if (upcoming.isEmpty()) return null
        val position = queueIndex.toLong() + delta
        if (position in upcoming.indices) return position.toInt()
        if (fmActive) return if (position < 0) 0 else null
        if (playbackMode == PlaybackMode.InOrder) return null
        return position.mod(upcoming.size)
    }

    internal fun adjacent(delta: Int): TrackSummary? =
        if (together?.multi != null) null else skipTarget(delta)?.takeIf { it != queueIndex }?.let { upcoming[it] }

    internal fun canSwipeTrack(delta: Int): Boolean =
        together?.multi == null && delta != 0 && ((fmActive && delta > 0) || skipTarget(delta)?.let { it != queueIndex } == true)

    fun skip(delta: Int) {
        if (together?.multi != null) { together.requestSkip(delta); return }
        val target = skipTarget(delta) ?: run {
            if (fmActive && delta > 0) pendingFmNext = selectionVersion
            return
        }
        playSelection(upcoming[target], upcoming, queueSource, replaceQueue = false, slot = target)
    }

    internal val reports = kotlinx.coroutines.channels.Channel<ListenReport>(16)
    private val heard = HeardTime()

    internal fun finishTrack() {
        val song = track ?: return
        val owner = account?.id
        val seconds = heard.finish(selectionVersion, owner)
        if (!song.id.isDeviceSong && syncListens && owner != null && seconds > 0u && stream?.trialRange == null) {
            val source = queueSource?.takeIf { it.substringBefore('/') in setOf("playlist", "playlist-view", "album") }
                ?.substringAfter('/')?.substringBefore('/')?.toULongOrNull()
            reports.trySend(ListenReport(owner, song.id, source, seconds))
        }
        val timer = sleepTimer
        if (timer is SleepTimer.AfterSong && timer.id == song.id ||
            timer is SleepTimer.Deadline && timer.remaining() <= kotlin.time.Duration.ZERO) {
            expireSleepTimer(timer, atEnd = true)
            return
        }
        if (together?.multi != null) {
            // Retire the decoder before waking the room: the next entry
            // may be another request for the very same song.
            audio?.stop()
            playing = false
            together.trackEnded(song.id)
            return
        }
        when {
            !fmActive && playbackMode == PlaybackMode.RepeatTrack -> play(song, upcoming, queueSource)
            (fmActive || playbackMode == PlaybackMode.InOrder) && nextInQueue.isEmpty() -> {
                audio?.stop()
                playing = false
                stoppedAtQueueEnd = true
                positionMs = stream?.trialRange?.endMs ?: song.durationMs
                if (fmActive) pendingFmNext = selectionVersion
            }
            else -> skip(1)
        }
    }

    internal fun moveQueuedSong(fromIndex: Int, toIndex: Int) {
        val next = pendingRows
        if (fmActive || fromIndex !in next.indices || toIndex !in next.indices || fromIndex == toIndex) return
        val anchor = queueIndex
        if (anchor < 0) return
        rows = rows.moveRow(fromIndex, toIndex, start = anchor + 1)
        originalOrder = originalOrder?.let { order ->
            val from = order.indexOf(next[fromIndex])
            val target = order.indexOf(next[toIndex])
            // Insert on the same side of the target as in the shuffled order.
            val to = target - (if (from < target) 1 else 0) + (if (fromIndex < toIndex) 1 else 0)
            order.moveRow(from, to)
        }
    }

    fun seek(time: Int) = seekMs(time * 1000L)

    fun seekMs(time: Long) {
        if (together?.multi != null) {
            notice = PlayerNotice("多人一起听的进度跟随房间")
            return
        }
        val song = track ?: return
        val trial = stream?.trialRange
        val target = time.coerceIn(trial?.startMs ?: 0, trial?.endMs ?: song.durationMs)
        stoppedAtQueueEnd = false
        stoppedAfterSong = false
        resumeSeek = null
        together?.record("PROGRESS", song.id, playing, target)
        heard.discontinuity()
        if (audio == null) positionMs = target else audio.seek(song.id, target)
    }

    internal fun resolved(value: StreamResolution) {
        stream = value
    }

    private var roomSample: kotlin.time.TimeMark? = null

    internal fun roomPosition(): Long =
        positionMs + if (playing) roomSample?.elapsedNow()?.inWholeMilliseconds ?: 0L else 0L

    internal fun syncPlayback(position: Long, isPlaying: Boolean) {
        if (syncListens) heard.sample(selectionVersion, account?.id, position, isPlaying)
        roomSample = if (isPlaying && together?.room != null) kotlin.time.TimeSource.Monotonic.markNow() else null
        positionMs = position
        playing = isPlaying
    }

    internal fun playbackFailed(message: String) {
        resumeSeek = positionMs.takeIf { it > 0 }
        playing = false
        playbackError = message
    }

    internal var sessionChecked by mutableStateOf(false)

    var loginVisible by mutableStateOf(false)
        private set
    internal var smsSentAt by mutableStateOf<kotlin.time.TimeMark?>(null)

    fun requestLogin() { if (nickname == null) loginVisible = true }
    fun dismissLogin() { loginVisible = false }

    internal fun completeLogin(result: LoginStatus.Authorized) {
        signedIn(result.nickname)
        if (result.storageFailed) notice = PlayerNotice("已登录，但账号未能保存到本机")
    }

    // Drop account-owned results before new requests start. A failed refresh must
    // never leave the previous listener's likes or recommendations on screen.
    private fun changeListener(name: String?) {
        nickname = name
        account = null
        listenerDetails = null
        savedCatalog = null
        together?.reset()
        closePane()
        phonePage = 0
        songContexts.clear()
        lyricCache.clear()
        inbox = InboxState()
        chatPeer = null
        playlistDestination = null
        playlistDraft = null
        changingPlaylist = null
        userLists = emptyList()
        playlistEdits.clear()
        libraryListsReady = false
        invalidatePlaylistCache()
        likedIds = emptySet()
        favorites.clear()
        favoriteEdits.clear()
        recorded = emptyList()
        history = ListeningHistory(historyStore)
        weekly = null
        allTimeRanking = null
        daily = emptyList()
        dailyReasons = emptyMap()
        newSongs = emptyList()
        playlists = emptyList()
        songsLoad = RecommendationState.Loading
        playlistsLoad = RecommendationState.Loading
        feedStatus.putAll(initialFeedStatus)
        search = CatalogSearch(query.trim(), repository)
        discovery = PlaylistCategories(repository)
        radioMode = RadioMode.DEFAULT
        discardedFm.clear()
        fmLoading = false
        if (!fmActive) {
            fmSongs = emptyList()
            fmIndex = 0
            fmStatus = ""
        }
        qualityOptions.clear()
        cloudDetails.clear()
        accountGeneration++
    }

    fun signedIn(name: String) {
        changeListener(name)
        dismissLogin()
    }

    internal suspend fun signOut() {
        val sessions = repository as? AccountLoginRepository ?: return
        // Finish clearing both layers even if the settings pane leaves composition.
        withContext(NonCancellable) {
            sessions.signOut()
            try { history.flush() } catch (_: okio.IOException) { }
            val previousOwner = resumeOwner
            resumeReadyOwner = null
            selectionVersion++
            audio?.stop()
            fmActive = false
            changeListener(null)
            rows = emptyList()
            originalOrder = null
            stoppedAtQueueEnd = false
            resumeSeek = null
            queueSource = null
            manualPlaylistTracks.clear()
            playlistTracksFetched = 0
            playlistOrder = null
            track = null
            qualityChange = null
            qualityMessage = null
            stream = null
            verses = null
            lyricsFailed = false
            paletteOrder.clear()
            trackPalettes.clear()
            playlistPreview = null
            albumPreview = null
            clearHistory()
            tabStacks = newTabStacks()
            playing = false
            positionMs = 0
            playbackError = null
            commentsTrack = null
            sleepTimer = null
            stoppedAfterSong = false
            queue = false
            expansionTarget = 0f
            smsSentAt = null
            notice = PlayerNotice("已退出登录")
            selectTab(Tab.Profile)
            if (previousOwner != null) try { sessionStore?.clear(previousOwner) } catch (_: okio.IOException) {
                notice = PlayerNotice("已退出登录，上次播放记录未能清除")
            }
        }
    }

    fun tick() {
        val resolution = stream ?: return
        if (resolution.availability !in listOf(Availability.Playable, Availability.TrialOnly))
            return
        if (
            seconds >=
                (resolution.trialRange?.let { (it.endMs / 1000).toInt() }
                    ?: track?.seconds
                    ?: return)
        ) {
            playing = false
            finishTrack()
        } else positionMs += 1000
    }

    internal fun choosePlaylist(song: TrackSummary) {
        if (nickname == null) requestLogin()
        else if (repository is PlaylistEditor) playlistDestination = PlaylistDestination(song)
    }

    internal fun startPlaylist(destination: PlaylistDestination? = null) {
        if (nickname == null) requestLogin()
        else if (repository is PlaylistEditor && destination?.pending == null) playlistDraft = PlaylistDraft(destination)
    }

    internal suspend fun createPlaylist(draft: PlaylistDraft) {
        val editor = repository as? PlaylistEditor ?: return
        val owner = account?.id ?: return
        if (playlistDraft !== draft || draft.saving || draft.name.isBlank()) return
        val generation = accountGeneration
        draft.saving = true
        draft.error = null
        try {
            withContext(NonCancellable) {
                val created = playlistLock.withLock {
                    if (accountGeneration != generation) return@withLock null
                    var result: PlaylistSummary? = null
                    sessionRequest({ draft.submit(owner, repository, editor) }, { list ->
                        playlistEdits[list.id] = list
                        userLists = listOf(list) + userLists.filterNot { it.id == list.id }
                        result = list
                    }, { draft.error = "未能确认歌单已创建，请重试" })
                    result
                } ?: return@withContext
                if (generation != accountGeneration) return@withContext
                playlistDraft = null
                val destination = draft.destination
                if (destination != null) addToPlaylist(destination, created)
                else {
                    openPlaylist(created)
                    notice = PlayerNotice("已创建《${created.name}》")
                }
            }
        } finally {
            draft.saving = false
        }
    }

    internal suspend fun managePlaylist(id: ULong, deleting: Boolean = false,
        edit: suspend PlaylistManagement.(ULong) -> Unit): Boolean {
        val api = repository as? PlaylistManagement ?: return false
        val owner = account?.id ?: return false
        val generation = accountGeneration
        return withContext(NonCancellable) {
            playlistLock.withLock {
                if (generation != accountGeneration) return@withLock false
                var success = false
                sessionRequest({ api.edit(owner) }, { success = true }, {})
                if (generation != accountGeneration) return@withLock false
                val removed = deleting && success
                val visits = tabStacks.values.flatten().filterIsInstance<PageVisit.Playlist>().filter { it.playlistId == id }
                if (removed) {
                    clearHistory()
                    playlistEdits[id] = null
                    userLists = userLists.filterNot { it.id == id }
                    tabStacks.values.forEach { stack -> stack.removeAll { it in visits } }
                } else {
                    visits.forEach { it.detail = null; it.revision++ }
                    sessionRequest({ repository.playlistDetail(id, 0, 0).summary }, { updated ->
                        playlistEdits[id] = updated
                        userLists = userLists.map { if (it.id == id) updated else it }
                    }, {})
                }
                if (generation != accountGeneration) return@withLock false
                invalidatePlaylistCache()
                notice = PlayerNotice(if (removed) "已删除歌单" else if (success) "歌单已更新" else "未能确认全部更改，请查看歌单")
                success
            }
        }
    }

    internal suspend fun addToPlaylist(target: PlaylistDestination, list: PlaylistSummary) {
        val api = repository as? PlaylistEditor ?: return
        val owner = account?.id ?: return
        if (playlistDestination !== target || target.pending != null || editablePlaylists.none { it.id == list.id }) return
        val generation = accountGeneration
        target.pending = list.id
        target.failed = null
        try {
            withContext(NonCancellable) {
                playlistLock.withLock {
                    if (accountGeneration != generation) return@withLock
                    sessionRequest({ api.addPlaylistSong(owner, list.id, target.song.id) }, { result ->
                        val updated = list.copy(trackCount = result.trackCount)
                        userLists = userLists.map { if (it.id == list.id) updated else it }
                        playlistEdits[list.id] = updated
                        invalidatePlaylistCache()
                        tabStacks.values.flatten().filterIsInstance<PageVisit.Playlist>()
                            .filter { it.playlistId == list.id }.forEach { visit ->
                                visit.detail = null
                                visit.revision++
                            }
                        if (playlistDestination === target) playlistDestination = null
                        notice = PlayerNotice(if (result.alreadyPresent) "这首歌已在《${list.name}》" else "已收藏到《${list.name}》")
                    }, { target.failed = list.id })
                }
            }
        } finally {
            target.pending = null
        }
    }

    internal suspend fun savePlaylist(list: PlaylistSummary, saved: Boolean) {
        if (nickname == null && repository is QrLoginRepository) {
            requestLogin()
            return
        }
        val generation = accountGeneration
        playlistLock.withLock {
            if (generation != accountGeneration || ownsPlaylist(list) || isPlaylistSaved(list) == saved) return
            changingPlaylist = list.id
            try {
                withContext(NonCancellable) {
                    sessionRequest({ repository.setPlaylistSaved(list.id, saved) }, {
                        val added = list.takeIf { saved }?.copy(libraryKind = PlaylistKind.Saved)
                        playlistEdits[list.id] = added
                        userLists = userLists.filterNot { it.id == list.id } + listOfNotNull(added)
                        notice = PlayerNotice(if (saved) "已收藏《${list.name}》" else "已取消收藏《${list.name}》")
                    }, { notice = PlayerNotice(if (saved) "收藏歌单失败，请重试" else "取消收藏失败，请重试") })
                }
            } finally {
                if (generation == accountGeneration) changingPlaylist = null
            }
        }
    }

    suspend fun favorite(song: TrackSummary? = track) {
        song ?: return
        if (song.id.isDeviceSong) { notice = PlayerNotice("本地歌曲无法加入网易云喜欢列表"); return }
        if (repository is QrLoginRepository && nickname == null) {
            requestLogin()
            return
        }
        val generation = accountGeneration
        likesLock.withLock {
            if (generation != accountGeneration) return@withLock
            val added = !isLiked(song.id)
            sessionRequest(
                { repository.setLiked(song.id, added) },
                {
                    userLists.firstOrNull { it.isLikedPlaylist }?.let { firstPages.remove(it.id) }
                    heartCounts.remove(song.id)
                    likedIds = if (added) likedIds + song.id else likedIds - song.id
                    favorites.removeAll { it.id == song.id }
                    if (added) favorites.add(0, song)
                    if (repository !is QrLoginRepository) favoriteEdits[song.id] = added
                    notice = PlayerNotice(if (added) "已加入我喜欢的音乐" else "已移出我喜欢的音乐")
                },
                { notice = PlayerNotice("收藏更新失败，请重试") },
            )
        }
    }
}

internal suspend fun <T> request(load: suspend () -> T, success: (T) -> Unit, failure: () -> Unit) {
    val result =
        try {
            load()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            error.printStackTrace()
            failure()
            return
        }
    success(result)
}
