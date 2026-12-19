package studio.iey.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.uuid.Uuid

/** Queue edits and small progress updates are atomic independently. A cursor belongs to one queue revision. */
@OptIn(kotlin.uuid.ExperimentalUuidApi::class, kotlinx.serialization.ExperimentalSerializationApi::class)
internal class FilePlaybackSessions(private val directory: Path) : PlaybackSessionStore, PlaybackHistoryStore, InboxReadStore {
    override suspend fun readReceipts(owner: ULong) = access {
        decode<Map<String, Long>>(directory / "$owner.receipts").orEmpty()
    }

    override suspend fun saveReceipts(owner: ULong, marks: Map<String, Long>) = access {
        fs.createDirectories(directory)
        write(directory / "$owner.receipts", marks)
    }

    @Serializable private data class QueueFile(val revision: String, val queue: SavedQueue, val initial: Playhead)
    @Serializable private data class CursorFile(val revision: String, val head: Playhead)

    private val fs = FileSystem.SYSTEM
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private class Saved(val owner: String, val revision: String, val session: PlaybackSession)
    private var saved: Saved? = null

    private inline fun <reified T> decode(path: Path): T? = try {
        if (fs.exists(path)) fs.read(path) { json.decodeFromStream<T>(inputStream()) } else null
    } catch (_: SerializationException) { null }

    private inline fun <reified T> write(path: Path, data: T) {
        val temp = directory / "${path.name}.${Uuid.random()}.tmp"
        try {
            fs.write(temp) { json.encodeToStream(data, outputStream()) }
            fs.atomicMove(temp, path)
        } finally {
            fs.delete(temp)
        }
    }

    private suspend fun <T> access(block: () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock { block() }
    }

    override suspend fun read(owner: String): PlaybackSession? = access {
        // A missing or unreadable queue must be written again even if playback is unchanged.
        saved = null
        val file = try { decode<QueueFile>(directory / "$owner.queue") } catch (_: IOException) { null }
            ?: return@access null
        val point = try { decode<CursorFile>(directory / "$owner.position") } catch (_: IOException) { null }
        val head = point?.takeIf { it.revision == file.revision }?.head ?: file.initial
        PlaybackSession(file.queue, head).also { saved = Saved(owner, file.revision, it) }
    }

    override suspend fun save(owner: String, value: PlaybackSession): Unit = access {
        val old = saved
        if (old == null || old.owner != owner || old.session.queue != value.queue) {
            fs.createDirectories(directory)
            val revision = Uuid.random().toString()
            write(directory / "$owner.queue", QueueFile(revision, value.queue, value.head))
            saved = Saved(owner, revision, value)
        } else if (old.session.head != value.head) {
            write(directory / "$owner.position", CursorFile(old.revision, value.head))
            saved = Saved(owner, old.revision, value)
        }
    }

    override suspend fun clear(owner: String) = access {
        if (saved?.owner == owner) saved = null
        fs.delete(directory / "$owner.queue")
        fs.delete(directory / "$owner.position")
    }

    override suspend fun readHistory(owner: String): LocalPlayHistory = access {
        decode<LocalPlayHistory>(directory / "$owner.history") ?: LocalPlayHistory()
    }

    override suspend fun saveHistory(owner: String, value: LocalPlayHistory) = access {
        fs.createDirectories(directory)
        write(directory / "$owner.history", value)
    }
}
