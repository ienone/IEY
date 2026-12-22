package studio.iey.navigation

import androidx.compose.runtime.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import studio.iey.data.*

internal class PlaylistDestination(val song: TrackSummary) {
    var pending by mutableStateOf<ULong?>(null)
    var failed by mutableStateOf<ULong?>(null)
}

internal class PlayerLibrary(private val player: PlayerState) {
    private val repository = player.repository
    var savedCatalog by mutableStateOf<SavedCatalogLibrary?>(null)
        private set

    fun listenerChanged(listener: Listener?) {
        savedCatalog = listener?.let { SavedCatalogLibrary(it.id, repository) }
        playlistDestination = null
        playlistDraft = null
        changingPlaylist = null
        userLists = emptyList()
        playlistEdits.clear()
        libraryListsReady = false
        likedIds = emptySet()
        favorites.clear()
        heartCounts.clear()
    }

    var userLists by mutableStateOf(emptyList<PlaylistSummary>())
        private set
    val libraryPlaylists by derivedStateOf { userLists.filterNot { it.isLikedPlaylist } }
    private val playlistLock = Mutex()
    private val playlistEdits = mutableStateMapOf<ULong, PlaylistSummary?>()
    var libraryListsReady by mutableStateOf(false)
        private set
    var playlistDestination by mutableStateOf<PlaylistDestination?>(null)
    var playlistDraft by mutableStateOf<PlaylistDraft?>(null)
    val editablePlaylists get() = libraryPlaylists.filter { it.libraryKind == PlaylistKind.Created }
    var changingPlaylist by mutableStateOf<ULong?>(null)
        private set

    fun ownsPlaylist(list: PlaylistSummary) = list.isLikedPlaylist || list.libraryKind == PlaylistKind.Created ||
        userLists.any { it.id == list.id && (it.isLikedPlaylist || it.libraryKind == PlaylistKind.Created) }

    fun isPlaylistSaved(list: PlaylistSummary): Boolean = when {
        list.id in playlistEdits -> playlistEdits[list.id] != null
        libraryListsReady -> userLists.any { it.id == list.id }
        else -> list.libraryKind == PlaylistKind.Saved
    }

    private val pinOrder by derivedStateOf { player.settings.pinOrder(player.account?.id ?: 0uL) }
    fun pinned(id: ULong) = id in pinOrder
    fun togglePin(id: ULong) = player.settings.togglePin(player.account?.id ?: 0uL, id)
    val orderedPlaylists by derivedStateOf {
        val ranks = pinOrder
        if (ranks.isEmpty()) libraryPlaylists else libraryPlaylists.sortedBy { ranks[it.id] ?: Int.MAX_VALUE }
    }
    val pinnedPlaylists by derivedStateOf { orderedPlaylists.takeWhile { pinned(it.id) } }

    private val likesLock = Mutex()
    private var likedIds by mutableStateOf(emptySet<ULong>())
    val likedCount
        get() = likedIds.size

    fun isLiked(id: ULong) = id in likedIds

    val favorites = mutableStateListOf<TrackSummary>()

    private val heartCounts = RecentDetails<Long>(256)
    private val heartRequests = Semaphore(3)
    private val heartLocks = Array(32) { Mutex() }

    fun cachedHearts(id: ULong) = heartCounts[id]

    suspend fun loadHearts(id: ULong): Long? = heartLocks[(id % 32uL).toInt()].withLock {
        heartCounts[id] ?: heartRequests.withPermit {
            val liked = isLiked(id)
            val generation = player.accountGeneration
            repository.songHearts(id)?.also {
                if (generation == player.accountGeneration && liked == isLiked(id)) heartCounts.put(id, it)
            }
        }
    }

    suspend fun loadPlaylists() {
        val generation = player.accountGeneration
        playlistLock.withLock {
            if (generation != player.accountGeneration) return@withLock
            player.load(Feed.Lists, repository::userPlaylists) { fetched ->
                playlistEdits.clear()
                userLists = fetched
                libraryListsReady = true
            }
        }
    }

    suspend fun loadLikes() {
        val generation = player.accountGeneration
        likesLock.withLock {
            if (generation != player.accountGeneration) return@withLock
            player.load(Feed.Likes, repository::likedSongs) { collection ->
                favorites.clear()
                favorites.addAll(collection.tracks)
                likedIds = collection.ids
            }
        }
    }

    fun choosePlaylist(song: TrackSummary) {
        if (player.nickname == null) player.requestLogin()
        else playlistDestination = PlaylistDestination(song)
    }

    fun startPlaylist(destination: PlaylistDestination? = null) {
        if (player.nickname == null) player.requestLogin()
        else if (destination?.pending == null) playlistDraft = PlaylistDraft(destination)
    }

    suspend fun createPlaylist(draft: PlaylistDraft) {
        val owner = player.account?.id ?: return
        if (playlistDraft !== draft || draft.saving || draft.name.isBlank()) return
        val generation = player.accountGeneration
        draft.saving = true
        draft.error = null
        try {
            withContext(NonCancellable) {
                val created = playlistLock.withLock {
                    if (player.accountGeneration != generation) return@withLock null
                    var result: PlaylistSummary? = null
                    player.sessionRequest({ draft.submit(owner, repository) }, { list ->
                        playlistEdits[list.id] = list
                        userLists = listOf(list) + userLists.filterNot { it.id == list.id }
                        result = list
                    }, { draft.error = "未能确认歌单已创建，请重试" })
                    result
                } ?: return@withContext
                if (generation != player.accountGeneration) return@withContext
                playlistDraft = null
                val destination = draft.destination
                if (destination != null) addToPlaylist(destination, created)
                else {
                    player.nav.openPlaylist(created)
                    player.notice = PlayerNotice("已创建《${created.name}》")
                }
            }
        } finally {
            draft.saving = false
        }
    }

    suspend fun managePlaylist(id: ULong, deleting: Boolean = false,
        edit: suspend IeyRepository.(ULong) -> Unit): Boolean {
        val owner = player.account?.id ?: return false
        val generation = player.accountGeneration
        return withContext(NonCancellable) {
            playlistLock.withLock {
                if (generation != player.accountGeneration) return@withLock false
                var success = false
                player.sessionRequest({ repository.edit(owner) }, { success = true }, {})
                if (generation != player.accountGeneration) return@withLock false
                val removed = deleting && success
                player.nav.playlistChanged(id, removed)
                if (removed) {
                    playlistEdits[id] = null
                    userLists = userLists.filterNot { it.id == id }
                } else {
                    player.sessionRequest({ repository.playlistDetail(id, 0, 0).summary }, { updated ->
                        playlistEdits[id] = updated
                        userLists = userLists.map { if (it.id == id) updated else it }
                    }, {})
                }
                if (generation != player.accountGeneration) return@withLock false
                player.invalidatePlaylistCache()
                player.notice = PlayerNotice(if (removed) "已删除歌单" else if (success) "歌单已更新" else "未能确认全部更改，请查看歌单")
                success
            }
        }
    }

    suspend fun addToPlaylist(target: PlaylistDestination, list: PlaylistSummary) {
        val owner = player.account?.id ?: return
        if (playlistDestination !== target || target.pending != null || editablePlaylists.none { it.id == list.id }) return
        val generation = player.accountGeneration
        target.pending = list.id
        target.failed = null
        try {
            withContext(NonCancellable) {
                playlistLock.withLock {
                    if (player.accountGeneration != generation) return@withLock
                    player.sessionRequest({ repository.addPlaylistSong(owner, list.id, target.song.id) }, { result ->
                        val updated = list.copy(trackCount = result.trackCount)
                        userLists = userLists.map { if (it.id == list.id) updated else it }
                        playlistEdits[list.id] = updated
                        player.invalidatePlaylistCache()
                        player.nav.playlistChanged(list.id)
                        if (playlistDestination === target) playlistDestination = null
                        player.notice = PlayerNotice(if (result.alreadyPresent) "这首歌已在《${list.name}》" else "已收藏到《${list.name}》")
                    }, { target.failed = list.id })
                }
            }
        } finally {
            target.pending = null
        }
    }

    suspend fun savePlaylist(list: PlaylistSummary, saved: Boolean) {
        val generation = player.accountGeneration
        playlistLock.withLock {
            if (generation != player.accountGeneration || ownsPlaylist(list) || isPlaylistSaved(list) == saved) return
            changingPlaylist = list.id
            try {
                withContext(NonCancellable) {
                    player.writeForListener({ owner -> repository.setPlaylistSaved(owner, list.id, saved) }, {
                        val added = list.takeIf { saved }?.copy(libraryKind = PlaylistKind.Saved)
                        playlistEdits[list.id] = added
                        userLists = userLists.filterNot { it.id == list.id } + listOfNotNull(added)
                        player.notice = PlayerNotice(if (saved) "已收藏《${list.name}》" else "已取消收藏《${list.name}》")
                    }, { player.notice = PlayerNotice(if (saved) "收藏歌单失败，请重试" else "取消收藏失败，请重试") })
                }
            } finally {
                if (generation == player.accountGeneration) changingPlaylist = null
            }
        }
    }

    suspend fun favorite(song: TrackSummary? = player.track) {
        song ?: return
        if (song.id.isDeviceSong) { player.notice = PlayerNotice("本地歌曲无法加入网易云喜欢列表"); return }
        val generation = player.accountGeneration
        likesLock.withLock {
            if (generation != player.accountGeneration) return@withLock
            val added = !isLiked(song.id)
            player.writeForListener(
                { owner -> repository.setLiked(owner, song.id, added) },
                {
                    userLists.firstOrNull { it.isLikedPlaylist }?.let { player.catalog.forgetPlaylist(it.id) }
                    heartCounts.remove(song.id)
                    likedIds = if (added) likedIds + song.id else likedIds - song.id
                    favorites.removeAll { it.id == song.id }
                    if (added) favorites.add(0, song)
                    player.notice = PlayerNotice(if (added) "已加入我喜欢的音乐" else "已移出我喜欢的音乐")
                },
                { player.notice = PlayerNotice("收藏更新失败，请重试") },
            )
        }
    }
}
