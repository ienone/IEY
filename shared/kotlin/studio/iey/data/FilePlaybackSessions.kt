package studio.iey.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.IOException
import okio.Path
import studio.iey.bindings.BridgeException
import studio.iey.bindings.Cursor
import studio.iey.bindings.QueueData
import studio.iey.bindings.SessionFiles

/** Serialize disk access per store. Only an edited queue needs a metadata transfer. */
internal class FilePlaybackSessions(directory: Path) : PlaybackSessionStore, PlaybackHistoryStore, InboxReadStore {
    private val files = SessionFiles(directory.toString())
    private val lock = Mutex()
    private var listener: String? = null
    private var previous: PlaybackSession? = null

    private suspend fun <T> access(block: () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try { block() } catch (error: BridgeException.Storage) {
                throw IOException(error.message, error)
            }
        }
    }

    override suspend fun read(owner: String) = access {
        previous = null
        val saved = files.load(owner) ?: return@access null
        val q = saved.queue
        val head = saved.head
        val queue = SavedQueue(q.tracks.map { it.track() }, q.originalIds, q.source, q.fetched,
            q.manualIds.toSet(), q.playlistOrder, q.originalSlots, q.sourcePositions)
        listener = owner
        PlaybackSession(queue, Playhead(head.songId, head.positionMs, head.queueIndex)).also { previous = it }
    }

    override suspend fun save(owner: String, value: PlaybackSession) = access {
        val old = previous?.takeIf { owner == listener }
        if (old == value) return@access
        val queue = value.queue.takeUnless { it == old?.queue }?.let {
            QueueData(it.tracks.map { song -> song.nativeSong() }, it.originalIds, it.source, it.fetched,
                it.manualIds.toList(), it.playlistOrder, it.originalSlots, it.sourcePositions)
        }
        val head = value.head
        files.save(owner, queue, Cursor(head.songId, head.positionMs, head.queueIndex))
        listener = owner
        previous = value
    }

    override suspend fun clear(owner: String) = access {
        if (listener == owner) previous = null
        files.clear(owner)
    }

    override suspend fun readHistory(owner: String) = access { files.history(owner).history() }
    override suspend fun saveHistory(owner: String, value: LocalPlayHistory) = access { files.saveHistory(owner, value.journal()) }
    override suspend fun readReceipts(owner: ULong) = access { files.receipts(owner.toString()) }
    override suspend fun saveReceipts(owner: ULong, marks: Map<String, Long>) = access { files.saveReceipts(owner.toString(), marks) }
}
