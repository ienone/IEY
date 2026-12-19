package studio.iey.navigation

import studio.iey.data.*
import studio.iey.bindings.TrackEnd
import studio.iey.bindings.PlaybackMode as NativeMode
import studio.iey.bindings.Availability as NativeAvailability
import studio.iey.bindings.Quality as NativeQuality

private fun PlaybackMode.native() = when (this) {
    PlaybackMode.InOrder -> NativeMode.IN_ORDER
    PlaybackMode.RepeatTrack -> NativeMode.REPEAT_TRACK
    PlaybackMode.ListLoop -> NativeMode.LIST_LOOP
    PlaybackMode.Shuffle -> NativeMode.SHUFFLE
}

internal actual fun PlayerState.completion(song: ULong, seconds: UInt): Completion {
    val timer = sleepTimer
    val result = studio.iey.bindings.finishTrack(TrackEnd(
        song, account?.id, seconds, syncListens, stream?.trialRange != null, queueSource,
        (timer as? SleepTimer.AfterSong)?.id, (timer as? SleepTimer.Deadline)?.remaining()?.inWholeNanoseconds,
        together?.multi != null, fmActive, playbackMode.native(), nextInQueue.isNotEmpty(),
    ))
    return Completion(TransportAction.valueOf(result.action.name),
        result.report?.let { ListenReport(it.owner, it.song, it.source, it.seconds) })
}

internal actual fun restartAction(afterSong: Boolean, hasNext: Boolean, radio: Boolean, mode: PlaybackMode) =
    TransportAction.valueOf(studio.iey.bindings.restart(afterSong, hasNext, radio, mode.native()).name)

private fun Availability.native() = when (this) {
    Availability.TrialOnly -> NativeAvailability.TRIAL_ONLY
    Availability.Playable -> NativeAvailability.PLAYABLE
    Availability.Expired -> NativeAvailability.EXPIRED
    Availability.Unavailable -> NativeAvailability.UNAVAILABLE
}

private fun Quality.native() = NativeQuality.valueOf(name.uppercase())
internal actual fun qualityDecision(old: StreamResolution?, next: StreamResolution, requested: Quality, usable: Boolean) =
    QualityDecision.valueOf(studio.iey.bindings.changeQuality(old?.availability?.native(), old?.actualQuality?.native(),
        next.availability.native(), next.actualQuality?.native(), requested.native(), usable).name)

internal actual fun radioBatch(
    batch: List<TrackSummary>, discarded: Set<ULong>, current: ULong?, played: List<TrackSummary>, fallback: Boolean,
) = studio.iey.bindings.radioCandidates(batch.map { it.id }, discarded.toList(), current, played.map { it.id }, fallback)
    .map { batch[it.toInt()] }

internal actual fun TrialRange.isExcerpt(durationMs: Long?) = studio.iey.bindings.isExcerpt(startMs, endMs, durationMs)
