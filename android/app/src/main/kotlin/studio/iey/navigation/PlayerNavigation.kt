package studio.iey.navigation

import androidx.compose.runtime.*
import studio.iey.data.*
import studio.iey.feature.Glyph
import studio.iey.feature.CommentDrafts
import studio.iey.feature.SettingsPane

enum class Tab(val label: String, val icon: Glyph) {
    Home("首页", Glyph.Home),
    Discover("发现", Glyph.Discover),
    Search("搜索", Glyph.Search),
    Profile("我的", Glyph.Profile);

    companion object {
        val destinations = listOf(Home, Discover, Profile)
    }
}

internal class PlayerNavigation(
    private val player: PlayerState,
    private val searchHistoryStore: SearchHistoryStore,
) {
    private val catalog = player.catalog
    var discovery by mutableStateOf(PlaylistCategories(player.repository))
        private set

    var pageMotion by mutableStateOf(PageMotion.Open)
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
            "playlists" -> return PageVisit.Plaza(serial, PlaylistDiscovery(player.repository, discovery))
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
            "list" -> PageVisit.Playlist(serial, media).also { it.detail = catalog.playlist(media) }
            "album" -> PageVisit.Album(serial, media).also { it.detail = catalog.album(media) }
            "artist" -> PageVisit.Artist(serial, ArtistBrowse(media, player.repository, catalog.artist(media), catalog::artistDetail))
            else -> throw IllegalArgumentException("Unknown page route: $route")
        }
    }

    private fun newTabStacks() = Tab.entries.associateWith { mutableStateListOf(visit(it.name)) }
    var tabStacks by mutableStateOf(newTabStacks())
        private set
    var tab by mutableStateOf(player.settings.startupTab)
        private set
    val currentVisit get() = tabStacks.getValue(tab).last()
    val stack by derivedStateOf { tabStacks.getValue(tab).map { it.route } }

    var expansionTarget by mutableFloatStateOf(0f)
    var commentDrafts: CommentDrafts? = null
    var pane by mutableStateOf<ListeningPane?>(null)
    var pinned by mutableStateOf(false)
    var paneDocked by mutableStateOf(false)
    var inspected by mutableStateOf<TrackSummary?>(null)
    var roomOrigin: androidx.compose.ui.geometry.Rect? = null
    var inboxOrigin: androidx.compose.ui.geometry.Offset? = null

    var chatPeer by mutableStateOf<Correspondent?>(null)
    // A player destination survives a posture change, independent of transient sheets above it.
    var playerTool by mutableStateOf<ListeningPane?>(null)
        private set
    val playerQueue get() = playerTool == ListeningPane.Queue
    val detailPage get() = playerTool == ListeningPane.Details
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
        get() = if (pane == ListeningPane.Comments) inspected ?: player.track else null
        set(value) {
            if (value != null) showPane(ListeningPane.Comments, value)
            else if (pane == ListeningPane.Comments) closePane()
        }
    fun showPane(next: ListeningPane, song: TrackSummary? = null) {
        if ((next == ListeningPane.Inbox || next == ListeningPane.Room) && player.nickname == null) {
            player.requestLogin()
            return
        }
        if (song != null || next != ListeningPane.Comments && next != ListeningPane.Details) inspected = song
        roomOrigin = null
        pane = next
    }
    fun closePane() {
        commentDrafts = null
        pane = null
        inspected = null
        pinned = false
    }
    var phonePage: Int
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
    fun openPlayer() {
        phonePage = if (player.settings.openOnLyrics) 1 else 0
        expansionTarget = 1f
    }

    private var searchInput by mutableStateOf("")
    var search by mutableStateOf(CatalogSearch("", player.repository))
        private set
    var query: String
        get() = searchInput
        set(value) {
            searchInput = value
            val term = value.trim()
            if (search.query != term) search = CatalogSearch(term, player.repository)
        }
    var searchHistory by mutableStateOf(searchHistoryStore.read())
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
        searchHistoryStore.save(value)
        searchHistory = value
    }

    var facet by mutableIntStateOf(4)

    fun selectTab(next: Tab) {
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

    fun showSettings() {
        if (!stack.last().startsWith("settings/")) open("settings")
    }

    fun browsePlaylists(category: String = "全部") {
        open("playlists")
        val browser = (currentVisit as PageVisit.Plaza).browser
        browser.recommended = false
        browser.filter(category)
    }

    fun openPerson(person: Correspondent, docked: Boolean = false) {
        if (person.id == player.account?.id) {
            openFromListening(Tab.Profile.name, docked)
            return
        }
        openFromListening("user/${person.id}", docked)
        (currentVisit as PageVisit.Person).seed = person
    }

    // Hand off between the pager and a navigation entry without travelling via the mini player.
    var detailHandoff by mutableIntStateOf(0)
        private set

    fun openFromListening(route: String, docked: Boolean, list: PlaylistSummary? = null,
        scrollIndex: Int = 0, scrollOffset: Int = 0) {
        val origin = if (docked || (pane == null && expansionTarget == 0f)) null else
            ListeningReturn(pane, inspected ?: player.track, chatPeer, phonePage, expansionTarget > .5f, scrollIndex, scrollOffset,
                commentDrafts.takeIf { pane == ListeningPane.Comments })
        if (origin?.fromDetails == true) detailHandoff++
        if (!docked) closePane()
        expansionTarget = 0f
        if (list != null) playlistPreview = list
        // Even a link back to the visible collection has a distinct origin above it.
        if (origin == null) open(route) else {
            pageMotion = PageMotion.Open
            tabStacks.getValue(tab).add(visit(route).also { it.listeningReturn = origin })
        }
    }

    private fun restoreListening(origin: ListeningReturn?) {
        if (origin == null) return
        if (origin.fromDetails) detailHandoff++
        if (origin.expanded && player.track != null) {
            phonePage = origin.playerPage
            expansionTarget = 1f
        }
        if (origin.pane != null) {
            if (origin.pane == ListeningPane.Inbox) chatPeer = origin.peer
            commentDrafts = origin.comments
            showPane(origin.pane, origin.song.takeIf { origin.pane == ListeningPane.Details || origin.pane == ListeningPane.Comments })
        } else if (origin.playerPage == 2 && origin.song != null && origin.song.id != player.track?.id) {
            showPane(ListeningPane.Details, origin.song)
        }
    }

    fun open(route: String) {
        if (stack.last() == route) return
        pageMotion = PageMotion.Open
        tabStacks.getValue(tab).add(visit(route))
    }

    var playlistPreview by mutableStateOf<PlaylistSummary?>(null)
        private set

    fun openPlaylist(list: PlaylistSummary) {
        playlistPreview = list
        open("list/${list.id}")
    }

    var albumPreview by mutableStateOf<CatalogEntry?>(null)
        private set

    fun openAlbum(entry: CatalogEntry) {
        albumPreview = entry
        open("album/${entry.id}")
    }

    fun pop() {
        val visits = tabStacks.getValue(tab)
        if (visits.size <= 1) return
        pageMotion = PageMotion.Back
        restoreListening(visits.removeAt(visits.lastIndex).listeningReturn)
    }

    fun playbackOrigin(): Pair<String, String>? {
        val source = player.queueSource ?: return null
        val id = source.substringAfter('/', "").substringBefore('/').toULongOrNull()
        return when (source.substringBefore('/')) {
            "playlist", "playlist-view" -> id?.let { key ->
                val title = player.library.userLists.firstOrNull { it.id == key }?.name ?: player.playlists.firstOrNull { it.id == key }?.name
                    ?: playlistPreview?.takeIf { it.id == key }?.name ?: "歌单"
                title to "list/$key"
            }
            "album" -> id?.let { (player.track?.album?.takeIf(String::isNotBlank) ?: "专辑") to "album/$it" }
            "artist" -> id?.let { "歌手" to "artist/$it" }
            "similar" -> id?.let { "相似歌曲" to "similar/$it" }
            "stats" -> "听歌排行" to "stats"
            "new" -> "推荐新歌" to player.newSongsRoute
            "search", "combined-search", "lyric-search" -> "搜索：${source.substringAfter('/')}" to Tab.Search.name
            "heart" -> "心动模式" to source.split('/').take(3).joinToString("/")
            "shared-song" -> id?.let { "分享的歌曲" to "shared-song/$it" }
            "device" -> "本地音乐" to "device"
            "cloud" -> "音乐云盘" to "cloud"
            "daily" -> player.recommendationTitle to "daily"
            "liked" -> "我喜欢的音乐" to "liked"
            "recent" -> "最近播放" to "recent"
            else -> null
        }
    }

    fun returnToOrigin(route: String, song: ULong) {
        if (route == Tab.Search.name) {
            val source = player.queueSource ?: return
            facet = when {
                source.startsWith("combined-search/") -> 4
                source.startsWith("lyric-search/") -> 5
                else -> 0
            }
            query = source.substringAfter('/')
        }
        open(route)
        currentVisit.restoreSource = player.queueSource?.takeIf {
            currentVisit is PageVisit.Daily || currentVisit is PageVisit.Stats || currentVisit is PageVisit.Collection ||
                currentVisit is PageVisit.Device || currentVisit is PageVisit.Playlist || currentVisit is PageVisit.Remote
        }
        currentVisit.sourceIndex = player.currentSourceIndex
        currentVisit.locate = song
        (currentVisit as? PageVisit.Artist)?.browser?.let { browser ->
            val section = if (player.queueSource == "$route/all") ArtistSection.All else ArtistSection.Popular
            browser.show(section)
        }
    }

    fun listenerChanged() {
        closePane()
        phonePage = 0
        chatPeer = null
        search = CatalogSearch(query.trim(), player.repository)
        discovery = PlaylistCategories(player.repository)
    }

    fun signedOut() {
        playlistPreview = null
        albumPreview = null
        tabStacks = newTabStacks()
        expansionTarget = 0f
        selectTab(Tab.Profile)
    }

    fun playlistChanged(id: ULong, removed: Boolean = false) {
        for (stack in tabStacks.values) {
            if (removed) {
                stack.removeAll { it is PageVisit.Playlist && it.playlistId == id }
            } else {
                for (visit in stack) {
                    if (visit is PageVisit.Playlist && visit.playlistId == id) {
                        visit.detail = null
                        visit.revision++
                    }
                }
            }
        }
    }
}
