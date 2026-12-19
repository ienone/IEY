package studio.iey.navigation

import studio.iey.data.*

internal enum class TransportAction { STOP_TIMER, FOLLOW_ROOM, REPLAY, STOP, REFILL_RADIO, NEXT }
internal enum class QualityDecision { SWITCH, UNAVAILABLE, KEEP_FULL, KEEP_QUALITY }
internal data class Completion(val action: TransportAction, val report: ListenReport?)
