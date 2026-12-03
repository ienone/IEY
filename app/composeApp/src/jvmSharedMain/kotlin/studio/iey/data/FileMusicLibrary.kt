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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal data class DeviceTags(val title: String, val artist: String, val album: String, val duration: Long,
    val artwork: ByteArray? = null)

@Serializable
private data class Entry(val location: String, val song: TrackSummary)

internal class FileMusicLibrary(private val dir: File) : DeviceMusic {
    private val index = dir.resolve("library.json")
    private val lock = Mutex()
    private fun readIndex(): List<Entry> {
        if (!index.isFile) return emptyList()
        return try {
            Json.decodeFromString<List<Entry>>(index.readText())
        } catch (_: kotlinx.serialization.SerializationException) {
            runCatching { Files.move(index.toPath(), dir.resolve("library-${System.currentTimeMillis()}.broken").toPath()) }
            emptyList()
        } catch (_: java.io.IOException) {
            emptyList()
        }
    }
    private var entries by mutableStateOf(readIndex())
    override val songs by derivedStateOf { entries.map { it.song } }
    override fun location(id: ULong) = entries.firstOrNull { it.song.id == id }?.location

    suspend fun add(locations: List<String>, read: (String) -> DeviceTags): Int = lock.withLock {
        val before = entries
        val (result, imported) = withContext(Dispatchers.IO) {
            check(dir.isDirectory || dir.mkdirs())
            val next = before.associateBy { it.song.id }.toMutableMap()
            var count = 0
            for (location in locations.distinct()) {
                val tags = try { read(location) } catch (_: Exception) { continue }
                val digest = MessageDigest.getInstance("SHA-256").digest(location.toByteArray())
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
            val updated = next.values.toList()
            persist(updated)
            updated to count
        }
        entries = result
        imported
    }

    private fun persist(updated: List<Entry>) {
        val temp = dir.resolve("library.tmp")
        temp.writeText(Json.encodeToString(updated))
        if (entries.isEmpty() && index.isFile) check(Json.decodeFromString<List<Entry>>(index.readText()).isEmpty())
        try {
            Files.move(temp.toPath(), index.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), index.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override suspend fun remove(id: ULong) = lock.withLock {
        val updated = entries.filterNot { it.song.id == id }
        if (updated.size != entries.size) {
            withContext(Dispatchers.IO) {
                persist(updated)
                dir.resolve("$id.cover").delete()
            }
            entries = updated
        }
    }

    override suspend fun lyrics(id: ULong): LyricDocument = withContext(Dispatchers.IO) {
        val file = location(id)?.let(::File)?.takeIf { it.isAbsolute } ?: return@withContext LyricDocument(emptyList())
        val lrc = file.resolveSibling(file.nameWithoutExtension + ".lrc")
        if (!lrc.isFile || lrc.length() > 2_000_000) return@withContext LyricDocument(emptyList())
        val stamp = Regex("""\[(\d+):(\d{2})(?:[.:](\d{1,3}))?]""")
        val lines = lrc.readLines().flatMap { line ->
            val words = stamp.replace(line, "").trim()
            stamp.findAll(line).map { match ->
                val (min, sec, fraction) = match.destructured
                val ms = min.toLong() * 60000 + sec.toLong() * 1000 + fraction.padEnd(3, '0').toLong()
                LyricLine(ms, null, words, emptyList(), null)
            }.toList()
        }
        LyricDocument(lines.sortedBy { it.startMs })
    }
}
