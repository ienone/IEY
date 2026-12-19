package studio.iey.data

import androidx.compose.runtime.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okio.IOException

@Serializable
data class SongStats(val firstLocalPlayMs: Long, val localPlays: Int, val heardSeconds: Long)

@Serializable
data class LocalPlayHistory(
    val enabled: Boolean = true,
    val plays: List<RecentPlay> = emptyList(),
    val older: Map<ULong, SongStats> = emptyMap(),
) {
    private fun RecentPlay.stats() = firstLocalPlayMs?.let { SongStats(it, localPlays, heardSeconds) }

    fun stats(id: ULong) = older[id] ?: plays.firstOrNull { it.track.id == id }?.stats()

    // Only the latest 100 entries need artwork and track metadata.
    fun adding(newest: List<RecentPlay>): LocalPlayHistory {
        if (!enabled || newest.isEmpty()) return this
        val all = newest + plays
        val (recent, evicted) = orderHistory(all)
        val archived = older.toMutableMap()
        for (play in recent) archived.remove(play.track.id)
        for (play in evicted) play.stats()?.let { archived[play.track.id] = it }
        return copy(plays = recent, older = archived)
    }
}

interface PlaybackHistoryStore {
    suspend fun readHistory(owner: String): LocalPlayHistory
    suspend fun saveHistory(owner: String, value: LocalPlayHistory)
}

internal class ListeningHistory(private val store: PlaybackHistoryStore?) {
    val persistent = store != null
    var value by mutableStateOf(LocalPlayHistory())
        private set
    var ready by mutableStateOf(!persistent)
        private set
    var retry by mutableIntStateOf(0)
    var readFailed by mutableStateOf(false)
        private set
    private var owner: String? = null
    private var lastSaved: LocalPlayHistory? = null
    private val writeLock = Mutex()

    private var lastSelection: Int? = null

    fun record(song: TrackSummary, at: Long, selection: Int? = null) {
        if (!value.enabled) return
        val prior = value.stats(song.id)
        val resumed = prior != null && selection != null && lastSelection == selection
        val event = RecentPlay(song, at, prior?.firstLocalPlayMs ?: at,
            (prior?.localPlays ?: 0) + if (resumed) 0 else 1, prior?.heardSeconds ?: 0)
        value = value.adding(listOf(event))
        lastSelection = selection
    }

    fun credit(song: ULong, seconds: Int) {
        if (!value.enabled || seconds <= 0) return
        val play = value.plays.firstOrNull { it.track.id == song } ?: return
        value = value.copy(plays = value.plays.map {
            if (it === play) it.copy(heardSeconds = it.heardSeconds + seconds) else it
        })
    }

    fun enable(enabled: Boolean) { if (ready) value = value.copy(enabled = enabled) }
    fun clear() { if (ready) value = LocalPlayHistory(enabled = value.enabled) }

    suspend fun observe(id: String, notice: (String) -> Unit) {
        val disk = store ?: return
        readFailed = false
        if (owner != id) {
            val saved = try { disk.readHistory(id) } catch (_: IOException) {
                readFailed = true
                return
            }
            // Playback may start while the account or its file is being restored.
            value = if (owner == null && value.plays.isNotEmpty()) {
                saved.adding(value.plays.map { event ->
                    val old = saved.stats(event.track.id) ?: return@map event
                    event.copy(firstLocalPlayMs = old.firstLocalPlayMs,
                        localPlays = old.localPlays + event.localPlays, heardSeconds = old.heardSeconds + event.heardSeconds)
                })
            } else saved
            lastSaved = saved
            owner = id
            ready = true
        }
        var reported = false
        suspend fun save() = try {
            flush()
            reported = false
        } catch (_: IOException) {
            if (!reported) notice("最近播放未能保存到本机")
            reported = true
        }
        try { snapshotFlow { value }.collect { save() } }
        finally { withContext(NonCancellable) { save() } }
    }

    suspend fun flush() = writeLock.withLock {
        val id = owner ?: return@withLock
        val current = value
        if (current != lastSaved) {
            store?.saveHistory(id, current)
            lastSaved = current
        }
    }
}

internal expect fun orderHistory(rows: List<RecentPlay>): Pair<List<RecentPlay>, List<RecentPlay>>
