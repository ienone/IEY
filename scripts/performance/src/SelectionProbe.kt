package studio.iey

import kotlin.system.measureNanoTime
import kotlinx.coroutines.runBlocking
import studio.iey.data.LocalIeyRepository
import studio.iey.navigation.PlayerState

// On revisions before indexed selection, replace the first selectSong argument with songs[index].
fun main() = runBlocking {
    val seed = LocalIeyRepository.dailySongs().first()
    for (count in listOf(100, 10_000)) {
        val songs = List(count) { seed.copy(id = it.toULong() + 1uL) }
        val player = PlayerState()
        val source = "playlist/71"
        player.play(songs.first(), songs, source)
        val order = player.upcoming
        fun select(index: Int) = player.selectSong(index, songs, source)
        val samples = List(16) {
            val elapsed = measureNanoTime {
                repeat(500) { step -> select(count - 2 + step % 2) }
            }
            check(player.upcoming === order && player.track == songs.last() && player.nextInQueue.first() == songs.first())
            elapsed / 500.0
        }
        println("$count,${samples.drop(5).sorted()[5]}")
    }
}
