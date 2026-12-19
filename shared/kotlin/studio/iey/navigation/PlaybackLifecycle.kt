package studio.iey.navigation

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Keep a single playback session alive across desktop windows and Android activities. */
internal suspend fun PlayerState.followPlayback(runClock: Boolean = true): Unit = coroutineScope {
    launch { snapshotFlow { qualityChange }.collectLatest { if (it != null) applyQuality(it) } }
    // The Android player outlives activity recreation. Start the feeds once per
    // session and retain their in-flight work and playlist previews on rotation.
    launch { snapshotFlow { Triple(date, accountGeneration, dailyRetry) }.collectLatest { loadDaily() } }
    launch { snapshotFlow { accountGeneration to playlistsRetry }.collectLatest { loadPlaylists() } }
    for ((feed, load) in libraryRequests) {
        launch { snapshotFlow { feedVersion(feed) }.collectLatest { load() } }
    }
    launch {
        snapshotFlow { Triple(history, listenerOwner, history.retry) }.collectLatest { (local, owner, _) ->
            if (owner != null) local.observe(owner) { notice = PlayerNotice(it) }
        }
    }
    (repository as? studio.iey.data.ListeningServices)?.let { api ->
        launch {
            for (report in reports) {
                if (syncListens && account?.id == report.owner) {
                    request({ api.reportListen(report.owner, report.song, report.source, report.seconds) }, {},
                        { if (account?.id == report.owner) notice = PlayerNotice("听歌记录同步失败") })
                }
            }
        }
    }
    launch { snapshotFlow { resumeOwner to rememberPosition }.collectLatest { observePlaybackSession() } }
    launch {
        snapshotFlow { queueSource to playlistQueueVersion }.collectLatest { (source, _) ->
            source?.substringAfter("playlist/", "")?.toULongOrNull()?.let { completePreviewQueue(it) }
        }
    }
    launch {
        snapshotFlow { Triple(track?.id, playing, history) }.collectLatest { (_, active, local) ->
            val song = track ?: return@collectLatest
            if (active) {
                listened(song)
                // Count actual playback, never a seek. Batch disk writes and flush on
                // pause, song change and account switch (including background audio).
                var seconds = 0
                try {
                    while (runClock) {
                        delay(1000)
                        countSecond()
                        if (!local.value.enabled) seconds = 0
                        else if (++seconds == 30) {
                            local.credit(song.id, seconds)
                            seconds = 0
                        }
                    }
                } finally { local.credit(song.id, seconds) }
            }
        }
    }
    launch {
        snapshotFlow { sleepTimer }.collectLatest { timer ->
            if (timer is SleepTimer.Deadline) {
                delay(timer.remaining())
                expireSleepTimer(timer)
            }
        }
    }
    together?.let { session ->
        launch { snapshotFlow { session.matching }.collectLatest { if (it) session.awaitMatch() } }
        launch { snapshotFlow { account?.id to session.room?.id }.collectLatest { session.follow() } }
    }
    launch {
        snapshotFlow { track?.id?.takeIf { fmActive && upcoming.lastOrNull()?.id == it } }
            .collectLatest { id -> if (id != null) bufferFmTail(id) }
    }
    launch { snapshotFlow { pendingFmNext }.collectLatest { finishFmStep() } }
    if (audio != null) launch {
        launch {
            snapshotFlow {
                val remaining = (track?.durationMs ?: 0L) - positionMs
                if (playing && together?.multi == null && remaining in 1..30_000 && playbackMode != studio.iey.data.PlaybackMode.RepeatTrack &&
                    sleepTimer !is SleepTimer.AfterSong) nextInQueue.firstOrNull()?.id else null
            }.collectLatest { id -> if (id != null) prepareNext(id) }
        }
        audio.synchronize(this@followPlayback)
    }
    else {
        launch { snapshotFlow { track?.id }.collectLatest { it?.let { id -> loadStream(id) } } }
        launch {
            snapshotFlow { track?.id to playing }.collectLatest { (id, active) ->
                if (id != null && active && runClock) while (true) { delay(1000); tick() }
            }
        }
    }
}
