package studio.iey.navigation

import studio.iey.bindings.Availability as NativeAvailability
import studio.iey.bindings.Command
import studio.iey.bindings.Intent
import studio.iey.bindings.PlaybackMode as NativeMode
import studio.iey.bindings.PlaybackTransport
import studio.iey.bindings.Quality as NativeQuality
import studio.iey.bindings.TrackEnd
import studio.iey.bindings.TransportEvent
import studio.iey.data.*
import studio.iey.navigation.RequestedAudioController.Request
import studio.iey.navigation.RequestedAudioController.Selection

internal enum class TransportAction { STOP_TIMER, FOLLOW_ROOM, REPLAY, STOP, REFILL_RADIO, NEXT }
internal enum class QualityDecision { SWITCH, UNAVAILABLE, KEEP_FULL, KEEP_QUALITY }
internal data class Completion(val action: TransportAction, val report: ListenReport?)

internal fun PlaybackMode.native() = when (this) {
    PlaybackMode.InOrder -> NativeMode.IN_ORDER
    PlaybackMode.RepeatTrack -> NativeMode.REPEAT_TRACK
    PlaybackMode.ListLoop -> NativeMode.LIST_LOOP
    PlaybackMode.Shuffle -> NativeMode.SHUFFLE
}

internal fun PlayerState.completion(song: ULong, seconds: UInt): Completion {
    val timer = sleepTimer
    val result = studio.iey.bindings.finishTrack(TrackEnd(
        song, account?.id, seconds, syncListens, stream?.trialRange != null, queueSource,
        (timer as? SleepTimer.AfterSong)?.id, (timer as? SleepTimer.Deadline)?.remaining()?.inWholeNanoseconds,
        together?.multi != null, fmActive, playbackMode.native(), nextInQueue.isNotEmpty(),
    ))
    return Completion(TransportAction.valueOf(result.action.name),
        result.report?.let { ListenReport(it.owner, it.song, it.source, it.seconds) })
}

internal fun restartAction(afterSong: Boolean, hasNext: Boolean, radio: Boolean, mode: PlaybackMode) =
    TransportAction.valueOf(studio.iey.bindings.restart(afterSong, hasNext, radio, mode.native()).name)

private fun Availability.native() = when (this) {
    Availability.TrialOnly -> NativeAvailability.TRIAL_ONLY
    Availability.Playable -> NativeAvailability.PLAYABLE
    Availability.Expired -> NativeAvailability.EXPIRED
    Availability.Unavailable -> NativeAvailability.UNAVAILABLE
}

private fun Quality.native() = NativeQuality.valueOf(name.uppercase())
internal fun qualityDecision(old: StreamResolution?, next: StreamResolution, requested: Quality, usable: Boolean) =
    QualityDecision.valueOf(studio.iey.bindings.changeQuality(old?.availability?.native(), old?.actualQuality?.native(),
        next.availability.native(), next.actualQuality?.native(), requested.native(), usable).name)

internal fun radioBatch(
    batch: List<TrackSummary>, discarded: Set<ULong>, current: ULong? = null,
    played: List<TrackSummary> = emptyList(), fallback: Boolean = false,
) = studio.iey.bindings.radioCandidates(batch.map { it.id }, discarded.toList(), current, played.map { it.id }, fallback)
    .map { batch[it.toInt()] }

// A preview can be an excerpt whose decoder starts at zero, or a range in the full file.
internal fun TrialRange.isExcerpt(durationMs: Long?) = studio.iey.bindings.isExcerpt(startMs, endMs, durationMs)

internal fun createTransport(): TransportCommands = object : TransportCommands {
    private val core = PlaybackTransport()
    private var last: Request? = null

    // Platform media controls and device replacement can publish an external
    // request. Regular commands already have the same state in the core.
    private fun reconcile(current: Request?) {
        if (current === last) return
        core.adopt(current?.let { Intent(it.selection.id, it.play, it.seekMs, it.seekVersion) },
            current?.selection !== last?.selection)
        last = current
    }

    private fun project(event: TransportEvent, initial: StreamResolution? = null): Request {
        val intent = checkNotNull(event.intent)
        val selection = last?.selection?.takeIf { it.token == event.selection && it.id == intent.song }
            ?: Selection(intent.song, initial, event.selection)
        return Request(selection, intent.playing, intent.seekMs, intent.seekVersion,
            if (event.advanceClock) kotlin.time.TimeSource.Monotonic.markNow() else null).also { last = it }
    }

    override fun send(current: Request?, command: AudioCommand, id: ULong, seek: Long?, roomPlaying: Boolean): Request {
        reconcile(current)
        return project(core.send(Command.valueOf(command.name), id, seek, roomPlaying))
    }

    override fun switchStream(current: Request?, previous: Request?, stream: StreamResolution,
                              position: Long, playing: Boolean): Request? {
        reconcile(current)
        val event = if (current == null) core.adopt(Intent(stream.songId, playing, position, 0), true)
            else core.switchStream(current.selection.token, previous?.seekVersion ?: 0L, position) ?: return null
        return project(event, stream)
    }

    override fun stop() {
        core.stop()
        last = null
    }
}
