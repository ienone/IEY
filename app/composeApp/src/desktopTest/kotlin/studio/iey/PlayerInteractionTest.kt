@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.*
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import studio.iey.bindings.DesktopAudioEngine
import studio.iey.bindings.NoHandle
import studio.iey.data.*
import studio.iey.feature.CollectionPage
import studio.iey.feature.SpectrumBars
import studio.iey.feature.drawFmSpectrum
import studio.iey.theme.IeyDensityTokens
import androidx.compose.ui.unit.dp
import studio.iey.feature.Lyrics
import studio.iey.feature.LyricCue
import studio.iey.feature.cueAt
import studio.iey.feature.lyricCues
import studio.iey.feature.VolumeControl
import studio.iey.feature.NowPlayingStage
import studio.iey.feature.PlayerDockLayout
import studio.iey.feature.TransportMotion
import studio.iey.feature.TimedLyricText
import studio.iey.theme.IeyTheme
import studio.iey.navigation.SleepTimer
import kotlin.time.Duration.Companion.minutes
import studio.iey.navigation.PlayerState

class PlayerInteractionTest {
    private val sceneDispatcher = java.util.concurrent.Executor(java.awt.EventQueue::invokeLater).asCoroutineDispatcher()

    @Test
    fun lyricLookupKeepsTheLastSimultaneousLineWhenSeeking() {
        val cues = listOf(100L, 300L, 300L, 500L).mapIndexed { index, start ->
            LyricCue(index, LyricLine(start, null, "line", emptyList(), null))
        }
        for (time in listOf(999L, 500L, 499L, 300L, 299L, 100L, -1L)) {
            assertEquals(cues.indexOfLast { it.line.startMs <= time }, cues.cueAt(time) { it.line.startMs })
        }
    }

    @Test
    fun fmSpectrumAttacksAndReleasesAtFixedFrequencyPositions() {
        val bands = ByteArray(64).apply { this[4] = 255.toByte(); this[59] = 210.toByte() }
        for (count in listOf(8, 16)) {
            val bass = 4 * count / 64
            val treble = 59 * count / 64
            val hit = SpectrumBars(count).advance(bands, .032f)
            assertTrue(hit.heights[bass] > .8f && hit.heights[treble] > .5f)
            var fading = hit.advance(null, .032f)
            assertTrue(fading.heights[bass] in 0f..hit.heights[bass])
            assertTrue(fading.peaks[bass] > fading.heights[bass])
            repeat(40) {
                assertTrue(fading.heights.indices.all { it == bass || it == treble || fading.heights[it] == 0f })
                fading = fading.advance(null, .032f)
            }
            assertTrue(fading.peaks.all { it == 0f })
        }
    }

    @Test
    fun fmSpectrumDrawsBassAtTheCenterAndTrebleAtBothEdges() {
        for (count in listOf(8, 16)) {
            val width = count * 20
            for (bin in listOf(0, 63)) {
                val bands = ByteArray(64).apply { this[bin] = 255.toByte() }
                val frame = SpectrumBars(count).advance(bands, .032f)
                val bitmap = ImageBitmap(width, 40)
                CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(width.toFloat(), 40f)) {
                    drawFmSpectrum(frame, Color.White, compact = count == 8)
                }
                val pixels = bitmap.toPixelMap()
                val lit = (5 until width step 10).filter { x -> pixels[x, 20].alpha > .5f }
                val expected = if (bin == 0) listOf(width / 2 - 5, width / 2 + 5) else listOf(5, width - 5)
                assertEquals(expected, lit)
            }
        }
    }

    @Test
    fun timestampOnlyLyricsMergeIntoMusicalPauses() {
        fun line(ms: Long, text: String, translation: String? = null) = LyricLine(ms, null, text, emptyList(), translation)
        val raw = listOf(line(0, " "), line(1300, "\u200b"), line(6000, "A"), line(6100, ""),
            line(7000, "B"), line(7000, ""), line(8500, "\u2800"), line(15000, "C"), line(17000, "", "译文"), line(18000, ""))
        val cues = lyricCues(raw, 24000, translations = true, romanization = true)
        assertEquals(listOf(0, 2, 4, 6, 7, 8, 9), cues.map { it.sourceIndex })
        assertEquals(listOf("前奏", "间奏", "尾奏"), cues.mapNotNull { it.gap })
        assertEquals(listOf(6000L, 6500L, 6000L), cues.filter { it.gap != null }.map { it.line.durationMs })
        assertFalse(lyricCues(raw, 24000, false, false).any { it.sourceIndex == 8 })
        assertTrue(lyricCues(listOf(line(0, ""), line(5000, "")), 10000, true, true).isEmpty())
    }

    @Test
    fun lyricsMoveIntoFocusAndHighlightAllThreeTexts() = runBlocking(sceneDispatcher) {
        val lines = List(5) { i -> LyricLine(i * 3000L, null, "Original $i", emptyList(), "翻译 $i", "romaji $i") }
        val s = PlayerState(repository = object : IeyRepository by LocalIeyRepository {
            override suspend fun lyrics(id: ULong) = LyricDocument(lines)
        })
        s.loadDaily()
        s.loadLyrics(s.track!!.id)
        s.lyricTranslations = true
        s.lyricRomanization = true
        s.syncPlayback(0, false)
        // Compose posts deferred semantics updates to the desktop event thread.
        // Keep rendering and reading bounds on that same thread.
        val view = ImageComposeScene(500, 540, coroutineContext = sceneDispatcher) {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme(primary = Color.Red, onSurface = Color.White)) {
                Lyrics(s, compact = false)
            }
        }
        var time = 0L
        suspend fun frames(count: Int) = repeat(count) {
            kotlinx.coroutines.yield()
            time += 16_666_667
            view.render(time).close()
        }
        fun bounds(value: String) = view.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }.first {
            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == value }
        }.boundsInRoot
        try {
            frames(60)
            val before = bounds("Original 1").top
            s.syncPlayback(3000, false)
            frames(6)
            val between = bounds("Original 1").top
            frames(90)
            val settled = bounds("Original 1").top
            assertTrue(settled + 1 < between && between < before - 1, "$before, $between, $settled")
            val image = view.render(time).use { frame ->
                frame.encodeToData()!!.use { javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(it.bytes)) }
            }
            for (label in listOf("Original 1", "翻译 1", "romaji 1")) {
                val b = bounds(label)
                val tinted = (b.top.toInt() until b.bottom.toInt()).any { y ->
                    (b.left.toInt() until b.right.toInt()).any { x ->
                        val rgb = image.getRGB(x, y)
                        ((rgb ushr 16) and 255) > 180 && ((rgb ushr 8) and 255) < 70
                    }
                }
                assertTrue(tinted, label)
            }
        } finally { view.close() }
    }

    @Test
    fun wordHighlightAdvancesWithinAWrappedWordAndRewindsExactlyWhilePaused() {
        val s = PlayerState()
        val content = "海岸线跨过一行 بحار"
        val line = LyricLine(1000, 2000, content, listOf(WordTiming(1000, 2000, content)), null)
        s.syncPlayback(1000, false)
        val scene = ImageComposeScene(170, 220, coroutineContext = Dispatchers.Unconfined) {
            TimedLyricText(s, line, TextStyle(fontSize = 22.sp), Color.White, Color.Red, Modifier.width(115.dp))
        }
        var nanos = 0L
        fun coloredAt(time: Long): Int {
            s.syncPlayback(time, false)
            repeat(3) { nanos += 16_666_667L; scene.render(nanos).close() }
            val image = scene.render(nanos).use { frame ->
                frame.encodeToData()!!.use { javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(it.bytes)) }
            }
            var count = 0
            for (y in 0 until image.height) for (x in 0 until image.width) {
                val color = image.getRGB(x, y)
                if ((color ushr 16 and 255) > 150 && (color ushr 8 and 255) < 70 && (color and 255) < 70) count++
            }
            return count
        }
        AutoCloseable { scene.close() }.use {
            val counts = listOf(1000L, 1500L, 2000L, 2500L, 3000L).map(::coloredAt)
            assertEquals(0, counts.first())
            assertTrue(counts.zipWithNext().all { (a, b) -> b > a }, counts.toString())
            assertEquals(counts[1], coloredAt(1500))
            s.reduced = true
            assertEquals(counts.last(), coloredAt(1500))
        }
    }

    @Test
    fun changingLyricSettingsDoesNotRecomposeMotionReaders() {
        val player = PlayerState()
        val observed = mutableListOf<Boolean>()
        val scene = ImageComposeScene(100, 100, coroutineContext = Dispatchers.Unconfined) {
            val reduced = player.reduced
            androidx.compose.runtime.SideEffect { observed.add(reduced) }
        }
        try {
            scene.render(0L).close()
            val initial = observed.toList()
            assertTrue(initial.isNotEmpty())
            player.lyricBlur = !player.lyricBlur
            scene.render(16_666_667L).close()
            assertEquals(initial, observed)
            player.reduced = !player.reduced
            scene.render(33_333_334L).close()
            assertEquals(player.reduced, observed.last())
        } finally { scene.close() }
    }

    @Test
    @OptIn(InternalComposeTracingApi::class)
    fun playbackMotionRedrawsWithoutRecomposingTheStage() = runBlocking {
        val s = PlayerState()
        val track = LocalIeyRepository.dailySongs().first()
        s.play(track, listOf(track))
        s.syncPlayback(track.durationMs / 2, true)
        val phase = mutableFloatStateOf(0f)
        val motion = TransportMotion(mutableFloatStateOf(1f), phase)
        val dock = PlayerDockLayout(false, 0f)
        val scene = ImageComposeScene(1000, 620, coroutineContext = Dispatchers.Unconfined) {
            IeyTheme(s.appPalette.palette, true) { palette ->
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    NowPlayingStage(s, IeyDensityTokens.at(1000.dp), palette, dock, motion, 0f, {}, {}, 512, maxWidth, maxHeight)
                }
            }
        }
        var calls = 0
        val tracer = object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventEnd() {}
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.startsWith("studio.iey.feature.NowPlayingStage ")) calls++
            }
        }
        AutoCloseable { scene.close() }.use {
            Composer.setTracer(tracer)
            try {
                repeat(8) { scene.render(it * 16_666_667L).close() }
                assertTrue(calls > 0, "确认追踪到了播放器舞台")
                calls = 0
                fun pixels(frame: Int) = scene.render(frame * 16_666_667L).use { image ->
                    image.encodeToData()!!.use { it.bytes }
                }
                val before = pixels(8)
                repeat(24) {
                    phase.floatValue = (it + 1) / 24f
                    if (it % 5 == 0) s.syncPlayback(track.durationMs / 2 + 200L * (it / 5 + 1), true)
                    scene.render((it + 9) * 16_666_667L).close()
                }
                assertFalse(before.contentEquals(pixels(34)), "播放相位应改变按钮或波形的实际画面")
                assertEquals(0, calls, "24 帧稳定播放期间的舞台重组次数")
            } finally {
                Composer.setTracer(null)
            }
        }
    }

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

            val search = nodes().first { "在列表中查找" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            val button = generateSequence(search) { it.parent }.first { SemanticsActions.OnClick in it.config }
            check(button.config[SemanticsActions.OnClick].action!!.invoke())
            var frame = 8L
            fun draw() = scene.render(frame++ * 16_666_667L).close()
            draw()
            fun filter(text: String) {
                val field = nodes().first { SemanticsActions.SetText in it.config }
                check(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
                draw()
            }
            // Replace an in-flight search, then clear it. Neither the old result nor the
            // old scroll position should displace the beginning of the new list.
            filter("曲目 1")
            filter("曲目 2345")
            kotlinx.coroutines.withTimeout(5_000) {
                while (rows() != listOf("track-row-2346")) {
                    kotlinx.coroutines.delay(10)
                    draw()
                }
            }
            filter("")
            repeat(3) { draw() }
            assertTrue("track-row-1" in rows())
        }
    }

    @Test
    fun playbackModesHandleNaturalEndsManualSkipsAndEditedQueues() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(8)
        val s = PlayerState()
        s.play(songs[2], songs, "daily")
        s.syncPlayback(17_555, false)
        s.changePlaybackMode(PlaybackMode.Shuffle)
        assertEquals(17_555L, s.positionMs)
        assertFalse(s.playing)
        assertEquals(songs[2], s.track)
        assertEquals(songs.toSet(), (listOf(s.track) + s.nextInQueue).toSet())
        val shuffled = s.upcoming
        repeat(songs.size) { index ->
            assertEquals(shuffled[index], s.track)
            s.finishTrack()
        }
        s.skip(-1)
        assertEquals(shuffled.last(), s.track)
        val current = s.track!!
        val removed = s.nextInQueue[2]
        s.removeQueuedSong(2)
        val extra = songs.first().copy(id = 82_345u, name = "插播")
        s.queueSong(extra, playNext = true)
        s.changePlaybackMode(PlaybackMode.InOrder)
        val order = songs.filterNot { it == removed }.toMutableList()
        order.add(order.indexOf(current) + 1, extra)
        assertEquals(order, s.upcoming)
        assertEquals(extra, s.nextInQueue.first())
        s.changePlaybackMode(PlaybackMode.RepeatTrack)
        s.syncPlayback(18_000, true)
        s.finishTrack()
        assertEquals(current, s.track)
        assertEquals(0L, s.positionMs)
        s.skip(1)
        assertEquals(extra, s.track)
        s.changePlaybackMode(PlaybackMode.InOrder)
        s.play(order.last(), s.upcoming, "daily")
        s.finishTrack()
        assertFalse(s.playing)
        assertTrue(s.nextInQueue.isEmpty())
        assertEquals(order.last().durationMs, s.positionMs)
        s.togglePlayback()
        assertEquals(order.last(), s.track)
        assertEquals(0L, s.positionMs)
        assertTrue(s.playing)
        s.changePlaybackMode(PlaybackMode.ListLoop)
        s.finishTrack()
        assertEquals(order.first(), s.track)
    }

    @Test
    fun previewQueueReusesTheFirstAvailableOrderEvenWhenResumingMidPlaylist() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(10)
        val ids = songs.map { it.id }
        val repo = object : IeyRepository by LocalIeyRepository, PlaylistSongReader {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int): PlaylistDetail {
                assertEquals(3, offset)
                return PlaylistDetail(PlaylistSummary(id, "分页", songs.size.toLong()), null,
                    songs.size, offset, songs.slice(3..4), trackIds = ids)
            }

            override suspend fun playlistSongs(ids: List<ULong>): List<TrackSummary> {
                assertEquals(songs.drop(5).map { it.id }, ids)
                return songs.drop(5)
            }
        }
        val state = PlayerState(repository = repo)
        state.play(songs.first(), songs.take(3), "playlist/71")
        state.completePreviewQueue(71u)
        assertEquals(songs, state.upcoming)
    }

    @Test
    fun sequentialQueueEditsKeepPlayedSongsAndShuffleRespectsPagedSources() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(10)
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int) = PlaylistDetail(
                PlaylistSummary(id, "分页", songs.size.toLong()), null, songs.size, offset, songs.drop(offset).take(3))
        }
        val s = PlayerState(repository = repo)
        s.play(songs[2], songs.take(5), "playlist/71")
        s.changePlaybackMode(PlaybackMode.Shuffle)
        s.completePreviewQueue(71u)
        assertEquals(songs.toSet(), s.upcoming.toSet())
        s.changePlaybackMode(PlaybackMode.InOrder)
        assertEquals(songs, s.upcoming)
        s.moveQueuedSong(2, 0)
        assertEquals(songs.take(3), s.upcoming.take(3))
        assertEquals(songs[5], s.nextInQueue.first())
        val extra = songs.first().copy(id = 72_302u)
        s.queueSong(extra, playNext = false)
        assertEquals(extra, s.nextInQueue.last())
        s.startShuffled(songs.take(3), "album/9")
        assertEquals(songs.take(3).toSet(), s.upcoming.toSet())
        s.changePlaybackMode(PlaybackMode.ListLoop)
        assertEquals(songs.take(3), s.upcoming)
        s.changePlaybackMode(PlaybackMode.RepeatTrack)
        s.toggleFm()
        val radio = s.track
        s.finishTrack()
        assertNotEquals(radio, s.track)
    }

    @Test
    fun sleepTimerStopsAtTheSongBoundaryBeforeAnyAutomaticQueueAdvance() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(3)
        val s = PlayerState()
        s.play(songs[0], songs)
        val expired = SleepTimer.Deadline(15.minutes)
        s.changeSleepTimer(expired)
        s.changeSleepTimer(null)
        s.expireSleepTimer(expired)
        assertTrue(s.playing)
        for (mode in listOf(PlaybackMode.ListLoop, PlaybackMode.RepeatTrack, PlaybackMode.InOrder)) {
            s.play(songs[0], songs)
            s.changePlaybackMode(mode)
            s.changeSleepTimer(SleepTimer.AfterSong(songs[0].id))
            s.finishTrack()
            assertNull(s.sleepTimer)
            assertFalse(s.playing)
            assertEquals(songs[0], s.track)
            assertEquals(songs[0].durationMs, s.positionMs)
            s.togglePlayback()
            assertEquals(if (mode == PlaybackMode.RepeatTrack) songs[0] else songs[1], s.track)
        }
        s.play(songs[0], songs)
        s.changeSleepTimer(SleepTimer.AfterSong(songs[0].id))
        s.skip(1)
        assertNull(s.sleepTimer)
        s.toggleFm()
        val fm = assertNotNull(s.track)
        s.changeSleepTimer(SleepTimer.AfterSong(fm.id))
        s.finishTrack()
        assertNull(s.pendingFmNext)
        assertFalse(s.playing)
        assertEquals(fm, s.track)
        s.togglePlayback()
        s.finishFmStep()
        assertNotEquals(fm.id, s.track?.id)
    }

    @Test
    fun fmAdvancesIntoAnotherBatchAndReportsOnlyAnExplicitDiscard() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(6)
        var batches = 0
        val feedback = mutableListOf<Pair<ULong, UInt>>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun personalFm() = if (batches++ == 0) songs.take(2) else listOf(songs[0], songs[1], songs[2], songs[2], songs[3])
            override suspend fun discardFmTrack(id: ULong, listenedSeconds: UInt) {
                feedback += id to listenedSeconds
            }
        }
        val s = PlayerState(repository = repo)
        s.toggleFm()
        s.skip(1)
        assertEquals(songs[1], s.track)
        assertTrue(s.nextInQueue.isEmpty())
        s.skip(1)
        s.finishFmStep()
        assertEquals(songs[2], s.track)
        assertEquals(listOf(songs[3]), s.nextInQueue)
        assertTrue(feedback.isEmpty())
        s.syncPlayback(17_250L, true)
        s.advanceFm(discard = true)
        assertEquals(listOf(songs[2].id to 17u), feedback)
        assertEquals(songs[3], s.track)
        assertFalse(songs[2] in s.upcoming)
        s.skip(-1)
        assertEquals(songs[1], s.track)
    }

    @Test
    fun anEndedFmStreamWaitsForNewMusicAndCanRetryAfterGoingOffline() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        var batches = 0
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun personalFm() = when (batches++) {
                0 -> songs.take(1)
                1 -> error("offline")
                else -> songs.take(2)
            }
        }
        val s = PlayerState(repository = repo)
        s.toggleFm()
        s.finishTrack()
        assertFalse(s.playing)
        assertEquals(songs.first().durationMs, s.positionMs)
        s.finishFmStep()
        assertNull(s.pendingFmNext)
        assertTrue(s.notice?.message.orEmpty().contains("失败"))
        s.togglePlayback()
        s.finishFmStep()
        assertEquals(songs[1], s.track)
        assertTrue(s.playing)
    }

    @Test
    fun aConfirmedFmDiscardStaysRemovedWhenAnotherSourceStartsDuringTheWrite() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val sending = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun personalFm() = songs.take(2)
            override suspend fun discardFmTrack(id: ULong, listenedSeconds: UInt) {
                sending.complete(Unit)
                release.await()
            }
        }
        val s = PlayerState(repository = repo)
        s.toggleFm()
        val discard = async { s.advanceFm(discard = true) }
        sending.await()
        s.play(songs.last(), songs, "daily")
        release.complete(Unit)
        discard.await()
        assertEquals(songs.last(), s.track)
        assertEquals(songs[1], s.fmTrack)
        s.toggleFm()
        assertEquals(songs[1], s.track)
        assertFalse(songs.first() in s.upcoming)
    }

    @Test
    fun aFailedFmWriteAndALateBatchDoNotReplaceTheUsersSelection() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(5)
        val fetching = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var requests = 0
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun personalFm(): List<TrackSummary> {
                if (requests++ == 0) return songs.take(1)
                fetching.complete(Unit)
                release.await()
                return songs.drop(1)
            }
            override suspend fun discardFmTrack(id: ULong, listenedSeconds: UInt) = error("offline")
        }
        val s = PlayerState(repository = repo)
        s.toggleFm()
        s.advanceFm(discard = true)
        assertEquals(songs.first(), s.track)
        assertTrue(s.notice?.message.orEmpty().contains("未能"))
        s.skip(1)
        val pending = async { s.finishFmStep() }
        fetching.await()
        s.play(songs.last(), songs, "daily")
        release.complete(Unit)
        pending.await()
        assertEquals(songs.last(), s.track)
        assertEquals("daily", s.queueSource)
        assertFalse(s.fmActive)
        assertNull(s.pendingFmNext)
    }

    @Test
    fun addingNextAndRemovingTracksWhileAPlaylistLoadsPreservesOrderAndPosition() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(10)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val offsets = mutableListOf<Int>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int): PlaylistDetail {
                offsets += offset
                started.complete(Unit)
                release.await()
                return PlaylistDetail(PlaylistSummary(id, "整张歌单", songs.size.toLong(), null), null,
                    songs.size, offset, songs.drop(offset).take(2))
            }
        }
        val s = PlayerState(repository = repo)
        val current = songs[1]
        s.play(current, songs.take(4), "playlist/42")
        s.syncPlayback(29_500, false)
        val pending = async { s.completePreviewQueue(42u) }
        started.await()
        val extra = songs.first().copy(id = 9000u, name = "队尾")
        s.queueSong(songs[8], playNext = true)
        s.queueSong(extra, playNext = false)
        s.removeQueuedSong(s.nextInQueue.indexOf(songs[0]))
        release.complete(Unit)
        pending.await()
        assertEquals(listOf(4, 6, 8), offsets)
        assertEquals(listOf(songs[8]) + songs.subList(2, 8) + songs[9] + extra, s.nextInQueue)
        assertEquals(current, s.track)
        assertFalse(s.playing)
        assertEquals(29_500L, s.positionMs)
        assertNotNull(s.notice?.undo).invoke()
        assertEquals(songs[0], s.upcoming.first())
        assertTrue(songs.all { it in s.upcoming })
        s.queueSong(songs[5], playNext = true)
        assertEquals(songs[5], s.nextInQueue.first())
        assertEquals(s.upcoming.size, s.upcoming.distinctBy { it.id }.size)
        s.skip(1)
        assertEquals(songs[5], s.track)
    }

    @Test
    fun undoRestoresShuffleOrderButCannotEditAnotherSource() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(6)
        val state = PlayerState()
        state.startShuffled(songs, "daily")
        val shuffled = state.upcoming
        state.removeQueuedSong(0)
        assertNotNull(state.notice?.undo).invoke()
        assertEquals(shuffled, state.upcoming)
        state.changePlaybackMode(PlaybackMode.ListLoop)
        assertEquals(songs, state.upcoming)

        state.removeQueuedSong(0)
        val undo = assertNotNull(state.notice?.undo)
        val remaining = state.upcoming
        state.play(remaining.first(), remaining, "recent")
        undo()
        assertEquals(remaining, state.upcoming)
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
        fun settle() = repeat(40) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            scene.render(nanos).close()
            nanos += 16_666_667
        }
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
            assertFalse(hasText("回到当前歌词"))
            s.syncPlayback(23_000L, true)
            settle()
            assertFalse(hasText("译文 22"))
            val deadline = System.nanoTime() + 6_000_000_000L
            while (!hasText("译文 22") && System.nanoTime() < deadline) {
                Thread.sleep(30)
                settle()
            }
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
            override fun setEqualizer(bands: List<Byte>, balance: Byte) = Unit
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
