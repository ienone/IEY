package studio.iey.data

import androidx.compose.runtime.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okio.IOException

@Serializable
data class LocalPlayHistory(val enabled: Boolean = true, val plays: List<RecentPlay> = emptyList()) {
    fun adding(newest: List<RecentPlay>): LocalPlayHistory {
        if (!enabled || newest.isEmpty()) return this
        return copy(plays = (newest + plays).sortedByDescending { it.playedAtMs }.distinctBy { it.track.id }.take(100))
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

    fun record(song: TrackSummary, at: Long) { value = value.adding(listOf(RecentPlay(song, at))) }
    fun enable(enabled: Boolean) { if (ready) value = value.copy(enabled = enabled) }
    fun clear() { if (ready) value = value.copy(plays = emptyList()) }

    suspend fun observe(id: String, notice: (String) -> Unit) {
        val disk = store ?: return
        readFailed = false
        if (owner != id) {
            val saved = try { disk.readHistory(id) } catch (_: IOException) {
                readFailed = true
                return
            }
            // Playback may start while the account or its file is being restored.
            value = if (owner == null) saved.adding(value.plays) else saved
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
