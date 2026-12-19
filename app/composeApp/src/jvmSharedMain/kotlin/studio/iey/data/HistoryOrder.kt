package studio.iey.data

import studio.iey.bindings.Journal
import studio.iey.bindings.ListeningJournal
import studio.iey.bindings.LocalArtist
import studio.iey.bindings.LocalSong
import studio.iey.bindings.PlayEvent
import studio.iey.bindings.PlayStats as NativeStats

internal fun TrackSummary.nativeSong() = LocalSong(id, name, artists, album, durationMs, coverUrl,
    artistRefs.map { LocalArtist(it.id, it.name) }, albumId)
internal fun LocalSong.track() = TrackSummary(id, name, artists, album, durationMs, coverUrl,
    artistRefs.map { ArtistRef(it.id, it.name) }, albumId)

internal fun LocalPlayHistory.journal() = Journal(enabled, plays.map {
    PlayEvent(it.track.nativeSong(), it.playedAtMs, it.firstLocalPlayMs, it.localPlays, it.heardSeconds)
}, older.mapValues { (_, s) -> NativeStats(s.firstLocalPlayMs, s.localPlays, s.heardSeconds) })

internal fun Journal.history() = LocalPlayHistory(enabled, plays.map {
    RecentPlay(it.track.track(), it.playedAtMs, it.firstLocalPlayMs, it.localPlays, it.heardSeconds)
}, older.mapValues { (_, s) -> SongStats(s.firstLocalPlayMs, s.localPlays, s.heardSeconds) })

internal actual fun createJournal(): HistoryJournal = object : HistoryJournal {
    private val core = ListeningJournal()
    override fun restore(saved: LocalPlayHistory, merge: Boolean) = core.restore(saved.journal(), merge).history()
    override fun record(snapshot: LocalPlayHistory, song: TrackSummary, at: Long, resumed: Boolean): LocalPlayHistory {
        val change = core.record(song.nativeSong(), at, resumed)
        val rows = snapshot.plays.associateByTo(mutableMapOf()) { it.track.id }
        var archive = snapshot.older
        change.updated?.let {
            rows[song.id] = RecentPlay(it.track.track(), it.playedAtMs, it.firstLocalPlayMs, it.localPlays, it.heardSeconds)
            if (song.id in archive) archive = archive - song.id
        }
        val evicted = change.archivedId
        val stats = change.archived
        if (evicted != null && stats != null) {
            archive = archive + (evicted to SongStats(stats.firstLocalPlayMs, stats.localPlays, stats.heardSeconds))
        }
        return snapshot.copy(plays = change.recent.map(rows::getValue), older = archive)
    }
    override fun credit(song: ULong, seconds: Int) = core.credit(song, seconds)
    override fun enable(on: Boolean) = core.enable(on)
    override fun clear() = core.clear()
}
