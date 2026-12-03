package studio.iey.navigation

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import studio.iey.data.*
import kotlin.time.Clock

internal data class RoomInvitation(val room: String, val inviter: ULong) {
    fun url() = "https://st.music.163.com/listen-together/share/index.html?roomId=$room&inviterId=$inviter"
    companion object {
        fun parse(raw: String): RoomInvitation? {
            val query = Regex("""https?://st\.music\.163\.com/listen-together/share/index\.html\?([A-Za-z0-9_%=&.-]+)""")
                .find(raw.take(4096))?.groupValues?.get(1) ?: return null
            val params = query.split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val room = params["roomId"]?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,160}")) } ?: return null
            val inviter = params["inviterId"]?.toULongOrNull()?.takeIf { it != 0uL } ?: return null
            return RoomInvitation(room, inviter)
        }
    }
}

internal class TogetherSession(private val s: PlayerState, private val api: TogetherRepository) {
    var visible by mutableStateOf(false)
    var room by mutableStateOf<ListeningRoom?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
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
        visible = true
    }

    fun reset() {
        visible = false
        setRoom(null, null)
        busy = false
        message = null
    }

    private fun setRoom(id: ULong?, value: ListeningRoom?) {
        if (id != owner || room?.id != value?.id) {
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
        catch (error: Exception) { if (s.account?.id == id) message = "请求失败：" + error.message.orEmpty().take(120) }
        finally { if (s.account?.id == id) busy = false }
    }

    suspend fun refresh() = operation { id ->
        val result = api.room(id)
        if (s.account?.id == id) setRoom(id, result)
    }

    suspend fun enter(invitation: RoomInvitation?) = operation { id ->
        // Reconcile any room on another device before creating a new one.
        val existing = api.room(id)
        val joined = existing ?: if (invitation == null) api.createRoom(id) else api.joinRoom(id, invitation.room, invitation.inviter)
        if (s.account?.id != id) return@operation
        setRoom(id, joined)
        if (existing != null && invitation != null && existing.id != invitation.room)
            message = "请先退出当前房间，再加入邀请。"
        if (existing == null && invitation == null)
            s.track?.let { record("GOTO", it.id, s.playing, s.positionMs) }
    }

    suspend fun leave() = operation { id ->
        val current = room ?: return@operation
        api.leaveRoom(id, current.id)
        if (s.account?.id == id) setRoom(id, null)
    }

    fun record(action: String, song: ULong, playing: Boolean, position: Long, former: ULong = song) {
        if (song.isDeviceSong) return
        if (!applying && room != null && s.account?.id == owner) {
            latestInput++
            if (changes.trySend(RoomCommand(if (former.isDeviceSong) song else former, song, action, playing, position)).isSuccess) pendingCommands++
        }
    }

    suspend fun follow(): Unit = coroutineScope {
        val me = owner ?: return@coroutineScope
        val current = room?.id ?: return@coroutineScope
        val outgoing = changes
        fun active() = s.account?.id == me && room?.id == current && changes === outgoing
        launch {
            for (command in outgoing) {
                if (!active()) break
                try {
                    lastSent = maxOf(lastSent + 1u, Clock.System.now().toEpochMilliseconds().toULong())
                    val order = (s.upcoming.filterNot { it.id.isDeviceSong }.take(1000).map { it.id }).let { ids ->
                        if (command.song in ids) ids else (ids.take(999) + command.song)
                    }
                    if (order != sharedOrder) {
                        api.publishQueue(me, current, command.song, order, lastSent++)
                        if (!active()) break
                        sharedOrder = order
                    }
                    api.reportRoomPlayback(me, current, command, lastSent)
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { if (active()) message = "播放操作未同步，请检查网络" }
                finally { if (active()) pendingCommands-- }
            }
        }
        var cycle = 0
        while (active()) {
            if (s.track?.id?.isDeviceSong == true) { delay(1000); continue }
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
                                val elapsed = if (command.playing) (Clock.System.now().toEpochMilliseconds() - command.sequence.toLong())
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
            delay(2800)
        }
    }
}
