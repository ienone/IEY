@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.*
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import studio.iey.bindings.DesktopAudioEngine
import studio.iey.bindings.NoHandle
import studio.iey.data.*
import studio.iey.feature.CollectionPage
import studio.iey.theme.IeyDensityTokens
import androidx.compose.ui.unit.dp
import studio.iey.feature.Lyrics
import studio.iey.feature.VolumeControl
import studio.iey.navigation.PlayerState

class PlayerInteractionTest {
    @Test
    fun largeCollectionComposesVisibleRowsAndCanJumpToTheEnd() = runBlocking {
        val source = LocalIeyRepository.dailySongs().first()
        val s = PlayerState()
        s.favorites.addAll(List(2400) { i -> source.copy(id = i.toULong() + 1uL, name = "曲目 $i") })
        val scene = ImageComposeScene(390, 844, coroutineContext = Dispatchers.Unconfined) {
            MaterialTheme { CollectionPage(s, IeyDensityTokens.at(390.dp), liked = true, inset = 0.dp) }
        }
        AutoCloseable { scene.close() }.use {
            fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
            fun rows() = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.filter { it.startsWith("track-row-") }
            scene.render(0).close()
            scene.render(16_666_667).close()
            assertTrue(rows().size in 4..30)
            val list = nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == "collection-list" }
            check(list.config[SemanticsActions.ScrollToIndex].action!!.invoke(2399))
            repeat(6) { scene.render((it + 2) * 16_666_667L).close() }
            assertTrue("track-row-2400" in rows())
            assertTrue(rows().size < 30)
        }
    }

    @Test
    fun queueEditsRespectTheCurrentSongAndWrapInListeningOrder() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(4)
        val s = PlayerState()
        s.play(songs[2], songs, "daily")
        s.syncPlayback(45_000, false)
        s.moveQueuedSong(s.nextInQueue.indexOf(songs[0]), 0)
        assertEquals(songs[2].id, s.track?.id)
        assertEquals(45_000L, s.positionMs)
        assertFalse(s.playing)
        assertEquals("daily", s.queueSource)
        s.skip(1)
        assertEquals(songs[0].id, s.track?.id)
        s.moveQueuedSong(s.nextInQueue.indexOf(songs[3]), s.nextInQueue.lastIndex)
        s.skip(-1)
        assertEquals(songs[3].id, s.track?.id)
        assertEquals(songs.map { it.id }.toSet(), s.upcoming.map { it.id }.toSet())
    }

    @Test
    fun lyricsBrowseAndSeekKeepsPauseAndRestoresFollowing() {
        val lines = List(32) { i ->
            LyricLine((i + 1) * 1000L, 1000, "Verse $i", emptyList(), "译文 $i")
        }
        val repository = object : IeyRepository by LocalIeyRepository {
            override suspend fun lyrics(id: ULong) = LyricDocument(lines)
        }
        val s = PlayerState(repository = repository)
        runBlocking {
            s.loadDaily()
            s.loadLyrics(s.track!!.id)
        }
        s.reduced = true
        s.syncPlayback(0, false)
        val scene = ImageComposeScene(460, 520, coroutineContext = Dispatchers.Unconfined) {
            MaterialTheme { Lyrics(s, compact = false) }
        }
        var nanos = 0L
        fun settle() = repeat(40) { scene.render(nanos).close(); nanos += 16_666_667 }
        fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
        fun tagged(tag: String) = nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun hasText(text: String) = nodes().any { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
        }
        fun click(tag: String) {
            val at = tagged(tag).boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, at)
            scene.sendPointerEvent(PointerEventType.Release, at)
            settle()
        }
        try {
            settle()
            assertTrue(hasText("译文 0"))
            s.lyricTranslations = false
            settle()
            assertFalse(hasText("译文 0"))
            s.lyricTranslations = true
            settle()
            assertFalse(tagged("lyric-line-0").config[SemanticsProperties.Selected])
            click("lyric-line-1")
            assertEquals(2000L, s.positionMs)
            assertFalse(s.playing)
            assertTrue(tagged("lyric-line-1").config[SemanticsProperties.Selected])

            scene.sendPointerEvent(
                PointerEventType.Scroll, Offset(200f, 260f),
                scrollDelta = Offset(0f, 5f), type = PointerType.Mouse,
            )
            settle()
            assertTrue(hasText("回到当前歌词"))
            s.syncPlayback(23_000L, true)
            settle()
            assertFalse(hasText("译文 22"))
            val button = nodes().first { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "回到当前歌词" }
            }
            val at = button.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, at)
            scene.sendPointerEvent(PointerEventType.Release, at)
            settle()
            assertFalse(hasText("回到当前歌词"))
            assertTrue(tagged("lyric-line-22").config[SemanticsProperties.Selected])
            assertTrue(hasText("译文 22"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun changingVolumeAndMuteReachDesktopEngineAndSurviveSwitchingTracks() {
        val output = mutableListOf<Float>()
        val engine = object : DesktopAudioEngine(NoHandle) {
            override fun setVolume(volume: Float) { output += volume }
        }
        DesktopAudioController(engine).use { audio ->
            val s = PlayerState(audio = audio)
            for (dock in listOf(true, false)) {
                val target = if (dock) .36f else .48f
                val scene = ImageComposeScene(360, 240, coroutineContext = Dispatchers.Unconfined) {
                    MaterialTheme { VolumeControl(s, inDock = dock) }
                }
                var nanos = 0L
                fun settle() = repeat(28) {
                    scene.render(nanos).close()
                    nanos += 16_666_667
                }
                fun control(label: String) = scene.semanticsOwners.flatMap {
                    it.unmergedRootSemanticsNode.subtree()
                }.first { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                fun click(label: String) {
                    assertTrue(control(label).config[SemanticsActions.OnClick].action!!.invoke())
                    settle()
                }
                try {
                    settle()
                    click("调节音量")
                    assertTrue(control("播放音量").config[SemanticsActions.SetProgress].action!!.invoke(target))
                    settle()
                    click("静音")
                    runBlocking { s.loadDaily() }
                    s.skip(1)
                    assertEquals(0f, s.volume)
                    click("取消静音")
                    assertEquals(target, s.volume)
                } finally {
                    scene.close()
                }
            }
            s.adjustVolume(Float.NaN)
            assertEquals(listOf(.36f, 0f, .36f, .48f, 0f, .48f), output)
        }
    }
}
