package studio.iey.navigation

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import studio.iey.data.*
import kotlin.time.Clock
import studio.iey.bindings.Multi
import studio.iey.bindings.MultiReply
import studio.iey.bindings.RoomSession
import studio.iey.bindings.RoomHistory

internal data class RoomInvitation(val room: String, val inviter: ULong, val multi: Boolean = false) {
    fun url() = invitationLink(this)
    companion object {
        fun parse(raw: String): RoomInvitation? = parseInvitation(raw)
    }
}

internal class TogetherSession(private val s: PlayerState, private val pairChat: PairChat) {
    private val api = s.repository
    var visible: Boolean
        get() = s.nav.pane == ListeningPane.Room
        set(value) {
            if (value) s.nav.showPane(ListeningPane.Room)
            else if (visible) s.nav.closePane()
        }
    var playback by mutableStateOf<RoomController?>(null)
        private set
    val pair get() = playback as? PairPlayback
    val group get() = playback as? MultiPlayback
    val room get() = playback?.room
    val multi get() = group?.info
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    var invitation by mutableStateOf<RoomInvitation?>(null)
    var matching by mutableStateOf(false)
        private set
    var messages by mutableStateOf(emptyList<Letter>())
    var members by mutableStateOf(emptyList<Correspondent>())
    var unread by mutableIntStateOf(0)
    var readingChat = false
    var draft by mutableStateOf("")
    var chatError by mutableStateOf<String?>(null)
    private var pairTarget by mutableStateOf<PairTarget?>(null)
    val canChat get() = if (multi != null) multi?.chat != null else pairTarget != null
    private val refreshChat = Channel<Unit>(Channel.CONFLATED)
    private var historyCursor by mutableStateOf<String?>(null)
    val moreMessages get() = historyCursor != null && messages.size < 500
    private var matchUntil = 0L

    fun open() {
        if (s.nickname == null) { s.requestLogin(); return }
        message = null
        group?.clearVoteError()
        visible = true
    }

    fun reset() {
        visible = false
        attach(null)
        matching = false
        invitation = null
        busy = false
        message = null
    }

    private fun attach(next: RoomController?) {
        if (playback === next) return
        playback = next
        message = null
        historyCursor = null
        pairTarget = null
        draft = ""
        chatError = null
        messages = emptyList()
        members = emptyList()
        unread = 0
    }

    fun ended(source: RoomController) {
        if (!source.active()) return
        attach(null)
        s.notice = PlayerNotice("一起听房间已结束")
    }

    fun reconnecting() { message = "正在重新连接房间" }
    fun reconnected() { if (message == "正在重新连接房间") message = null }

    suspend fun operation(action: suspend (ULong) -> Unit) {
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
        val existing = optional { status(id).multiRoom() }
        if (existing != null) attach(id, existing)
        else {
            val result = api.room(id)
            if (s.account?.id == id) attach(result?.let { PairPlayback(s, id, it) })
        }
    }

    suspend fun enter(invitation: RoomInvitation?) = operation { id ->
        if (invitation?.multi == true) {
            joinMulti(id, invitation.room, invitation.inviter)
            return@operation
        }
        val connection = api.connectPair(id, invitation?.room, invitation?.inviter)
        if (s.account?.id != id) return@operation
        val existing = pair
        if (existing?.roomId == connection.room.id) existing.updateMembers(connection.room)
        else attach(PairPlayback(s, id, connection.room))
        if (invitation?.room == connection.room.id) this.invitation = null
        if (connection.conflict) message = "请先退出当前房间，再加入邀请。"
        if (connection.created)
            s.track?.let { pair?.record("GOTO", it.id, s.playing, s.positionMs) }
    }

    suspend fun leave() = operation { id ->
        val live = playback ?: return@operation
        if (multi != null) call(id, Multi.Exit(live.roomId))
        else api.leaveRoom(id, live.roomId)
        if (live.active()) attach(null)
    }

    suspend fun follow(live: RoomController) = coroutineScope {
        if (!live.active()) return@coroutineScope
        launch {
            when (live) {
                is PairPlayback -> followPair(live)
                is MultiPlayback -> followChat(live)
            }
        }
        live.follow()
    }

    suspend fun call(id: ULong, action: Multi): MultiReply {
        check(id == s.account?.id)
        val response = s.repository.roomRequest(id, action)
        currentCoroutineContext().ensureActive()
        check(id == s.account?.id)
        return response
    }

    suspend fun status(id: ULong, action: Multi = Multi.Status) =
        (call(id, action) as MultiReply.Status).data

    private fun attach(id: ULong, snapshot: MultiRoom) {
        if (id != s.account?.id) return
        attach(MultiPlayback(s, id, snapshot))
        members = snapshot.participants(checkNotNull(s.account), emptyList())
        matching = false
        invitation = null
    }

    private suspend fun joinMulti(id: ULong, roomId: String, inviter: ULong) {
        val response = status(id, Multi.Join(roomId, inviter))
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
        val response = status(id, Multi.Create(song, public))
        attach(id, response.multiRoom() ?: error("未收到房间信息，请重新打开一起听"))
    }

    suspend fun match() = operation { id ->
        val song = lobbySong()
        val response = status(id, Multi.Match(song))
        response.multiRoom()?.let { attach(id, it); return@operation }
        matchUntil = Clock.System.now().toEpochMilliseconds() + response.wait.toLong()
        matching = true
    }

    suspend fun cancelMatch() = operation { id ->
        call(id, Multi.Cancel)
        matching = false
    }

    suspend fun awaitMatch() {
        val id = s.account?.id ?: return
        while (matching && id == s.account?.id) {
            delay(2000)
            if (busy) continue
            val result = optional { status(id) }
            if (!matching || busy) continue
            val snapshot = result?.multiRoom()
            if (snapshot != null) {
                if (result.status == "RECONNECT_SUCCESS") attach(id, snapshot)
                else operation { joinMulti(id, snapshot.id, 0u) }
            }
            if (matching && Clock.System.now().toEpochMilliseconds() > matchUntil) {
                matching = false
                optional { call(id, Multi.Cancel) }
                message = "这次没匹配到听友，换首歌再试试"
            }
        }
    }

    suspend fun recommend(song: TrackSummary) {
        if (song.id.isDeviceSong || multi == null || busy) return
        addSongs(listOf(song)) {}
        if (!visible || message == null) s.notice = PlayerNotice(message ?: "已加入房间队列")
    }

    suspend fun addSongs(songs: List<TrackSummary>, added: (TrackSummary) -> Unit) = operation {
        val live = playback ?: return@operation
        val unique = songs.distinctBy { it.id }
        require(unique.isNotEmpty() && unique.none { it.id == 0uL || it.id.isDeviceSong }) { "只能添加在线歌曲" }
        live.addSongs(unique, added)
    }

    suspend fun sendChat() = operation { id ->
        val live = playback ?: return@operation
        val value = draft.trim()
        check(canChat) { "聊天室尚未就绪" }
        require(value.isNotEmpty() && value.length <= if (multi == null) 20 else 100)
        if (multi == null) {
            val target = checkNotNull(pairTarget)
            val receipt = pairChat.send(target, value)
            if (live.active() && target === pairTarget) {
                acceptPair(live.sync, listOf(receipt), history = false)
                if (draft.trim() == value) draft = ""
            }
            return@operation
        }
        val chat = checkNotNull(multi?.chat)
        call(id, Multi.Send(live.roomId, chat, value))
        if (live.active() && draft.trim() == value) draft = ""
        refreshChat.trySend(Unit)
    }

    private suspend fun chatPage(me: ULong, roomId: String, cursor: String?) =
        (call(me, Multi.History(roomId, cursor)) as MultiReply.History).data

    private fun mergeHistory(sync: RoomSession, data: RoomHistory, incoming: List<Letter>, advance: Boolean) {
        val result = sync.mergeMessages(messages, incoming, advance, readingChat, false, data.next, data.next != null)
        messages = result.messages
        unread += result.unread
        historyCursor = result.cursor
    }

    suspend fun olderMessages() = operation { me ->
        val live = playback ?: return@operation
        val cursor = historyCursor ?: return@operation
        val page = chatPage(me, live.roomId, cursor)
        if (live.active()) mergeHistory(live.sync, page, page.items.map { it.toLetter() }, true)
    }

    private fun acceptPair(sync: RoomSession, items: List<Letter>, history: Boolean) {
        if (items.isEmpty()) return
        val result = sync.mergeMessages(messages, items, history, readingChat, true, null, false)
        messages = result.messages
        unread += result.unread
    }

    private suspend fun followPair(live: PairPlayback) {
        val me = live.me
        val sync = live.sync
        // Updating a member or switching rooms must retire the previous SDK listener.
        snapshotFlow { live.room.let { it.memberIds.ifEmpty { it.members.toSet() } } }.collectLatest {
            var backoff = 2000L
            while (live.active()) {
                try {
                    val info = checkNotNull((call(me, Multi.PairMembers(live.roomId)) as MultiReply.Pair).info)
                    if (!live.active()) return@collectLatest
                    val people = info.members.map { it.toContact() }
                    check(people.size in 1..2 && people.any { it.id == me })
                    val self = checkNotNull(s.account)
                    val peer = people.singleOrNull { it.id != me }
                    if (members.any { it.id != me && it.id != peer?.id }) {
                        sync.resetChat()
                        messages = emptyList()
                        draft = ""
                        unread = 0
                    }
                    members = people
                    val target = PairTarget(live.roomId, checkNotNull(info.chat),
                        info.created?.toLong(), Correspondent(me, self.nickname, self.avatarUrl), peer)
                    val access = call(me, Multi.PairAccess) as MultiReply.Access
                    if (!live.active()) return@collectLatest
                    pairChat.events(target, access).collect { event ->
                        if (!live.active()) return@collect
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
                            is PairEvent.Lines -> acceptPair(live.sync, event.items, event.history)
                            is PairEvent.Revoked -> {
                                sync.revokeMessage(event.id)
                                messages = messages.filterNot { it.messageId == event.id }
                            }
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: PairChatEnded) {
                    if (live.active()) chatError = "聊天室连接已结束"
                    return@collectLatest
                } catch (_: Exception) {
                    // Only reconnect the chat. Playback and queue sync stay independent.
                } finally {
                    if (live.active()) pairTarget = null
                }
                if (!live.active()) return@collectLatest
                chatError = "正在重新连接聊天室"
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60000L)
            }
        }
    }

    private suspend fun followChat(live: MultiPlayback) {
        val me = live.me
        var initial = true
        while (live.active()) {
            val data = optional { chatPage(me, live.roomId, null) }
            if (!live.active()) break
            if (data != null) {
                val incoming = data.items.map { it.toLetter() }
                val last = messages.lastOrNull()?.time ?: 0
                // A new participant or recommendation can appear in chat well
                // before the next periodic roster/queue poll. Coalesce each batch.
                if (!initial && incoming.any { line ->
                    line.time > last && line.sender?.id != me && (line.songId != null ||
                        line.sender != null && members.none { it.id == line.sender.id })
                }) live.refresh()
                mergeHistory(live.sync, data, incoming, initial)
                initial = false
                chatError = null
            } else chatError = "消息同步中断，正在重连"
            withTimeoutOrNull(if (visible) 2000L else 9500L) { refreshChat.receive() }
        }
    }
}
