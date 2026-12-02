package studio.iey.navigation

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Desktop follows its window lifecycle. On Android the same jobs also serve lock-screen playback. */
internal suspend fun PlayerState.followPlayback(runClock: Boolean = true): Unit = coroutineScope {
    launch {
        snapshotFlow { Triple(history, listenerOwner, history.retry) }.collectLatest { (local, owner, _) ->
            if (owner != null) local.observe(owner) { notice = PlayerNotice(it) }
        }
    }
    launch { snapshotFlow { resumeOwner to rememberPosition }.collectLatest { observePlaybackSession() } }
    launch {
        snapshotFlow { queueSource to playlistQueueVersion }.collectLatest { (source, _) ->
            source?.substringAfter("playlist/", "")?.toULongOrNull()?.let { completePreviewQueue(it) }
        }
    }
    launch {
        snapshotFlow { track?.id to playing }.collectLatest { (_, active) ->
            val song = track ?: return@collectLatest
            if (active) {
                listened(song)
                while (runClock) { delay(1000); countSecond() }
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
        launch { snapshotFlow { account?.id to session.room?.id }.collectLatest { session.follow() } }
    }
    launch {
        snapshotFlow { track?.id?.takeIf { fmActive && upcoming.lastOrNull()?.id == it } }
            .collectLatest { id -> if (id != null) bufferFmTail(id) }
    }
    launch { snapshotFlow { pendingFmNext }.collectLatest { finishFmStep() } }
    if (audio != null) launch { audio.synchronize(this@followPlayback) }
    else {
        launch { snapshotFlow { track?.id }.collectLatest { it?.let { id -> loadStream(id) } } }
        launch {
            snapshotFlow { track?.id to playing }.collectLatest { (id, active) ->
                if (id != null && active && runClock) while (true) { delay(1000); tick() }
            }
        }
    }
}
