package studio.iey.data

import androidx.compose.runtime.*
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import okio.buffer
import okio.source
import studio.iey.bindings.localLyrics
import studio.iey.bindings.LocalEntry
import studio.iey.bindings.LocalSong
import studio.iey.bindings.editLibrary
import studio.iey.bindings.importSlots
import studio.iey.bindings.readLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

internal fun deviceMusicSource(directory: File) = DeviceMusicSource {
    withContext(Dispatchers.IO) { FileMusicLibrary(directory) }
}

private data class Entry(val location: String, val song: TrackSummary)

private fun List<LocalEntry>.toIndex() = associate { entry ->
    val song = entry.song
    song.id to Entry(entry.location, TrackSummary(
        song.id, song.name, song.artists, song.album, song.durationMs, song.coverUrl,
        song.artistRefs.map { ArtistRef(it.id, it.name) }, song.albumId,
    ))
}

private const val MaxLyricBytes = 2_000_000L

internal class FileMusicLibrary(private val dir: File) {
    private val lock = Mutex()
    private var entries by mutableStateOf(readLibrary(dir.absolutePath).toIndex())
    val songs by derivedStateOf { entries.values.map { it.song } }
    fun location(id: ULong) = entries[id]?.location

    suspend fun add(locations: List<String>, read: (String) -> DeviceTags): Int = lock.withLock {
        withContext(Dispatchers.IO) {
            check(dir.isDirectory || dir.mkdirs())
            val updates = mutableListOf<LocalEntry>()
            for ((location, id) in importSlots(locations)) {
                ensureActive()
                val tags = try {
                    read(location)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    continue
                }
                check(entries[id]?.location.let { it == null || it == location })
                val art = tags.artwork?.takeIf { it.size in 1..8_388_608 }?.let { bytes ->
                    dir.resolve("$id.cover").apply { writeBytes(bytes) }.toURI().toString()
                }
                updates += LocalEntry(location, LocalSong(id, tags.title, listOf(tags.artist).filter(String::isNotBlank),
                    tags.album, tags.duration, art, emptyList(), null))
            }
            // Publish on the IO dispatcher before cancellation can interrupt the return.
            if (updates.isNotEmpty()) entries = editLibrary(dir.absolutePath, updates, null).toIndex()
            updates.size
        }
    }

    suspend fun remove(id: ULong) = lock.withLock {
        if (id in entries) withContext(Dispatchers.IO) {
            entries = editLibrary(dir.absolutePath, emptyList(), id).toIndex()
            attachment(id).delete()
        }
    }

    private fun attachment(id: ULong) = dir.resolve("$id.lrc")

    // SAF grants access to one document, not its siblings. Keep only the
    // selected text in the private library, keyed by song rather than title.
    suspend fun attachLyrics(id: ULong, open: () -> InputStream): LyricDocument? = withContext(Dispatchers.IO) {
        val bytes = open().source().buffer().use { input ->
            if (input.request(MaxLyricBytes + 1)) return@withContext null
            input.readByteArray()
        }
        val document = localLyrics(bytes)?.toDocument()?.takeIf { doc -> doc.lines.any { it.text.isNotBlank() } }
            ?: return@withContext null
        lock.withLock {
            check(id in entries)
            val temp = Files.createTempFile(dir.toPath(), "lyrics-", ".tmp")
            try {
                Files.write(temp, bytes)
                Files.move(temp, attachment(id).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temp)
            }
        }
        document
    }

    suspend fun lyrics(id: ULong): LyricDocument = withContext(Dispatchers.IO) {
        val location = location(id) ?: return@withContext LyricDocument(emptyList())
        val file = attachment(id).takeIf { it.isFile } ?: File(location).takeIf { it.isAbsolute }
            ?.let { it.resolveSibling(it.nameWithoutExtension + ".lrc") }
        if (file == null || !file.isFile || file.length() > MaxLyricBytes) return@withContext LyricDocument(emptyList())
        localLyrics(file.readBytes())?.toDocument() ?: LyricDocument(emptyList())
    }
}
