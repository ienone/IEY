package studio.iey.data

import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

internal fun today() = Clock.System.todayIn(TimeZone.currentSystemDefault())

internal fun recordedDate(value: String?): LocalDate? =
    value?.let { try { LocalDate.parse(it) } catch (_: IllegalArgumentException) { null } }

/** Actual listening time on this device, keyed by local calendar date. */
interface ListeningTimeStore {
    fun seconds(day: LocalDate): Long

    fun save(day: LocalDate, seconds: Long)

    fun firstRecordedDay(): LocalDate? = null
}
