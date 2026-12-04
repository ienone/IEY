package studio.iey.navigation

import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal sealed interface SleepTimer {
    data class AfterSong(val id: ULong) : SleepTimer

    data class Deadline(val end: TimeMark) : SleepTimer {
        constructor(duration: Duration) : this(TimeSource.Monotonic.markNow() + duration)
        fun remaining(): Duration = -end.elapsedNow()
    }
}
