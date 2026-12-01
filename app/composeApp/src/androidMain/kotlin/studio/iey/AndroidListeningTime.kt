package studio.iey

import android.content.SharedPreferences
import kotlinx.datetime.LocalDate
import studio.iey.data.ListeningTimeStore
import studio.iey.data.recordedDate

/** Called on the application looper. Keep the live counter in memory between checkpoints. */
internal class AndroidListeningTime(private val preferences: SharedPreferences) : ListeningTimeStore {
    private var pendingDay: LocalDate? = null
    private var pendingSeconds = 0L

    override fun seconds(day: LocalDate): Long {
        if (pendingDay == day) return pendingSeconds
        val saved = preferences.getLong("day.$day", -1L)
        if (saved >= 0) return saved
        val slot = day.dayOfWeek.name
        if (preferences.getString("$slot.date", null) != day.toString()) return 0
        return preferences.getLong("$slot.seconds", 0L)
    }

    override fun save(day: LocalDate, seconds: Long) {
        if (seconds <= 0) return
        if (day != pendingDay) flush()
        pendingDay = day
        pendingSeconds = seconds
        if (seconds % 15 == 0L) flush()
    }

    fun flush() {
        val day = pendingDay ?: return
        val edit = preferences.edit().putLong("day.$day", pendingSeconds)
        val first = recordedDate(preferences.getString("firstDay", null))
        if (first == null || day < first) edit.putString("firstDay", day.toString())
        edit.apply()
        pendingDay = null
    }

    override fun firstRecordedDay(): LocalDate? {
        val old = kotlinx.datetime.DayOfWeek.entries.mapNotNull {
            recordedDate(preferences.getString("${it.name}.date", null))
        }
        return (old + listOfNotNull(recordedDate(preferences.getString("firstDay", null)), pendingDay)).minOrNull()
    }
}
