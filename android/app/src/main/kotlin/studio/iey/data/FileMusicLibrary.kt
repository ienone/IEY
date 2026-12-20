package studio.iey.data

import androidx.compose.runtime.*
import java.io.File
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

internal class FileMusicLibrary(private val dir: File) : DeviceMusic {
    private val lock = Mutex()
    private var entries by mutableStateOf(readLibrary(dir.absolutePath).toIndex())
    override val songs by derivedStateOf { entries.values.map { it.song } }
    override fun location(id: ULong) = entries[id]?.location

    override suspend fun add(locations: List<String>, read: (String) -> DeviceTags): Int = lock.withLock {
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

    override suspend fun remove(id: ULong) = lock.withLock {
        if (id in entries) withContext(Dispatchers.IO) {
            entries = editLibrary(dir.absolutePath, emptyList(), id).toIndex()
        }
    }

    override suspend fun lyrics(id: ULong): LyricDocument = withContext(Dispatchers.IO) {
        val file = location(id)?.let(::File)?.takeIf { it.isAbsolute } ?: return@withContext LyricDocument(emptyList())
        val lrc = file.resolveSibling(file.nameWithoutExtension + ".lrc")
        if (!lrc.isFile || lrc.length() > 2_000_000) return@withContext LyricDocument(emptyList())
        studio.iey.bindings.localLyrics(lrc.readText()).toDocument()
    }
}
