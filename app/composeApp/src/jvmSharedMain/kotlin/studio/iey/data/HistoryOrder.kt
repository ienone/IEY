package studio.iey.data

internal actual fun orderHistory(rows: List<RecentPlay>): Pair<List<RecentPlay>, List<RecentPlay>> {
    val order = studio.iey.bindings.recentOrder(rows.map { it.track.id }, rows.map { it.playedAtMs ?: Long.MIN_VALUE })
    return order.current.map { rows[it.toInt()] } to order.archived.map { rows[it.toInt()] }
}
