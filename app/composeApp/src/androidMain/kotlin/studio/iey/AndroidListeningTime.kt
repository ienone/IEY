package studio.iey

import android.content.SharedPreferences
import kotlinx.datetime.LocalDate
import studio.iey.data.ListeningTimeStore

/** Called on the application looper. Keep the live counter in memory between checkpoints. */
internal class AndroidListeningTime(private val preferences: SharedPreferences) : ListeningTimeStore {
    private var pendingDay: LocalDate? = null
    private var pendingSeconds = 0L

    override fun seconds(day: LocalDate): Long {
        if (pendingDay == day) return pendingSeconds
        val slot = day.dayOfWeek.name
        if (preferences.getString("$slot.date", null) != day.toString()) return 0
        return preferences.getLong("$slot.seconds", 0L)
    }

    override fun save(day: LocalDate, seconds: Long) {
        if (day != pendingDay) flush()
        pendingDay = day
        pendingSeconds = seconds
        if (seconds % 15 == 0L) flush()
    }

    fun flush() {
        val day = pendingDay ?: return
        val slot = day.dayOfWeek.name
        preferences.edit().putString("$slot.date", day.toString()).putLong("$slot.seconds", pendingSeconds).apply()
        pendingDay = null
    }
}
