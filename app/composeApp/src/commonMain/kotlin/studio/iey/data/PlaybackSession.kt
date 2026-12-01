package studio.iey.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.uuid.Uuid

@Serializable
data class SavedQueue(
    val tracks: List<TrackSummary>,
    val originalIds: List<ULong>? = null,
    val source: String? = null,
    val fetched: Int = 0,
    val manualIds: Set<ULong> = emptySet(),
)

@Serializable
data class Playhead(val songId: ULong, val positionMs: Long)

data class PlaybackSession(val queue: SavedQueue, val head: Playhead)

interface PlaybackSessionStore {
    suspend fun read(owner: String): PlaybackSession?
    suspend fun save(owner: String, value: PlaybackSession)
    suspend fun clear(owner: String)
}

/** Queue edits and small progress updates are atomic independently. A cursor belongs to one queue revision. */
@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
internal class FilePlaybackSessions(private val directory: Path) : PlaybackSessionStore, PlaybackHistoryStore {
    @Serializable private data class QueueFile(val revision: String, val queue: SavedQueue, val initial: Playhead)
    @Serializable private data class CursorFile(val revision: String, val head: Playhead)

    private val fs = FileSystem.SYSTEM
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private var lastOwner: String? = null
    private var lastQueue: QueueFile? = null
    private var lastHead: Playhead? = null

    private inline fun <reified T> decode(path: Path): T? = try {
        if (fs.exists(path)) fs.read(path) { json.decodeFromString<T>(readUtf8()) } else null
    } catch (_: SerializationException) { null }

    private fun write(path: Path, data: String) {
        val temp = directory / "${path.name}.${Uuid.random()}.tmp"
        try {
            fs.write(temp) { writeUtf8(data) }
            fs.atomicMove(temp, path)
        } finally {
            fs.delete(temp)
        }
    }

    override suspend fun read(owner: String): PlaybackSession? = withContext(Dispatchers.IO) {
        lock.withLock {
            val saved = try { decode<QueueFile>(directory / "$owner.queue") } catch (_: IOException) { null }
                ?: return@withLock null
            val point = try { decode<CursorFile>(directory / "$owner.position") } catch (_: IOException) { null }
            val head = point?.takeIf { it.revision == saved.revision }?.head ?: saved.initial
            lastOwner = owner
            lastQueue = saved
            lastHead = head
            PlaybackSession(saved.queue, head)
        }
    }

    override suspend fun save(owner: String, value: PlaybackSession) = withContext(Dispatchers.IO) {
        lock.withLock {
            val old = lastQueue
            if (lastOwner != owner || old == null || old.queue != value.queue) {
                fs.createDirectories(directory)
                val next = QueueFile(Uuid.random().toString(), value.queue, value.head)
                write(directory / "$owner.queue", json.encodeToString(next))
                lastOwner = owner
                lastQueue = next
            } else if (lastHead != value.head) {
                write(directory / "$owner.position", json.encodeToString(CursorFile(old.revision, value.head)))
            }
            lastHead = value.head
        }
    }

    override suspend fun clear(owner: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            fs.delete(directory / "$owner.queue")
            fs.delete(directory / "$owner.position")
            if (lastOwner == owner) {
                lastOwner = null
                lastQueue = null
                lastHead = null
            }
        }
    }

    override suspend fun readHistory(owner: String): LocalPlayHistory = withContext(Dispatchers.IO) {
        lock.withLock { decode<LocalPlayHistory>(directory / "$owner.history") ?: LocalPlayHistory() }
    }

    override suspend fun saveHistory(owner: String, value: LocalPlayHistory) = withContext(Dispatchers.IO) {
        lock.withLock {
            fs.createDirectories(directory)
            write(directory / "$owner.history", json.encodeToString(value))
        }
    }
}
