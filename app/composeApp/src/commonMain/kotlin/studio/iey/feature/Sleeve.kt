package studio.iey.feature

import androidx.compose.ui.graphics.Color
import studio.iey.data.*
import studio.iey.theme.AmbientPalette

internal fun artworkIdentity(url: String): String {
    val path = url.substringAfter("://", "")
    if (!neteaseCdn.matches(path.substringBefore('/'))) return url
    return "netease:" + path.substringAfter('/').substringBefore('?')
}

data class Sleeve(val id: ULong, val url: String?) {
    // NetEase rotates CDN hosts for the same image between catalog requests.
    internal val sampleKey: Sleeve
        get() {
            val source = url ?: return this
            val identity = artworkIdentity(source)
            return if (identity == source) this else copy(url = identity)
        }

    internal companion object { val designCount get() = palettes.size }

    val design = (id % palettes.size.toUInt()).toInt()
    internal val printColors get() = palettes[design]
    val palette get() = demoSeeds[design]
}

private val neteaseCdn = Regex("""p[0-9]+\.music\.126\.net""")

val TrackSummary.sleeve
    get() = Sleeve(id, coverUrl)
val PlaylistSummary.sleeve
    get() = Sleeve(id, coverUrl)

private fun colors(vararg values: Long) =
    values.map { Color(it or 0xff000000) }

private val palettes =
    listOf(
        colors(0xf09b69, 0xa84b64, 0x625386, 0x254755),
        colors(0x80d9d3, 0x117887, 0x214789, 0x1b2546),
        colors(0xffada1, 0xc6365b, 0xffcf69, 0x653854),
        colors(0xbed398, 0x507c60, 0x244f4c, 0x182f3d),
        colors(0xd2bcff, 0x716fae, 0x354473, 0x28243e),
        colors(0xfaedb1, 0xd09846, 0xac5948, 0x503d56),
        colors(0xffd78f, 0x9a5838, 0x416c77, 0x262f49),
        colors(0xccdeb4, 0x659a8e, 0x326178, 0x2e425a),
        colors(0xfcd0ae, 0xbf765d, 0xc29388, 0x604c63),
        colors(0xadcfe2, 0x6c86a0, 0x475b78, 0x273749),
        colors(0xefd4a2, 0xa88464, 0x8f5061, 0x382f47),
        colors(0xc3b6db, 0x876776, 0x757f98, 0x403e59),
    )

private val demoSeeds = palettes.map { AmbientPalette(it[0], it[1], it[2]) }
