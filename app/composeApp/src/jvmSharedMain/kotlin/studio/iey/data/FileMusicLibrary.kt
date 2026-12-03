package studio.iey.data

import androidx.compose.runtime.*
import java.io.File
import java.security.MessageDigest
import java.nio.file.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.json.Json

internal data class DeviceTags(val title: String, val artist: String, val album: String, val duration: Long,
    val artwork: ByteArray? = null)

@Serializable
private data class Entry(val location: String, val song: TrackSummary)

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
internal class FileMusicLibrary(private val dir: File) : DeviceMusic {
    private val index = dir.resolve("library.json")
    private val lock = Mutex()
    private fun readIndex(): List<Entry> {
        if (!index.isFile) return emptyList()
        return try {
            index.inputStream().use { Json.decodeFromStream<List<Entry>>(it) }
        } catch (_: kotlinx.serialization.SerializationException) {
            runCatching { Files.move(index.toPath(), dir.resolve("library-${System.currentTimeMillis()}.broken").toPath()) }
            emptyList()
        } catch (_: java.io.IOException) {
            emptyList()
        }
    }
    private var entries by mutableStateOf(readIndex().associateBy { it.song.id })
    override val songs by derivedStateOf { entries.values.map { it.song } }
    override fun location(id: ULong) = entries[id]?.location

    suspend fun add(locations: List<String>, read: (String) -> DeviceTags): Int = lock.withLock {
        withContext(Dispatchers.IO) {
            check(dir.isDirectory || dir.mkdirs())
            val next = entries.toMutableMap()
            val hash = MessageDigest.getInstance("SHA-256")
            var count = 0
            for (location in locations.distinct()) {
                ensureActive()
                val tags = try {
                    read(location)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    continue
                }
                val digest = hash.digest(location.toByteArray())
                val id = DeviceIdBase or (java.nio.ByteBuffer.wrap(digest).long.toULong() and (DeviceIdBase - 1uL))
                check(next[id]?.location.let { it == null || it == location })
                val art = tags.artwork?.takeIf { it.size in 1..8_388_608 }?.let { bytes ->
                    dir.resolve("$id.cover").apply { writeBytes(bytes) }.toURI().toString()
                }
                val song = TrackSummary(id, tags.title, listOf(tags.artist).filter(String::isNotBlank),
                    tags.album, tags.duration, art)
                next[id] = Entry(location, song)
                count++
            }
            if (count > 0) persist(next)
            count
        }
    }

    // Publish before returning to the caller's dispatcher. Cancellation after the
    // atomic move must not leave the next edit working from an obsolete index.
    private fun persist(updated: Map<ULong, Entry>) {
        if (entries.isEmpty() && index.isFile) {
            check(index.inputStream().use { Json.decodeFromStream<List<Entry>>(it).isEmpty() })
        }
        val temp = dir.resolve("library.tmp")
        try {
            temp.outputStream().buffered().use { Json.encodeToStream(updated.values.toList(), it) }
            try {
                Files.move(temp.toPath(), index.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), index.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            entries = updated
        } finally {
            temp.delete()
        }
    }

    override suspend fun remove(id: ULong) = lock.withLock {
        if (id in entries) withContext(Dispatchers.IO) {
            persist(entries - id)
            dir.resolve("$id.cover").delete()
            Unit
        }
    }

    override suspend fun lyrics(id: ULong): LyricDocument = withContext(Dispatchers.IO) {
        val file = location(id)?.let(::File)?.takeIf { it.isAbsolute } ?: return@withContext LyricDocument(emptyList())
        val lrc = file.resolveSibling(file.nameWithoutExtension + ".lrc")
        if (!lrc.isFile || lrc.length() > 2_000_000) return@withContext LyricDocument(emptyList())
        val stamp = Regex("""\[(\d+):(\d{2})(?:[.:](\d{1,3}))?]""")
        val lines = lrc.readLines().flatMap { line ->
            val words = stamp.replace(line, "").trim()
            stamp.findAll(line).mapNotNull { match ->
                val (min, sec, fraction) = match.destructured
                val minutes = min.toLongOrNull() ?: return@mapNotNull null
                val remainder = sec.toLong() * 1000 + fraction.padEnd(3, '0').toLong()
                if (minutes > (Long.MAX_VALUE - remainder) / 60000) return@mapNotNull null
                val ms = minutes * 60000 + remainder
                LyricLine(ms, null, words, emptyList(), null)
            }.toList()
        }
        LyricDocument(lines.sortedBy { it.startMs })
    }
}
