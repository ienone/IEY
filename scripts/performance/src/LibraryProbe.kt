package studio.iey

import java.lang.management.ManagementFactory
import java.nio.file.Files
import kotlin.system.measureNanoTime
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import studio.iey.data.FilePlaybackSessions
import studio.iey.data.PlaybackSession
import studio.iey.data.Playhead
import studio.iey.data.SavedQueue
import studio.iey.data.DeviceTags
import studio.iey.data.FileMusicLibrary
import studio.iey.feature.TrackOrder
import studio.iey.feature.playlistView
import studio.iey.navigation.PlayerState

// Runs against either checkout. Keep audio, disk import and UI rendering outside
// the timed sections. Compare checksums as well as elapsed time and allocations.
private val allocations = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

private inline fun measure(label: String, includeWorkers: Boolean = false, task: () -> Long) {
    val bytesAllocated = if (includeWorkers) allocations::getTotalThreadAllocatedBytes else allocations::getCurrentThreadAllocatedBytes
    val times = mutableListOf<Long>()
    val bytes = mutableListOf<Long>()
    var checksum = 0L
    repeat(7) { round ->
        val start = bytesAllocated()
        val elapsed = measureNanoTime { checksum += task() }
        val allocated = bytesAllocated() - start
        if (round >= 2) {
            times.add(elapsed)
            bytes.add(allocated)
        }
    }
    println("$label ms=${times.sorted()[2] / 1e6} bytes=${bytes.sorted()[2]} checksum=$checksum")
}

fun main(args: Array<String>) = runBlocking {
    val count = args.single().toInt()
    require(count >= 2)
    val directory = Files.createTempDirectory("iey-library-probe").toFile()
    try {
        FileMusicLibrary(directory).add(List(count) { "song-$it" }) { name ->
            DeviceTags(name, "Artist ${name.hashCode() % 173}", "Album", 180_000)
        }
        val library = FileMusicLibrary(directory)
        val songs = library.songs
        check(songs.size == count)
        measure("lookup_20000") {
            (0 until 20_000).sumOf { library.location(songs[it * 197 % count].id)!!.length.toLong() }
        }
        val player = PlayerState()
        measure("skip_and_preview_200") {
            player.play(songs[count / 2], songs, "device")
            (0 until 200).sumOf {
                player.skip(1)
                player.nextInQueue.first().id.toLong()
            }
        }
        if (count >= 4) measure("move_across_queue_end_200") {
            player.play(songs[count - 2], songs, "device")
            repeat(100) {
                player.moveQueuedSong(0, 2)
                player.moveQueuedSong(2, 0)
            }
            check(player.upcoming == songs)
            player.upcoming.hashCode().toLong()
        }
        if (count >= 4) {
            player.play(songs.first(), songs, "device")
            val moves = List(100) { i ->
                val from = (i * 197) % (count - 3)
                from to from + 2
            }
            measure("move_scattered_neighbors_200") {
                for ((from, to) in moves) player.moveQueuedSong(from, to)
                for (i in moves.indices.reversed()) player.moveQueuedSong(moves[i].second, moves[i].first)
                check(player.upcoming == songs)
                player.upcoming.hashCode().toLong()
            }
            measure("move_full_length_20") {
                repeat(10) {
                    player.moveQueuedSong(0, count - 2)
                    player.moveQueuedSong(count - 2, 0)
                }
                check(player.upcoming == songs)
                player.upcoming.hashCode().toLong()
            }
        }
        measure("reselect_same_queue_200") {
            (0 until 200).sumOf {
                player.play(songs[it % count], songs, "device")
                player.track!!.id.toLong()
            }
        }
        measure("skip_only_200") {
            player.play(songs[count / 2], player.upcoming, "device")
            (0 until 200).sumOf {
                player.skip(1)
                player.track!!.id.toLong()
            }
        }
        measure("preview_after_skip_200") {
            player.play(songs[count / 2], player.upcoming, "device")
            (0 until 200).sumOf {
                player.skip(1)
                player.nextInQueue.first().id.toLong()
            }
        }
        if (java.lang.Boolean.getBoolean("iey.queueOnly")) return@runBlocking
        val session = PlaybackSession(SavedQueue(songs), Playhead(songs.first().id, 1234))
        val path = directory.toOkioPath()
        measure("queue_round_trip", includeWorkers = true) {
            FilePlaybackSessions(path).save("probe", session)
            val restored = FilePlaybackSessions(path).read("probe")
            check(restored == session)
            // Compare the same fields across versions that add optional session metadata.
            restored.queue.tracks.hashCode().toLong() + restored.head.songId.toLong() + restored.head.positionMs
        }
        measure("sort_artists") {
            playlistView(songs, "", TrackOrder.Artist).hashCode().toLong()
        }
    } finally {
        directory.deleteRecursively()
    }
}
