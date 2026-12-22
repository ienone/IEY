package studio.iey.navigation

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import studio.iey.data.*
import kotlin.time.Clock
import studio.iey.bindings.remotePosition
import kotlin.time.TimeSource

internal class PairPlayback(s: PlayerState, me: ULong, initial: ListeningRoom) :
    RoomController(s, me, initial) {
    private val outgoing = Channel<RoomCommand>(Channel.UNLIMITED)
    private var applying = false

    fun updateMembers(snapshot: ListeningRoom) {
        room = snapshot
    }

    fun record(action: String, song: ULong, playing: Boolean, position: Long, former: ULong = song) {
        if (song.isDeviceSong) return
        if (!applying && active()) {
            // The receiver can resume inline before trySend returns.
            sync.begin()
            if (outgoing.trySend(RoomCommand(if (former.isDeviceSong) song else former, song, action, playing, position)).isFailure) sync.finish()
        }
    }

    override suspend fun addSongs(unique: List<TrackSummary>, added: (TrackSummary) -> Unit) {
        val now = s.track ?: error("请先播放一首在线歌曲")
        val original = s.upcoming
        check(!now.id.isDeviceSong && original.none { it.id.isDeviceSong }) { "双人房队列仅支持在线歌曲" }
        check(sync.pending() == 0u) { "正在同步播放队列，请稍后再试" }
        val present = original.mapTo(hashSetOf()) { it.id }
        val base = if (present.add(now.id)) listOf(now) + original else original
        val next = base + unique.filter { present.add(it.id) }
        check(next.size <= 1000) { "双人房队列最多支持 1000 首，请减少所选歌曲" }
        val ids = next.map { it.id }
        if (ids != sync.order()) {
            val input = sync.begin()
            try {
                val sequence = sync.sequence(Clock.System.now().toEpochMilliseconds().toULong())
                api.publishQueue(me, roomId, now.id, ids, sequence)
                if (!active()) return
                check(sync.ticket() == input && original === s.upcoming) { "播放队列已变更，请重新确认" }
                if (next.size != original.size) s.adoptRoomQueue(next)
                sync.publish(ids)
            } finally {
                if (active()) sync.finish()
            }
        }
        unique.forEach(added)
    }

    override suspend fun follow(): Unit = coroutineScope {
        launch { publishCommands() }
        pollPlayback()
    }

    private suspend fun publishCommands() {
        for (command in outgoing) {
            if (!active()) break
            try {
                if (sync.pending() > 1u && s.track?.id != command.song) continue
                val outgoingPlan = sync.outgoing(command.song, s.upcoming.map { it.id }, Clock.System.now().toEpochMilliseconds().toULong())
                outgoingPlan.queue?.let { order ->
                    api.publishQueue(me, roomId, command.song, order, outgoingPlan.sequence - 1u)
                    if (!active()) return
                    sync.publish(order)
                }
                // Both GOTO and PLAY can precede the first live decoder
                // sample. The paused UI still holds the old position.
                val opening = command.playing && (command.action == "GOTO" || command.action == "PLAY")
                if (opening && !s.playing) {
                    withTimeoutOrNull(2000L) {
                        snapshotFlow { s.playing || s.track?.id != command.song || s.playbackError != null }.first { it }
                    }
                }
                if (!active()) break
                if (sync.pending() > 1u && s.track?.id != command.song) continue
                val report = if (opening && s.playing && sync.pending() == 1u && s.track?.id == command.song)
                    command.copy(position = s.roomPosition()) else command
                api.reportRoomPlayback(me, roomId, report, outgoingPlan.sequence)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (active()) session.message = "播放操作未同步，请检查网络" }
            finally { if (active()) sync.finish() }
        }
    }

    private suspend fun pollPlayback() {
        var cycle = 0
        while (active()) {
            if (s.track?.id?.isDeviceSong == true) { delay(1000); continue }
            val started = TimeSource.Monotonic.markNow()
            try {
                if (cycle % 5 == 4) {
                    val refreshed = api.room(me)
                    if (!active()) break
                    if (refreshed?.id != roomId) { session.ended(this); break }
                    room = refreshed
                    s.track?.let { api.roomHeartbeat(me, roomId, it.id, s.playing, s.positionMs) }
                }
                val input = sync.ticket()
                val snapshot = api.roomPlayback(me, roomId, s.track?.id ?: 0u, sync.order())
                fun applicable() = active() && sync.applicable(input)
                if (applicable()) {
                    val command = snapshot.playback
                    val incoming = snapshot.order
                    val plan = sync.poll(input, incoming, command?.sender ?: 0uL, command?.sequence ?: 0uL)
                    val changed = plan?.changed == true
                    val applyPlay = command != null && plan?.play == true
                    if (changed || applyPlay) {
                        val known = s.upcoming.associateBy { it.id }.toMutableMap()
                        s.track?.let { known[it.id] = it }
                        val needed = ((if (changed) incoming else emptyList()) + listOfNotNull(command?.song))
                            .distinct().filterNot(known::containsKey)
                        if (needed.isNotEmpty()) known.putAll(api.roomTracks(me, needed).associateBy { it.id })
                        if (applicable()) {
                            if (changed) {
                                s.adoptRoomQueue(incoming.mapNotNull(known::get))
                                sync.publish(incoming)
                            }
                            if (applyPlay) {
                                val song = known[command.song] ?: error("房间歌曲暂不可用")
                                val position = remotePosition(command.sequence, command.position,
                                    roomEpochMillis(), command.playing, song.durationMs)
                                applying = true
                                try { s.applyRoomPlayback(song, command.playing, position) }
                                finally { applying = false }
                            }
                        }
                    }
                    if (command != null && applicable()) sync.acknowledge(input, command.sequence)
                }
                if (active()) session.reconnected()
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (active()) session.reconnecting() }
            cycle++
            // Include request time in the interval. Never burst after a slow response.
            val interval = if (session.visible) 1200L else 2800L
            delay((interval - started.elapsedNow().inWholeMilliseconds).coerceAtLeast(interval / 2))
        }
    }
}
