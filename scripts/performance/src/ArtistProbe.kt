@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)
package studio.iey

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import java.lang.management.ManagementFactory
import kotlin.system.measureNanoTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import studio.iey.data.*
import studio.iey.feature.*
import studio.iey.navigation.ArtistBrowse
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

// Measure a tab change with both lists already loaded. Verify the requested content
// was actually mounted before accepting a sample.
fun main() = runBlocking {
    val allocations = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val seed = LocalIeyRepository.dailySongs().first()
    for (count in listOf(100, 10_000)) {
        val albums = List(count) { CatalogEntry(it.toULong() + 1uL, "Album $it", null) }
        val detail = CatalogDetail(albums.first(), albums.map { seed.copy(id = it.id, name = "Song ${it.id}") })
        val repository = object : IeyRepository by LocalIeyRepository {
            override suspend fun artistAlbums(id: ULong, offset: Int, limit: Int) =
                albums.subList(offset, minOf(offset + limit, count))
        }
        val player = PlayerState(repository = repository).apply { reduced = true }
        val browser = ArtistBrowse(1uL, repository, detail) { detail }
        while (!browser.releases.complete) {
            browser.releases.loadMore()
            check(!browser.releases.failed)
        }
        check(browser.releases.items.size == count)
        for ((width, height) in listOf(390 to 800, 1280 to 850)) {
            browser.showReleases = false
            val scene = ImageComposeScene(width, height, coroutineContext = Dispatchers.Unconfined) {
                CompositionLocalProvider(LocalRemoteArtwork provides false, LocalDemoArtwork provides false) {
                    IeyTheme(player.appPalette.palette, true, reducedMotion = true) {
                        SharedTransitionLayout {
                            AnimatedContent(Unit) { _ ->
                                CompositionLocalProvider(LocalNavAnimatedContentScope provides this) {
                                    ArtistContent(player, detail, browser, IeyDensityTokens.at(width.dp), 0.dp, stacked = false) {}
                                }
                            }
                        }
                    }
                }
            }
            try {
                val samples = listOf(mutableListOf<Pair<Long, Long>>(), mutableListOf())
                scene.render(0).close()
                repeat(24) { i ->
                    val showAlbums = i % 2 == 0
                    val before = allocations.currentThreadAllocatedBytes
                    val elapsed = measureNanoTime {
                        browser.showReleases = showAlbums
                        Snapshot.sendApplyNotifications()
                        scene.render((i + 1) * 250_000_000L).close()
                    }
                    if (i >= 6) samples[i % 2].add(elapsed to (allocations.currentThreadAllocatedBytes - before))
                    val expected = if (showAlbums) "Album 0" else "Song 1"
                    check(scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }.any { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == expected }
                    }) { "Missing $expected" }
                }
                samples.forEachIndexed { index, rows ->
                    val tab = if (index == 0) "albums" else "songs"
                    val ms = rows.map { it.first }.sorted()[4] / 1e6
                    println("artist $width $count $tab $ms ${rows.map { it.second }.sorted()[4]}")
                }
            } finally { scene.close() }
        }
    }
}
