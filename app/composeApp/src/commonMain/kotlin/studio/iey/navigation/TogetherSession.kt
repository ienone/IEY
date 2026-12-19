package studio.iey.navigation

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import studio.iey.data.*
import kotlin.time.Clock
import kotlinx.serialization.json.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal expect fun roomEpochMillis(): Long

// The normal heartbeat can be 30 seconds apart. Wake at the server's
// track boundary and retry briefly if the next entry isn't published yet.
internal class RoomHeartbeat {
    private var deadline: TimeMark? = null
    private var retry = 0
    private val delays = longArrayOf(250, 400, 500, 600, 750, 900, 1200, 2000, 4000, 8000)

    fun update(end: TimeMark?, newEntry: Boolean) {
        deadline = end
        if (newEntry) retry = 0
    }

    fun nextDelay(interval: Long, awaitingEntry: Boolean): Long {
        val remaining = deadline?.let { -it.elapsedNow().inWholeMilliseconds }
        if (remaining != null && remaining > 0) return minOf(interval, remaining.coerceAtLeast(80L))
        if (!awaitingEntry && remaining == null) return interval
        return minOf(interval, delays.getOrNull(retry++) ?: interval)
    }

    val checkingBoundary get() = retry in 1..7
}

// The aggregate can be a preview, and the paged member endpoint can lag
// behind it. Only use identities confirmed by these endpoints or the signed-in
// participant. In particular, chat history is not proof of membership.
internal fun MultiRoom.participants(me: Listener, roster: List<Correspondent>): List<Correspondent> {
    val self = Correspondent(me.id, me.nickname, me.avatarUrl)
    val preview = (users + self).distinctBy { it.id }
    if (reportedCount && preview.size >= count) return preview
    if (roster.isNotEmpty() && !reportedCount) return (roster + self).distinctBy { it.id }
    val combined = (roster + preview).distinctBy { it.id }
    return if (combined.size <= count) combined else preview
}

internal data class RoomInvitation(val room: String, val inviter: ULong, val multi: Boolean = false) {
    fun url() = if (multi) "https://st.music.163.com/listen-together/multishare/index.html?roomId=$room&inviterUid=$inviter&isFLT=false"
        else "https://st.music.163.com/listen-together/share/index.html?roomId=$room&inviterId=$inviter"
    companion object {
        fun parse(raw: String): RoomInvitation? {
            val match = Regex("""https?://st\.music\.163\.com/listen-together/(share|multishare)/index\.html\?([A-Za-z0-9_%=&.-]+)""")
                .find(raw.take(4096).replace("\\&", "&")) ?: return null
            val multi = match.groupValues[1] == "multishare"
            val query = match.groupValues[2]
            val params = query.split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val room = params["roomId"]?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,160}")) } ?: return null
            val inviter = params[if (multi) "inviterUid" else "inviterId"]?.toULongOrNull()?.takeIf { it != 0uL } ?: return null
            return RoomInvitation(room, inviter, multi)
        }
    }
}

internal class TogetherSession(private val s: PlayerState, private val api: TogetherRepository) {
    var visible: Boolean
        get() = s.pane == ListeningPane.Room
        set(value) {
            if (value) s.showPane(ListeningPane.Room)
            else if (visible) s.closePane()
        }
    var room by mutableStateOf<ListeningRoom?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var pairChat: PairChat? = null
    private val service = s.repository as? CompanionRepository
    val extended get() = service != null
    var invitation by mutableStateOf<RoomInvitation?>(null)
    var multi by mutableStateOf<MultiRoom?>(null)
        private set
    var matching by mutableStateOf(false)
        private set
    var waiting by mutableStateOf(emptyList<RoomTrack>())
    var played by mutableStateOf(emptyList<RoomTrack>())
    var messages by mutableStateOf(emptyList<Letter>())
    var members by mutableStateOf(emptyList<Correspondent>())
    var unread by mutableIntStateOf(0)
    var readingChat = false
    var draft by mutableStateOf("")
    var chatError by mutableStateOf<String?>(null)
    private var chatRoom by mutableStateOf<String?>(null)
    private var chatJob: Job? = null
    private var pairTarget by mutableStateOf<PairTarget?>(null)
    val canChat get() = if (multi != null) chatRoom != null else pairTarget != null
    private val refreshQueue = Channel<Unit>(Channel.CONFLATED)
    private val refreshChat = Channel<Unit>(Channel.CONFLATED)
    private data class Vote(val track: RoomTrack, val queue: Boolean)
    private var votes = Channel<Vote>(Channel.BUFFERED)
    private val pendingVotes = mutableStateMapOf<String, Vote>()
    var voteError by mutableStateOf<String?>(null)
        private set
    private val nextRequests = Channel<Pair<String, RoomTrack>>(Channel.CONFLATED)
    private var locallyPaused = false
    private var realign = false
    private var endedEntry: String? = null
    private var checkSoloPreview = false
    private var historyCursor by mutableStateOf<String?>(null)
    val moreMessages get() = historyCursor != null && messages.size < 500

    fun requestSkip(delta: Int) {
        val active = multi ?: return
        val current = active.current
        if (delta == 1 && current != null && !busy) nextRequests.trySend(active.id to current)
        else s.notice = PlayerNotice("请在一起听里点歌或顶歌")
    }

    // Natural completion is not a vote to skip. The server may already
    // have advanced by the time it receives a request from this device.
    fun trackEnded(song: ULong) {
        val live = multi ?: return
        val entry = live.current?.takeIf { it.song == song }
        if (entry != null && entry.businessId != endedEntry) {
            endedEntry = entry.businessId
            checkSoloPreview = s.stream?.trialRange != null && live.count == 1 && !locallyPaused
        }
        refreshQueue.trySend(Unit)
    }

    fun pauseLocally(pause: Boolean) {
        locallyPaused = pause
        if (!pause) {
            realign = true
            refreshQueue.trySend(Unit)
        }
    }
    private var matchUntil = 0L
    private var owner: ULong? = null
    private var changes = Channel<RoomCommand>(Channel.UNLIMITED)
    private var applying = false
    private var lastSent = 0uL
    private var latestInput = 0L
    private var lastRemote = 0uL
    private var sharedOrder: List<ULong> = emptyList()
    private var pendingCommands = 0

    fun open() {
        if (s.nickname == null) { s.requestLogin(); return }
        message = null
        voteError = null
        visible = true
    }

    fun reset() {
        visible = false
        setRoom(null, null)
        matching = false
        invitation = null
        busy = false
        message = null
    }

    private fun setRoom(id: ULong?, value: ListeningRoom?) {
        if (id != owner || room?.id != value?.id) {
            message = null
            multi = null
            locallyPaused = false
            realign = false
            endedEntry = null
            checkSoloPreview = false
            historyCursor = null
            chatRoom = null
            chatJob?.cancel()
            chatJob = null
            pairTarget = null
            draft = ""
            chatError = null
            messages = emptyList()
            members = emptyList()
            unread = 0
            waiting = emptyList()
            played = emptyList()
            votes.close()
            votes = Channel(Channel.BUFFERED)
            pendingVotes.clear()
            voteError = null
            changes.close()
            changes = Channel(Channel.UNLIMITED)
            lastRemote = 0uL
            latestInput = 0L
            pendingCommands = 0
            sharedOrder = emptyList()
        }
        owner = id
        room = value
    }

    private suspend fun operation(action: suspend (ULong) -> Unit) {
        val id = s.account?.id ?: return
        if (busy) return
        busy = true
        message = null
        try { action(id) }
        catch (cancel: CancellationException) { throw cancel }
        catch (error: RoomRejected) { if (s.account?.id == id) message = error.message }
        catch (error: Exception) { if (s.account?.id == id) message = error.message?.take(120) ?: "请求失败，请重试" }
        finally { if (s.account?.id == id) busy = false }
    }

    suspend fun refresh() = operation { id ->
        if (matching || room != null) return@operation
        val existing = service?.let { optional { call(id, "status").multiRoom() } }
        if (existing != null) attach(id, existing)
        else {
            val result = api.room(id)
            if (s.account?.id == id) setRoom(id, result)
        }
    }

    suspend fun enter(invitation: RoomInvitation?) = operation { id ->
        if (invitation?.multi == true) {
            try {
                joinMulti(id, invitation.room, invitation.inviter)
            } catch (error: RoomRejected) {
                // An invitation can be rejected while creating a room still works.
                if (error.message != "暂时无法使用一起听功能") throw error
                throw RoomRejected("网易云暂未允许加入该房间，请稍后重试")
            }
            return@operation
        }
        // Reconcile any room on another device before creating a new one.
        val existing = api.room(id)
        val joined = existing ?: if (invitation == null) api.createRoom(id) else api.joinRoom(id, invitation.room, invitation.inviter)
        if (s.account?.id != id) return@operation
        setRoom(id, joined)
        if (invitation != null && invitation.room == joined.id) {
            this.invitation = null
        }
        if (existing != null && invitation != null && existing.id != invitation.room)
            message = "请先退出当前房间，再加入邀请。"
        if (existing == null && invitation == null)
            s.track?.let { record("GOTO", it.id, s.playing, s.positionMs) }
    }

    suspend fun leave() = operation { id ->
        val current = room ?: return@operation
        if (multi != null) call(id, "exit") { put("roomId", current.id); put("exitType", "NORMAL_END") }
        else api.leaveRoom(id, current.id)
        if (s.account?.id == id) setRoom(id, null)
    }

    fun record(action: String, song: ULong, playing: Boolean, position: Long, former: ULong = song) {
        if (song.isDeviceSong || multi != null) return
        if (!applying && room != null && s.account?.id == owner) {
            latestInput++
            // The receiver can resume inline before trySend returns.
            pendingCommands++
            if (changes.trySend(RoomCommand(if (former.isDeviceSong) song else former, song, action, playing, position)).isFailure) pendingCommands--
        }
    }

    suspend fun follow(): Unit = coroutineScope {
        val me = owner ?: return@coroutineScope
        val current = room?.id ?: return@coroutineScope
        val outgoing = changes
        if (service != null) chatJob = launch {
            if (multi == null) followPair(me, current) else followChat(me, current)
        }
        if (multi != null) {
            // The room owns each vote, even if its row scrolls away or the picker opens.
            val requests = votes
            launch {
                for (vote in requests) launch { submitVote(me, current, vote) }
            }
            launch {
                for ((id, entry) in nextRequests) {
                    if (multi?.id == id && multi?.current?.businessId == entry.businessId) {
                        operate(4, entry.song, entry.businessId)
                        if (multi?.id == id) s.notice = PlayerNotice(message ?: "已请求切歌")
                    }
                }
            }
            followMulti(me, current)
            return@coroutineScope
        }
        fun active() = s.account?.id == me && room?.id == current && changes === outgoing
        launch {
            for (command in outgoing) {
                if (!active()) break
                try {
                    if (pendingCommands > 1 && s.track?.id != command.song) continue
                    lastSent = maxOf(lastSent + 1u, Clock.System.now().toEpochMilliseconds().toULong())
                    val order = (s.upcoming.filterNot { it.id.isDeviceSong }.take(1000).map { it.id }).let { ids ->
                        if (command.song in ids) ids else (ids.take(999) + command.song)
                    }
                    if (order != sharedOrder) {
                        api.publishQueue(me, current, command.song, order, lastSent++)
                        if (!active()) break
                        sharedOrder = order
                    }
                    // Both GOTO and PLAY can precede the first live decoder
                    // sample. The paused UI still holds the old position.
                    val opening = command.playing && (command.action == "GOTO" || command.action == "PLAY") &&
                        s.audio is RequestedAudioController
                    if (opening && !s.playing) {
                        withTimeoutOrNull(2000L) {
                            snapshotFlow { s.playing || s.track?.id != command.song || s.playbackError != null }.first { it }
                        }
                    }
                    if (!active()) break
                    if (pendingCommands > 1 && s.track?.id != command.song) continue
                    val report = if (opening && s.playing && pendingCommands == 1 && s.track?.id == command.song)
                        command.copy(position = s.roomPosition()) else command
                    api.reportRoomPlayback(me, current, report, lastSent)
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { if (active()) message = "播放操作未同步，请检查网络" }
                finally { if (active()) pendingCommands-- }
            }
        }
        var cycle = 0
        while (active()) {
            if (s.track?.id?.isDeviceSong == true) { delay(1000); continue }
            val started = TimeSource.Monotonic.markNow()
            try {
                if (cycle % 5 == 4) {
                    val refreshed = api.room(me)
                    if (!active()) break
                    if (refreshed?.id != current) { setRoom(me, null); s.notice = PlayerNotice("一起听房间已结束"); break }
                    room = refreshed
                    s.track?.let { api.roomHeartbeat(me, current, it.id, s.playing, s.positionMs) }
                }
                val input = latestInput
                val snapshot = api.roomPlayback(me, current, s.track?.id ?: 0u, sharedOrder)
                fun applicable() = active() && input == latestInput && pendingCommands == 0
                if (applicable()) {
                    val command = snapshot.playback
                    val incoming = snapshot.order
                    val changed = incoming.isNotEmpty() && incoming != sharedOrder
                    val applyPlay = command != null && command.sequence > lastRemote &&
                        (command.sender != me || lastRemote == 0uL && latestInput == 0L)
                    if (changed || applyPlay) {
                        val known = s.upcoming.associateBy { it.id }.toMutableMap()
                        s.track?.let { known[it.id] = it }
                        val needed = ((if (changed) incoming else emptyList()) + listOfNotNull(command?.song))
                            .distinct().filterNot(known::containsKey)
                        if (needed.isNotEmpty()) known.putAll(api.roomTracks(me, needed).associateBy { it.id })
                        if (applicable()) {
                            if (changed) {
                                s.adoptRoomQueue(incoming.mapNotNull(known::get))
                                sharedOrder = incoming
                            }
                            if (applyPlay) {
                                val song = known[command.song] ?: error("房间歌曲暂不可用")
                                val elapsed = if (command.playing) (roomEpochMillis() - command.sequence.toLong())
                                    .coerceIn(0, song.durationMs) else 0
                                applying = true
                                try { s.applyRoomPlayback(song, command.playing, (command.position + elapsed).coerceIn(0, song.durationMs)) }
                                finally { applying = false }
                            }
                        }
                    }
                    if (command != null && applicable()) lastRemote = maxOf(lastRemote, command.sequence)
                }
                if (message == "正在重新连接房间") message = null
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (active()) message = "正在重新连接房间" }
            cycle++
            // Include request time in the interval. Never burst after a slow response.
            val interval = if (visible) 1200L else 2800L
            delay((interval - started.elapsedNow().inWholeMilliseconds).coerceAtLeast(interval / 2))
        }
    }
    private suspend fun call(id: ULong, action: String, params: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        check(id == s.account?.id)
        val response = checkNotNull(service).roomRequest(id, action, buildJsonObject(params))
        currentCoroutineContext().ensureActive()
        check(id == s.account?.id)
        return response
    }

    private fun attach(id: ULong, snapshot: MultiRoom) {
        if (id != s.account?.id) return
        setRoom(id, ListeningRoom(snapshot.id, snapshot.users.map { it.name }))
        multi = snapshot
        members = snapshot.participants(checkNotNull(s.account), emptyList())
        chatRoom = snapshot.chat ?: chatRoom
        matching = false
        invitation = null
    }

    private suspend fun joinMulti(id: ULong, roomId: String, inviter: ULong) {
        val response = call(id, "join") {
            put("roomId", roomId)
            put("inviterUid", inviter.toString())
            put("agree", true)
        }
        val joined = response.multiRoom()?.takeIf { it.id == roomId } ?: error("未能确认加入的房间")
        attach(id, joined)
    }

    val currentSongId get() = s.track?.id?.takeIf { it != 0uL && !it.isDeviceSong }

    private fun lobbySong(): ULong {
        check(room == null && !matching) { "已在房间或匹配中" }
        return checkNotNull(currentSongId) { "请先播放一首在线歌曲" }
    }

    suspend fun createMulti(public: Boolean) = operation { id ->
        val song = lobbySong()
        val response = call(id, "create") {
            put("songId", song.toString())
            put("type", if (public) 2 else 1)
            put("inviteUids", "[]")
            put("groupIds", "[]")
        }
        attach(id, response.multiRoom() ?: error("未收到房间信息，请重新打开一起听"))
    }

    suspend fun match() = operation { id ->
        val song = lobbySong()
        val response = call(id, "match") { put("songId", song.toString()) }
        response.multiRoom()?.let { attach(id, it); return@operation }
        val wait = response.text("maxWaitTimeMills")?.toLongOrNull() ?: 60000
        matchUntil = Clock.System.now().toEpochMilliseconds() + wait.coerceIn(5000, 120000)
        matching = true
    }

    suspend fun cancelMatch() = operation { id ->
        call(id, "cancel")
        matching = false
    }

    suspend fun awaitMatch() {
        val id = s.account?.id ?: return
        while (matching && id == s.account?.id) {
            delay(2000)
            if (busy) continue
            val result = optional { call(id, "status") }
            if (!matching || busy) continue
            val snapshot = result?.multiRoom()
            if (snapshot != null) {
                if (result.text("status") == "RECONNECT_SUCCESS") attach(id, snapshot)
                else operation { joinMulti(id, snapshot.id, 0u) }
            }
            if (matching && Clock.System.now().toEpochMilliseconds() > matchUntil) {
                matching = false
                optional { call(id, "cancel") }
                message = "这次没匹配到听友，换首歌再试试"
            }
        }
    }

    suspend fun recommend(song: TrackSummary) {
        if (song.id.isDeviceSong || multi == null || busy) return
        addSongs(listOf(song)) {}
        if (!visible || message == null) s.notice = PlayerNotice(message ?: "已加入房间队列")
    }

    // One submit owns the room until it finishes. Confirm each song separately:
    // the multiplayer service accepts only one song per operation.
    suspend fun addSongs(songs: List<TrackSummary>, added: (TrackSummary) -> Unit) = operation { me ->
        val current = room?.id ?: return@operation
        val channel = changes
        fun active() = room?.id == current && channel === changes && s.account?.id == me
        val unique = songs.distinctBy { it.id }
        require(unique.isNotEmpty() && unique.none { it.id == 0uL || it.id.isDeviceSong }) { "只能添加在线歌曲" }
        if (multi == null) {
            val now = s.track ?: error("请先播放一首在线歌曲")
            val original = s.upcoming
            check(!now.id.isDeviceSong && original.none { it.id.isDeviceSong }) { "双人房队列仅支持在线歌曲" }
            check(pendingCommands == 0) { "正在同步播放队列，请稍后再试" }
            val present = original.mapTo(hashSetOf()) { it.id }
            val base = if (present.add(now.id)) listOf(now) + original else original
            val next = base + unique.filter { present.add(it.id) }
            check(next.size <= 1000) { "双人房队列最多支持 1000 首，请减少所选歌曲" }
            val ids = next.map { it.id }
            if (ids != sharedOrder) {
                val input = ++latestInput
                pendingCommands++
                try {
                    lastSent = maxOf(lastSent + 1u, Clock.System.now().toEpochMilliseconds().toULong())
                    api.publishQueue(me, current, now.id, ids, lastSent)
                    if (!active()) return@operation
                    check(latestInput == input && original === s.upcoming) { "播放队列已变更，请重新确认" }
                    if (next.size != original.size) s.adoptRoomQueue(next)
                    sharedOrder = ids
                } finally {
                    if (active()) pendingCommands--
                }
            }
            unique.forEach(added)
            return@operation
        }
        var changed = false
        try {
            for (song in unique) {
                currentCoroutineContext().ensureActive()
                if (!active()) break
                songOperation(me, current, 1, song.id, "0")
                if (!active()) break
                changed = true
                added(song)
            }
        } finally {
            if (changed && active()) refreshQueue.trySend(Unit)
        }
    }

    fun voting(entry: RoomTrack) = entry.businessId in pendingVotes

    fun vote(entry: RoomTrack, queue: Boolean) {
        val current = if (queue) waiting.find { it.businessId == entry.businessId } else multi?.current
        if (current == null || current.businessId != entry.businessId || current.song != entry.song ||
            voting(current) || queue && current.upvoted) return
        voteError = null
        val vote = Vote(current, queue)
        pendingVotes[entry.businessId] = vote
        if (!votes.trySend(vote).isSuccess) pendingVotes.remove(entry.businessId)
    }

    private suspend fun submitVote(me: ULong, roomId: String, vote: Vote) {
        val track = vote.track
        val key = track.businessId
        fun active() = pendingVotes[key] === vote && multi?.id == roomId &&
            (if (vote.queue) waiting.any { it.businessId == key } else multi?.current?.businessId == key)
        try {
            if (!active()) return
            songOperation(me, roomId, if (vote.queue) 2 else 3, track.song, key)
            if (!active()) return
            // Count from the pre-request snapshot. The heartbeat may already
            // include the same vote by the time the operation returns.
            if (vote.queue) {
                val acknowledged = track.copy(upvoted = true, upCount = track.upCount?.plus(1))
                waiting = waiting.map { if (it.businessId == key) it.mergeVotes(acknowledged) else it }
                refreshQueue.trySend(Unit)
            } else {
                val acknowledged = track.copy(liked = true, likeCount = track.likeCount?.plus(1))
                multi = multi?.let { it.copy(current = it.current?.mergeVotes(acknowledged)) }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (active()) {
                val reason = (error as? RoomRejected)?.message ?: if (vote.queue) "顶歌失败，请重试" else "点赞失败，请重试"
                if (visible) voteError = reason else s.notice = PlayerNotice(reason)
            }
        } finally {
            if (pendingVotes[key] === vote) pendingVotes.remove(key)
        }
    }

    fun clearVoteError() { voteError = null }

    suspend fun operate(action: Int, song: ULong, entry: String) = operation { id ->
        val live = multi ?: return@operation
        if (action == 7) require(waiting.any { it.businessId == entry && it.song == song && (it.self || it.sender == id) })
        songOperation(id, live.id, action, song, entry)
        refreshQueue.trySend(Unit)
    }

    private suspend fun songOperation(id: ULong, current: String, action: Int, song: ULong, entry: String) {
        call(id, "operate") {
            put("roomId", current)
            put("songId", song.toString())
            put("bizId", entry)
            put("operate", action)
        }
    }

    private suspend fun roomList(me: ULong, current: String, kind: String): List<RoomTrack> {
        val songs = mutableListOf<RoomTrack>()
        var cursor = ""
        val visited = hashSetOf<String>()
        while (visited.add(cursor) && songs.size < 1000) {
            val data = call(me, kind) {
                put("roomId", current)
                if (kind == "played") put("sort", 2)
                put("page", buildJsonObject { put("size", 50); put("cursor", cursor) }.toString())
            }
            songs += data.rows("songLists").mapNotNull { it.roomTrack() }
            val page = data.obj("page")
            if (page.text("more") != "true") break
            cursor = page.text("cursor") ?: break
        }
        return songs.distinctBy { it.businessId }
    }

    private var memberRequest = 0L

    suspend fun refreshMembers() {
        val me = owner ?: return
        val current = multi?.id ?: return
        val session = changes
        val request = ++memberRequest
        val roster = optional { call(me, "members") { put("roomId", current) } }
            ?.rows("multiLtRoomUserDTOList").orEmpty().filter { it.text("leave") != "true" }
            .mapNotNull { it.contact() }.distinctBy { it.id }
        if (request != memberRequest || changes !== session || multi?.id != current || roster.isEmpty()) return
        val account = s.account?.takeIf { it.id == me } ?: return
        val updated = multi?.participants(account, roster) ?: return
        if (updated.size >= members.size) members = updated
    }

    suspend fun watchMembers() {
        val current = multi?.id ?: return
        val session = changes
        var wait = 3000L
        while (changes === session && multi?.id == current) {
            refreshMembers()
            if (changes !== session || multi?.id != current) return
            if (members.size >= (multi?.count ?: 0)) {
                // A new status or join notification wakes this without polling
                // a complete list. Leaving the page cancels the collector.
                snapshotFlow { members.size < (multi?.count ?: 0) }.first { it }
                wait = 3000L
            } else {
                delay(wait)
                wait = (wait * 2).coerceAtMost(12000L)
            }
        }
    }

    private suspend fun followMulti(me: ULong, current: String) = coroutineScope {
        var lastSong: String? = null
        var lastVersion: String? = null
        var cycle = 0
        var interval = 0L
        val heartbeat = RoomHeartbeat()
        var lists: Job? = null
        var songInfo: Job? = null
        while (isActive && multi?.id == current) {
            if (interval > 0) {
                val wait = heartbeat.nextDelay(interval, endedEntry != null || multi?.current == null)
                if (withTimeoutOrNull(wait) { refreshQueue.receive() } != null) cycle = 0
                if (multi?.id != current) break
            } else interval = 3000L
            try {
                val start = TimeSource.Monotonic.markNow()
                val beat = call(me, "heartbeat") { put("roomId", current) }
                if (multi?.id != current) break
                interval = ((beat.text("heartBeatDuration")?.toLongOrNull() ?: 4) * 1000L).coerceIn(1500, 30000)
                val info = beat.obj("roomPlaySongInfo")
                val elapsed = start.elapsedNow().inWholeMilliseconds
                val live = multi?.takeIf { it.id == current } ?: break
                val version = info.text("version") ?: live.version
                val stale = (version?.toLongOrNull() ?: Long.MAX_VALUE) < (lastVersion?.toLongOrNull() ?: 0L)
                if (stale) continue
                val currentTrack = info.playingTrack(live.current)
                val sampled = info.text("playedTime")?.toLongOrNull()
                val time = sampled ?: live.playedMs
                val changed = lastSong != currentTrack?.businessId
                val newEntry = changed && currentTrack != null && currentTrack.businessId != endedEntry
                if (newEntry) {
                    endedEntry = null
                    checkSoloPreview = false
                }
                // Use the midpoint of the round trip as the sample time.
                // If others can still hear the full song, wait for its real end.
                val duration = info.text("songDuration")?.toLongOrNull()?.takeIf { it > 0 }
                val end = if (duration != null && sampled != null && currentTrack != null &&
                    (currentTrack.businessId != endedEntry || s.stream?.trialRange != null && live.count > 1))
                    start + (duration - time + elapsed / 2 + 80L).milliseconds else null
                heartbeat.update(end, newEntry)
                multi = live.copy(current = currentTrack, playedMs = time, version = version)
                // During short retries only poll playback. Defer member and
                // history requests until a new entry or normal cadence.
                if (heartbeat.checkingBoundary && !checkSoloPreview && !newEntry && !realign) continue
                if (changed) {
                    songInfo?.cancel()
                    if (currentTrack != null) songInfo = launch {
                        val detail = optional {
                            call(me, "songInfo") {
                                put("roomId", current)
                                put("songBizId", currentTrack.businessId)
                            }
                        } ?: return@launch
                        val active = multi?.takeIf { it.id == current } ?: return@launch
                        val entry = active.current?.takeIf { it.businessId == currentTrack.businessId } ?: return@launch
                        multi = active.copy(current = entry.withVoteInfo(detail))
                    }
                }
                val drift = kotlin.math.abs(s.roomPosition() - (time + elapsed / 2))
                if (currentTrack != null && currentTrack.businessId != endedEntry && !locallyPaused &&
                    (realign || changed || s.track?.id != currentTrack.song ||
                        info.text("forceSync") == "true" || s.playing && elapsed < 1000 && drift > 1000)) {
                    val track = s.track?.takeIf { it.id == currentTrack.song }
                        ?: api.roomTracks(me, listOf(currentTrack.song)).firstOrNull()
                    if (track != null && multi?.id == current && !locallyPaused) {
                        val adjusted = time + start.elapsedNow().inWholeMilliseconds - elapsed / 2
                        s.applyRoomPlayback(track, true, adjusted.coerceIn(0L, (track.durationMs - 100).coerceAtLeast(0)))
                        realign = false
                    }
                }
                val preview = currentTrack?.takeIf { checkSoloPreview && it.businessId == endedEntry }
                if (preview != null || cycle % 3 == 0 || interval >= 15000 && visible) {
                    val status = call(me, "status")
                    val snapshot = status.multiRoom()
                    if (multi?.id != current) break
                    if (snapshot != null && snapshot.id == current) {
                        // The status response can contain only a preview of the roster.
                        val account = s.account?.takeIf { it.id == me } ?: break
                        val roster = snapshot.participants(account, emptyList())
                        if (snapshot.reportedCount && (roster.size >= snapshot.count || members.size > snapshot.count) ||
                            roster.any { person -> members.none { it.id == person.id } }) members = roster
                        chatRoom = snapshot.chat ?: chatRoom
                        multi = multi?.let { liveRoom ->
                            liveRoom.copy(users = snapshot.users, count = snapshot.count,
                                reportedCount = snapshot.reportedCount, chat = chatRoom,
                                current = liveRoom.current?.mergeVotes(snapshot.current))
                        }
                        // A preview can finish minutes before the room does.
                        // Only a fresh confirmation of this exact solo entry
                        // may request a skip. Never retry an ambiguous write.
                        if (preview != null && snapshot.current?.businessId == preview.businessId) {
                            checkSoloPreview = false
                            if (snapshot.reportedCount && snapshot.count == 1 && snapshot.users.all { it.id == me } &&
                                snapshot.current.song == preview.song && !locallyPaused && !busy) {
                                operate(4, preview.song, preview.businessId)
                                continue
                            }
                        }
                    } else if (status.text("status") in setOf("NOT_IN_ROOM", "RECONNECT_FAILED", "ROOM_CLOSED") ||
                        snapshot != null && snapshot.id != current) {
                        setRoom(me, null)
                        s.notice = PlayerNotice("一起听房间已结束")
                        break
                    }
                }
                // Slow paginated history must never hold up the playback heartbeat.
                if (cycle == 0 || changed || version != lastVersion || cycle % 5 == 0 && lists?.isActive != true) {
                    lists?.cancel()
                    val fetchMembers = cycle == 0 || members.size < (multi?.count ?: live.count)
                    lists = launch {
                        val pending = async { optional { roomList(me, current, "waiting") } }
                        val past = async { optional { roomList(me, current, "played") } }
                        if (fetchMembers) launch { refreshMembers() }
                        val queue = pending.await()
                        val history = past.await()
                        if (multi?.id == current) {
                            if (queue != null) {
                                val prior = waiting.associateBy { it.businessId }
                                waiting = queue.filterNot { it.businessId == currentTrack?.businessId }
                                    .map { it.mergeVotes(prior[it.businessId]) }
                            }
                            if (history != null) played = history
                        }
                    }
                }
                lastSong = currentTrack?.businessId
                lastVersion = version
                cycle++
                if (message == "正在重新连接房间") message = null
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                if (multi?.id != current) break
                if (error.message?.contains("488") == true) {
                    setRoom(me, null)
                    s.notice = PlayerNotice("一起听房间已结束")
                    break
                }
                message = "正在重新连接房间"
            }
        }
    }

    suspend fun sendChat() = operation { id ->
        val current = room?.id ?: return@operation
        val value = draft.trim()
        check(canChat) { "聊天室尚未就绪" }
        require(value.isNotEmpty() && value.length <= if (multi == null) 20 else 100)
        if (multi == null) {
            val target = checkNotNull(pairTarget)
            val receipt = checkNotNull(pairChat).send(target, value)
            if (target === pairTarget && s.account?.id == id) {
                acceptPair(listOf(receipt), history = false, me = id)
                if (draft.trim() == value) draft = ""
            }
            return@operation
        }
        val chat = checkNotNull(chatRoom)
        val ext = buildJsonObject {
            put("bizType", "listenTogether")
            put("ltType", "MULTI_MATCH_SONG")
            put("roomId", current)
        }
        val response = call(id, "send") {
            put("chatroomId", chat)
            put("msgType", 0)
            put("clientExt", ext.toString())
            put("msgBody", buildJsonObject { put("msg", value); put("msgType", 0) }.toString())
        }
        check(response.text("result") != "false") { "发送失败" }
        if (current == room?.id && draft.trim() == value) draft = ""
        refreshChat.trySend(Unit)
    }

    private suspend fun chatPage(me: ULong, current: String, cursor: String?): JsonObject {
        val result = call(me, "history") {
            put("roomId", current)
            put("direction", 0)
            put("page", buildJsonObject {
                put("size", 50)
                if (cursor != null) put("cursor", cursor)
            }.toString())
        }
        check(result["records"] is JsonArray) { "暂时无法读取聊天记录" }
        return result
    }

    private fun mergeHistory(data: JsonObject, incoming: List<Letter>, advance: Boolean) {
        messages = (messages + incoming).distinctBy { it.roomKey }
            .sortedBy { it.time }.takeLast(500)
        if (advance) {
            val page = data.obj("page")
            historyCursor = page.text("cursor")?.takeIf { page.text("more") == "true" && it != historyCursor }
        }
    }

    suspend fun olderMessages() = operation { me ->
        val current = room?.id ?: return@operation
        val cursor = historyCursor ?: return@operation
        val page = chatPage(me, current, cursor)
        if (room?.id == current) mergeHistory(page, page.rows("records").mapNotNull { it.roomLetter(current, me) }, true)
    }

    private fun acceptPair(items: List<Letter>, history: Boolean, me: ULong) {
        if (items.isEmpty()) return
        fun key(line: Letter) = line.messageId ?: line.roomKey
        val seen = messages.mapTo(hashSetOf(), ::key)
        val fresh = items.filter { seen.add(key(it)) }
        if (fresh.isEmpty()) return
        if (!history && !readingChat) unread += fresh.count { it.sender?.id != me }
        messages = (messages + fresh).sortedBy { it.time }.takeLast(500)
    }

    private suspend fun followPair(me: ULong, current: String) {
        val session = changes
        fun active() = changes === session && room?.id == current && s.account?.id == me && multi == null
        // Updating a member or switching rooms must retire the previous SDK listener.
        snapshotFlow { room?.let { it.memberIds.ifEmpty { it.members.toSet() } } }.collectLatest { roster ->
            if (!active() || roster == null) return@collectLatest
            var backoff = 2000L
            while (active()) {
                try {
                    val info = call(me, "pairStatus").obj("roomInfo")
                    if (!active()) return@collectLatest
                    check(info.text("roomId") == current)
                    val people = info.rows("roomUsers").mapNotNull { it.contact() }
                    check(people.size in 1..2 && people.any { it.id == me })
                    val self = checkNotNull(s.account)
                    val peer = people.singleOrNull { it.id != me }
                    if (members.any { it.id != me && it.id != peer?.id }) {
                        messages = emptyList()
                        draft = ""
                        unread = 0
                    }
                    members = people
                    val transport = pairChat
                    if (transport == null) {
                        chatError = if (peer == null) null else "此设备可通过私信与听友聊天"
                        return@collectLatest
                    }
                    val target = PairTarget(current, checkNotNull(info.text("chatRoomId")),
                        info.text("roomCreateTime")?.toLongOrNull(), Correspondent(me, self.nickname, self.avatarUrl), peer)
                    val access = call(me, "pairAccess")
                    if (!active()) return@collectLatest
                    transport.events(target, access).collect { event ->
                        if (!active()) return@collect
                        when (event) {
                            is PairEvent.Connected -> {
                                if (event.ready) {
                                    pairTarget = target
                                    chatError = null
                                    backoff = 2000L
                                } else if (pairTarget != null) {
                                    pairTarget = null
                                    chatError = "正在重新连接聊天室"
                                }
                            }
                            is PairEvent.Lines -> acceptPair(event.items, event.history, me)
                            is PairEvent.Revoked -> messages = messages.filterNot { it.messageId == event.id }
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: PairChatEnded) {
                    if (active()) chatError = "聊天室连接已结束"
                    return@collectLatest
                } catch (_: Exception) {
                    // Only reconnect the chat. Playback and queue sync stay independent.
                } finally {
                    if (active()) pairTarget = null
                }
                if (!active()) return@collectLatest
                chatError = "正在重新连接聊天室"
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60000L)
            }
        }
    }

    private suspend fun followChat(me: ULong, current: String) {
        var initial = true
        val session = changes
        while (changes === session && room?.id == current) {
            val data = optional { chatPage(me, current, null) }
            if (changes !== session || room?.id != current) break
            if (data != null) {
                val incoming = data.rows("records").mapNotNull { it.roomLetter(current, me) }
                val last = messages.lastOrNull()?.time ?: 0
                // A new participant or recommendation can appear in chat well
                // before the next periodic roster/queue poll. Coalesce each batch.
                if (!initial && incoming.any { line ->
                    line.time > last && line.sender?.id != me && (line.songId != null ||
                        line.sender != null && members.none { it.id == line.sender.id })
                }) refreshQueue.trySend(Unit)
                if (!initial && !readingChat) unread += incoming.count {
                    it.time > last && !it.roomActivity && it.sender?.id != me
                }
                mergeHistory(data, incoming, initial)
                initial = false
                chatError = null
            } else chatError = "消息同步中断，正在重连"
            withTimeoutOrNull(if (visible) 2000L else 9500L) { refreshChat.receive() }
        }
    }
}
