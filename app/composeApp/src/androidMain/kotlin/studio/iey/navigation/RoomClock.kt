package studio.iey.navigation

import android.os.Build
import android.os.SystemClock

// serverSeq uses network epoch time. Read Android's cached network clock only
// for a new peer command. No extra time server query or device clock change.
internal actual fun roomEpochMillis(): Long {
    if (Build.VERSION.SDK_INT >= 33) {
        try {
            return SystemClock.currentNetworkTimeClock().millis()
        } catch (_: java.time.DateTimeException) {
            // No network time sample since boot.
        }
    }
    return System.currentTimeMillis()
}
