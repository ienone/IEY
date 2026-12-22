package studio.iey.data

import android.content.SharedPreferences

internal class PlaybackPreferences(private val preferences: SharedPreferences) {
    var rememberPosition: Boolean
        get() = preferences.getBoolean("rememberPosition", true)
        set(value) = preferences.edit().putBoolean("rememberPosition", value).apply()
    var mode: PlaybackMode
        get() = PlaybackMode.restore(preferences.getString("mode", null))
        set(value) = preferences.edit().putString("mode", value.name).apply()
    var quality: Quality?
        get() = Quality.entries.find { it.name == preferences.getString("quality", null) }
        set(value) = preferences.edit().putString("quality", value?.name).apply()
    var volume: Float
        get() = preferences.getFloat("volume", 1f)
        set(value) = preferences.edit().putFloat("volume", value).apply()
    var muted: Boolean
        get() = preferences.getBoolean("muted", false)
        set(value) = preferences.edit().putBoolean("muted", value).apply()
}
