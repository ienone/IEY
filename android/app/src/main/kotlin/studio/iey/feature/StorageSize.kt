package studio.iey.feature

import kotlin.math.roundToLong

internal const val Megabyte = 1_000_000L

private val decimalUnits = listOf("B", "kB", "MB", "GB", "TB")
private val binaryUnits = listOf("B", "KiB", "MiB", "GiB", "TiB")

internal fun storageLabel(bytes: ULong, binary: Boolean = false): String {
    val units = if (binary) binaryUnits else decimalUnits
    val base = if (binary) 1024 else 1000
    var value = bytes.toDouble()
    var unit = 0
    while (value >= base && unit < units.lastIndex) {
        value /= base
        unit++
    }
    val tenths = (value * 10).roundToLong()
    val amount = if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
    return "$amount ${units[unit]}"
}
