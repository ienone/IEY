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

}

internal expect fun createJournal(): HistoryJournal

internal interface HistoryJournal {
    fun restore(saved: LocalPlayHistory, merge: Boolean): LocalPlayHistory
    fun record(snapshot: LocalPlayHistory, song: TrackSummary, at: Long, resumed: Boolean): LocalPlayHistory
    fun credit(song: ULong, seconds: Int): Long?
    fun enable(on: Boolean)
    fun clear()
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

    private val journal = createJournal()
    private var lastSelection: Int? = null

    fun record(song: TrackSummary, at: Long, selection: Int? = null) {
        if (!value.enabled) return
        value = journal.record(value, song, at, selection != null && lastSelection == selection)
        lastSelection = selection
    }

    fun credit(song: ULong, seconds: Int) {
        val total = journal.credit(song, seconds) ?: return
        value = value.copy(plays = value.plays.map {
            if (it.track.id == song) it.copy(heardSeconds = total) else it
        })
    }

    fun enable(enabled: Boolean) {
        if (!ready) return
        journal.enable(enabled)
        value = value.copy(enabled = enabled)
    }

    fun clear() {
        if (!ready) return
        journal.clear()
        value = LocalPlayHistory(enabled = value.enabled)
    }

    suspend fun observe(id: String, notice: (String) -> Unit) {
        val disk = store ?: return
        readFailed = false
        if (owner != id) {
            val saved = try { disk.readHistory(id) } catch (_: IOException) {
                readFailed = true
                return
            }
            // Playback may start while the account or its file is being restored.
            value = journal.restore(saved, merge = owner == null)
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
