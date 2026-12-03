@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
package studio.iey

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import java.lang.management.ManagementFactory
import kotlin.system.measureNanoTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import studio.iey.data.*
import studio.iey.feature.*
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

// Use the same populated four sections on every query. Exclude network, debounce
// and disk artwork so the measurement isolates mounting and drawing the results.
private object Matches : IeyRepository by LocalIeyRepository {
    override suspend fun searchTracks(keywords: String, offset: Int, limit: Int) = LocalIeyRepository.searchTracks("", offset, limit)
    override suspend fun searchPlaylists(keywords: String, offset: Int, limit: Int) = LocalIeyRepository.searchPlaylists("", offset, limit)
    override suspend fun searchArtists(keywords: String, offset: Int, limit: Int) = LocalIeyRepository.searchArtists("", offset, limit)
    override suspend fun searchAlbums(keywords: String, offset: Int, limit: Int) = LocalIeyRepository.searchAlbums("", offset, limit)
}

fun main() = runBlocking {
    val allocations = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    for ((width, height) in listOf(740 to 108, 354 to 520, 860 to 630)) {
        val state = PlayerState(repository = Matches)
        val scene = ImageComposeScene(width, height, coroutineContext = coroutineContext.minusKey(Job)) {
            CompositionLocalProvider(LocalRemoteArtwork provides false, LocalDemoArtwork provides false) {
                IeyTheme(state.appPalette.palette, true, reducedMotion = true) {
                    key(state.search) { CombinedSearch(state, IeyDensityTokens.at(width.dp), 0.dp) }
                }
            }
        }
        try {
            val times = mutableListOf<Long>()
            val bytes = mutableListOf<Long>()
            repeat(12) { round ->
                state.query = "query $round"
                with(state.search) {
                    for (page in listOf(songs, playlists, artists, albums)) {
                        page.loadMore()
                        check(page.items.isNotEmpty())
                    }
                }
                yield()
                val before = allocations.currentThreadAllocatedBytes
                val elapsed = measureNanoTime { scene.render(round * 250_000_000L).close() }
                if (round >= 3) {
                    bytes.add(allocations.currentThreadAllocatedBytes - before)
                    times.add(elapsed)
                }
            }
            val sections = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }.count { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "查看全部" }
            }
            check(sections in 1..4)
            println("search ${width}x$height ms=${times.sorted()[4] / 1e6} bytes=${bytes.sorted()[4]} sections=$sections")
        } finally { scene.close() }
    }
}
