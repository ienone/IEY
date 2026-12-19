package studio.iey.navigation

import studio.iey.data.*

internal enum class TransportAction { STOP_TIMER, FOLLOW_ROOM, REPLAY, STOP, REFILL_RADIO, NEXT }
internal enum class QualityDecision { SWITCH, UNAVAILABLE, KEEP_FULL, KEEP_QUALITY }
internal data class Completion(val action: TransportAction, val report: ListenReport?)

internal expect fun PlayerState.completion(song: ULong, seconds: UInt): Completion
internal expect fun restartAction(afterSong: Boolean, hasNext: Boolean, radio: Boolean, mode: PlaybackMode): TransportAction
internal expect fun qualityDecision(old: StreamResolution?, next: StreamResolution, requested: Quality, usable: Boolean): QualityDecision
internal expect fun radioBatch(
    batch: List<TrackSummary>, discarded: Set<ULong>, current: ULong? = null,
    played: List<TrackSummary> = emptyList(), fallback: Boolean = false,
): List<TrackSummary>
