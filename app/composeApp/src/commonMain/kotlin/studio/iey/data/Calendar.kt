package studio.iey.data

import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

internal fun today() = Clock.System.todayIn(TimeZone.currentSystemDefault())

/** Actual listening on this device. A weekday slot expires when its date changes. */
interface ListeningTimeStore {
    fun seconds(day: LocalDate): Long

    fun save(day: LocalDate, seconds: Long)
}
