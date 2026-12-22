package studio.iey.navigation

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import studio.iey.data.*
import studio.iey.bindings.Multi
import studio.iey.bindings.MultiReply
import studio.iey.bindings.MultiSample
import studio.iey.bindings.heartbeat
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

// The normal heartbeat can be 30 seconds apart. Wake at the server's
// track boundary and retry briefly if the next entry isn't published yet.
private class RoomHeartbeat {
    private var deadline: TimeMark? = null
    private var retries = 0u
    var checkingBoundary = false
        private set

    fun update(end: TimeMark?, newEntry: Boolean) {
        deadline = end
        if (newEntry) {
            retries = 0u
            checkingBoundary = false
        }
    }

    fun nextDelay(interval: Long, awaitingEntry: Boolean): Long {
        val result = heartbeat(interval, deadline?.let { -it.elapsedNow().inWholeMilliseconds }, awaitingEntry, retries)
        retries = result.retries
        checkingBoundary = result.checking
        return result.delayMs
    }
}

internal class MultiPlayback(s: PlayerState, me: ULong, initial: MultiRoom) :
    RoomController(s, me, ListeningRoom(initial.id, initial.users.map { it.name })) {
    var info by mutableStateOf(initial)
        private set
    var waiting by mutableStateOf(emptyList<RoomTrack>())
        private set
    var played by mutableStateOf(emptyList<RoomTrack>())
        private set
    private val refreshQueue = Channel<Unit>(Channel.CONFLATED)
    private data class Vote(val track: RoomTrack, val queue: Boolean)
    private val votes = Channel<Vote>(Channel.BUFFERED)
    private val pendingVotes = mutableStateMapOf<String, Vote>()
    var voteError by mutableStateOf<String?>(null)
        private set
    private val nextRequests = Channel<RoomTrack>(Channel.CONFLATED)

    fun refresh() { refreshQueue.trySend(Unit) }

    override suspend fun follow(): Unit = coroutineScope {
        launch {
            for (vote in votes) launch { submitVote(vote) }
        }
        launch {
            for (entry in nextRequests) {
                if (!active()) break
                if (info.current?.businessId == entry.businessId) {
                    operate(4, entry.song, entry.businessId)
                    if (active()) s.notice = PlayerNotice(session.message ?: "已请求切歌")
                }
            }
        }
        followPlayback()
    }

    fun requestSkip(delta: Int) {
        val entry = info.current
        if (delta == 1 && entry != null && !session.busy) nextRequests.trySend(entry)
        else s.notice = PlayerNotice("请在一起听里点歌或顶歌")
    }

    // Natural completion is not a vote to skip. The server may already
    // have advanced by the time it receives a request from this device.
    fun trackEnded(song: ULong) {
        val entry = info.current?.takeIf { it.song == song }
        if (entry != null) sync.ended(entry.businessId, s.stream?.trialRange != null && info.count == 1)
        refresh()
    }

    fun pauseLocally(pause: Boolean) {
        sync.pause(pause)
        if (!pause) refresh()
    }

    // The service accepts only one song per request.
    override suspend fun addSongs(unique: List<TrackSummary>, added: (TrackSummary) -> Unit) {
        var changed = false
        try {
            for (song in unique) {
                currentCoroutineContext().ensureActive()
                if (!active()) break
                songOperation(1, song.id, "0")
                if (!active()) break
                changed = true
                added(song)
            }
        } finally {
            if (changed && active()) refresh()
        }
    }

    fun voting(entry: RoomTrack) = entry.businessId in pendingVotes

    fun vote(entry: RoomTrack, queue: Boolean) {
        val current = if (queue) waiting.find { it.businessId == entry.businessId } else info.current
        if (current == null || current.businessId != entry.businessId || current.song != entry.song ||
            voting(current) || queue && current.upvoted) return
        voteError = null
        val vote = Vote(current, queue)
        pendingVotes[entry.businessId] = vote
        if (!votes.trySend(vote).isSuccess) pendingVotes.remove(entry.businessId)
    }

    private suspend fun submitVote(vote: Vote) {
        val track = vote.track
        val key = track.businessId
        fun pending() = active() && pendingVotes[key] === vote &&
            (if (vote.queue) waiting.any { it.businessId == key } else info.current?.businessId == key)
        try {
            if (!pending()) return
            songOperation(if (vote.queue) 2 else 3, track.song, key)
            if (!pending()) return
            // Count from the pre-request snapshot. The heartbeat may already
            // include the same vote by the time the operation returns.
            if (vote.queue) {
                val acknowledged = track.copy(upvoted = true, upCount = track.upCount?.plus(1))
                waiting = waiting.map { if (it.businessId == key) it.mergeVotes(acknowledged) else it }
                refresh()
            } else {
                val acknowledged = track.copy(liked = true, likeCount = track.likeCount?.plus(1))
                info = info.copy(current = info.current?.mergeVotes(acknowledged))
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (pending()) {
                val reason = (error as? RoomRejected)?.message ?: if (vote.queue) "顶歌失败，请重试" else "点赞失败，请重试"
                if (session.visible) voteError = reason else s.notice = PlayerNotice(reason)
            }
        } finally {
            if (pendingVotes[key] === vote) pendingVotes.remove(key)
        }
    }

    fun clearVoteError() { voteError = null }

    suspend fun operate(action: Int, song: ULong, entry: String) = session.operation { id ->
        if (!active()) return@operation
        if (action == 7) require(waiting.any { it.businessId == entry && it.song == song && (it.self || it.sender == id) })
        songOperation(action, song, entry)
        refresh()
    }

    private suspend fun songOperation(action: Int, song: ULong, entry: String) {
        session.call(me, Multi.Vote(roomId, entry, song, action.toUByte()))
    }

    private suspend fun roomList(played: Boolean) =
        (session.call(me, Multi.Queue(roomId, played)) as MultiReply.Queue).songs.map { it.toRoomTrack() }

    private var memberRequest = 0L

    private suspend fun refreshMembers() {
        val request = ++memberRequest
        val roster = optional { (session.call(me, Multi.Members(roomId)) as MultiReply.Members).users }
            .orEmpty().map { it.toContact() }
        if (request != memberRequest || !active() || roster.isEmpty()) return
        val account = s.account?.takeIf { it.id == me } ?: return
        val updated = info.participants(account, roster)
        if (updated.size >= session.members.size) session.members = updated
    }

    suspend fun watchMembers() {
        var wait = 3000L
        while (active()) {
            refreshMembers()
            if (!active()) return
            if (session.members.size >= info.count) {
                // A new status or join notification wakes this without polling
                // a complete list. Leaving the page cancels the collector.
                snapshotFlow { session.members.size < info.count }.first { it }
                wait = 3000L
            } else {
                delay(wait)
                wait = (wait * 2).coerceAtMost(12000L)
            }
        }
    }

    private suspend fun followPlayback() = coroutineScope {
        var cycle = 0
        var interval = 0L
        val heartbeat = RoomHeartbeat()
        var lists: Job? = null
        var songInfo: Job? = null
        while (isActive && active()) {
            if (interval > 0) {
                val wait = heartbeat.nextDelay(interval, sync.awaiting() || info.current == null)
                if (withTimeoutOrNull(wait) { refreshQueue.receive() } != null) cycle = 0
                if (!active()) break
            } else interval = 3000L
            try {
                val start = TimeSource.Monotonic.markNow()
                val beat = (session.call(me, Multi.Beat(roomId)) as MultiReply.Beat).data
                if (!active()) break
                interval = (beat.interval.toLong() * 1000L).coerceIn(1500, 30000)
                val elapsed = start.elapsedNow().inWholeMilliseconds
                val live = info
                val version = beat.version ?: live.version
                val currentTrack = beat.playingTrack(live.current)
                val sampled = beat.position?.toLong()
                val time = sampled ?: live.playedMs
                val duration = beat.duration?.toLong()?.takeIf { it > 0 && sampled != null }
                val decision = sync.sample(MultiSample(currentTrack?.businessId, version, time, elapsed, duration, s.roomPosition(),
                    s.stream?.trialRange != null && live.count > 1, s.playing, s.track?.id != currentTrack?.song,
                    beat.force)) ?: continue
                val changed = decision.changed
                heartbeat.update(decision.endAfterMs?.let { start + it.milliseconds }, decision.newEntry)
                info = live.copy(current = currentTrack, playedMs = time, version = version)
                // During short retries only poll playback. Defer member and
                // history requests until a new entry or normal cadence.
                if (heartbeat.checkingBoundary && !decision.checkPreview && !decision.newEntry && !decision.realign) continue
                if (changed) {
                    songInfo?.cancel()
                    if (currentTrack != null) songInfo = launch {
                        val detail = optional {
                            (session.call(me, Multi.Detail(roomId, currentTrack.businessId)) as MultiReply.Detail).data
                        } ?: return@launch
                        if (!active()) return@launch
                        val entry = info.current?.takeIf { it.businessId == currentTrack.businessId } ?: return@launch
                        info = info.copy(current = entry.withVoteInfo(detail))
                    }
                }
                if (currentTrack != null && decision.align) {
                    val track = s.track?.takeIf { it.id == currentTrack.song }
                        ?: api.roomTracks(me, listOf(currentTrack.song)).firstOrNull()
                    if (track != null && active() && !sync.paused()) {
                        val adjusted = time + start.elapsedNow().inWholeMilliseconds - elapsed / 2
                        s.applyRoomPlayback(track, true, adjusted.coerceIn(0L, (track.durationMs - 100).coerceAtLeast(0)))
                        sync.aligned()
                    }
                }
                val preview = currentTrack?.takeIf { decision.checkPreview }
                if (preview != null || cycle % 3 == 0 || interval >= 15000 && session.visible) {
                    val status = session.status(me)
                    val snapshot = status.multiRoom()
                    if (!active()) break
                    if (snapshot != null && snapshot.id == roomId) {
                        // The status response can contain only a preview of the roster.
                        val account = s.account?.takeIf { it.id == me } ?: break
                        val roster = snapshot.participants(account, emptyList())
                        if (snapshot.reportedCount && (roster.size >= snapshot.count || session.members.size > snapshot.count) ||
                            roster.any { person -> session.members.none { it.id == person.id } }) session.members = roster
                        info = info.let { liveRoom ->
                            liveRoom.copy(users = snapshot.users, count = snapshot.count,
                                reportedCount = snapshot.reportedCount, chat = snapshot.chat ?: liveRoom.chat,
                                current = liveRoom.current?.mergeVotes(snapshot.current))
                        }
                        // A preview can finish minutes before the room does.
                        // Only a fresh confirmation of this exact solo entry
                        // may request a skip. Never retry an ambiguous write.
                        if (preview != null && snapshot.current?.businessId == preview.businessId) {
                            if (sync.confirmPreview(preview.businessId) &&
                                snapshot.soloSkip(me, snapshot.current.song == preview.song, sync.paused(), session.busy)) {
                                operate(4, preview.song, preview.businessId)
                                continue
                            }
                        }
                    } else if (status.status in setOf("NOT_IN_ROOM", "RECONNECT_FAILED", "ROOM_CLOSED") ||
                        snapshot != null && snapshot.id != roomId) {
                        session.ended(this@MultiPlayback)
                        break
                    }
                }
                // Slow paginated history must never hold up the playback heartbeat.
                if (cycle == 0 || changed || decision.newVersion || cycle % 5 == 0 && lists?.isActive != true) {
                    lists?.cancel()
                    val fetchMembers = cycle == 0 || session.members.size < info.count
                    lists = launch {
                        val pending = async { optional { roomList(played = false) } }
                        val past = async { optional { roomList(played = true) } }
                        if (fetchMembers) launch { refreshMembers() }
                        val queue = pending.await()
                        val history = past.await()
                        if (active()) {
                            if (queue != null) {
                                val prior = waiting.associateBy { it.businessId }
                                waiting = queue.filterNot { it.businessId == currentTrack?.businessId }
                                    .map { it.mergeVotes(prior[it.businessId]) }
                            }
                            if (history != null) played = history
                        }
                    }
                }
                cycle++
                if (active()) session.reconnected()
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                if (!active()) break
                if (error is RoomRejected && error.code == 488L) {
                    session.ended(this@MultiPlayback)
                    break
                }
                session.reconnecting()
            }
        }
    }
}
