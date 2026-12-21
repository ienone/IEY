package studio.iey.feature

import studio.iey.data.*

// Only the display size may vary. Other query parameters can select different art.
internal val publicCover = Regex("""(https?://)p[0-9]+\.music\.126\.net(/[^?#]+)(\?param=[0-9]+y[0-9]+)?""")

internal fun artworkIdentity(url: String): String =
    publicCover.matchEntire(url)?.let { "netease:" + it.groupValues[2] } ?: url

data class Sleeve(val id: ULong, val url: String?) {
    internal val sampleKey: String get() = if (url.isNullOrBlank()) "missing:$id" else artworkIdentity(url)
}

val TrackSummary.sleeve
    get() = Sleeve(id, coverUrl)
val PlaylistSummary.sleeve
    get() = Sleeve(id, coverUrl)
