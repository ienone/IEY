package studio.iey

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import studio.iey.data.*
import studio.iey.feature.*
import studio.iey.navigation.*

class TogetherFlowTest {
    private val emptyCompanion = object : CompanionRepository {
        override suspend fun messages(owner: ULong, section: String, peer: ULong, cursor: Long, message: String) = InboxPage()
        override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject) = buildJsonObject {}
        override suspend fun songContext(id: ULong, section: String) = SongInfo()
    }

    private class Rooms(private val songs: List<TrackSummary>) : TogetherRepository {
        var members = mutableSetOf<ULong>()
        var order = emptyList<ULong>()
        var command: RoomPlayback? = null
        var reports = 0
        override suspend fun room(owner: ULong) = if (owner in members) ListeningRoom("shared", members.map { "听众$it" }) else null
        suspend fun createRoom(owner: ULong): ListeningRoom { members.add(owner); return checkNotNull(room(owner)) }
        suspend fun joinRoom(owner: ULong, room: String, inviter: ULong) = createRoom(owner)
        override suspend fun connectPair(owner: ULong, room: String?, inviter: ULong?): RoomConnection {
            val existing = this.room(owner)
            val joined = existing ?: if (room == null) createRoom(owner) else joinRoom(owner, room, checkNotNull(inviter))
            return RoomConnection(joined, existing == null && room == null, room != null && joined.id != room)
        }
        override suspend fun leaveRoom(owner: ULong, room: String) { members.remove(owner) }
        override suspend fun roomPlayback(owner: ULong, room: String, song: ULong, order: List<ULong>) =
            RoomSnapshot(command, this.order.takeUnless { it == order }.orEmpty())
        override suspend fun publishQueue(owner: ULong, room: String, song: ULong, order: List<ULong>, sequence: ULong) { this.order = order }
        override suspend fun roomHeartbeat(owner: ULong, room: String, song: ULong, playing: Boolean, position: Long) {}
        override suspend fun reportRoomPlayback(owner: ULong, room: String, command: RoomCommand, sequence: ULong) {
            reports++
            val clock = kotlin.time.Clock.System.now().toEpochMilliseconds().toULong()
            this.command = RoomPlayback(command.song, owner, command.playing, command.position,
                maxOf(clock, (this.command?.sequence ?: 0u) + 1u))
        }
        override suspend fun roomTracks(owner: ULong, ids: List<ULong>) = ids.map { id -> songs.first { it.id == id } }
    }

    @Test
    fun roomDecodersRespectAudienceAndKeepRecommendationIdentity() {
        val link = RoomInvitation("room_1", 92uL, multi = true)
        assertEquals(link, RoomInvitation.parse("来听歌 ${link.url()}"))
        assertNull(RoomInvitation.parse("https://example.org/?roomId=1&inviterUid=1"))
        fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
        val letter = json("""{"onlyCanSeeUserIds":[8],"roomId":"R","sendUid":42,"nickname":"明","sendTime":300,
            "imChatRoomMsgBody":{"text":"推歌"},"resourceInfo":{"resourceId":"243","title":"曲名"}}""")
        assertNull(letter.roomLetter("R", 9u))
        assertNull(letter.roomLetter("A", 8u))
        val card = assertNotNull(letter.roomLetter("R", 8u))
        assertEquals(243uL, card.songId)
        assertEquals("明", card.sender?.name)
        assertEquals("曲名", card.songTitle)
        val system = json("""{"id":99,"time":100,"msg":"分享歌曲","resourceInfo":
            {"songId":88,"title":"雨","artistName":["甲","乙"]}}""").roomLetter("R", 8u)
        assertNull(system?.sender)
        assertEquals("甲 / 乙", system?.songArtist)
    }

    @Test
    fun roomVotesBelongToOneEntryAndSurviveStaleSnapshots() {
        fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
        val playback = json("""{"playSong":{"songId":"8","songBizId":"1"},"playingSongZanCnt":12}""")
        val first = assertNotNull(playback.playingTrack())
        assertEquals(12L, first.likeCount)
        val liked = first.withVoteInfo(json("""{"liked":true,"songInfo":{"zanCnt":"13"}}"""))
        assertTrue(liked.liked)
        assertEquals(13L, playback.playingTrack(liked)?.likeCount)
        assertEquals(16L, json("""{"playingSongZanCnt":16}""").playingTrack(liked)?.likeCount)
        assertNull(json("""{"playSong":null}""").playingTrack(liked))
        val repeat = assertNotNull(json("""{"playSong":{"songId":8,"songBizId":"2"}}""").playingTrack(liked))
        assertNull(repeat.likeCount)
        assertFalse(repeat.liked)
        val queued = assertNotNull(json("""{"songInfo":{"resourceId":8,"bizId":"2","upCnt":"3",
            "zanCnt":15},"uped":true}""").roomTrack())
        assertTrue(queued.upvoted)
        assertEquals(3L, queued.upCount)
        assertEquals(15L, queued.likeCount)
    }

    @Test
    fun votesDoNotLockTheRoomOrDoubleCountAcknowledgements() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs()
        val gate = CompletableDeferred<Unit>()
        val called = mutableListOf<String>()
        val snapshot = Json.parseToJsonElement("""{"multiLtRoomSnapshot":{"roomId":"R","roomPlaySongInfo":{
            "playSong":{"songId":"${songs.first().id}","songBizId":"now"},"playingSongZanCnt":11}}}""").jsonObject
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by Rooms(songs), CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject) = when (action) {
                "status" -> snapshot
                "heartbeat" -> snapshot.obj("multiLtRoomSnapshot")
                "songInfo" -> {
                    assertEquals("now", parameters.text("songBizId"))
                    Json.parseToJsonElement("""{"songInfo":{"zanCnt":12}}""").jsonObject
                }
                "waiting" -> Json.parseToJsonElement("""{"songLists":[
                    {"songInfo":{"resourceId":8,"bizId":"a","upCnt":2}},
                    {"songInfo":{"resourceId":8,"bizId":"b","upCnt":0}}]}""").jsonObject
                "operate" -> {
                    called += "${parameters.text("operate")}:${parameters.text("bizId")}"
                    gate.await()
                    if (parameters.text("bizId") == "b") throw RoomRejected("不能顶歌")
                    buildJsonObject { put("result", true) }
                }
                else -> buildJsonObject {}
            }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        state.play(songs.first(), songs)
        val session = checkNotNull(state.together)
        session.refresh()
        val job = launch { session.follow() }
        suspend fun until(done: () -> Boolean) = kotlinx.coroutines.withTimeout(3000) {
            while (!done()) yield()
        }
        try {
            until { session.waiting.size == 2 && session.multi?.current?.likeCount == 12L }
            val current = assertNotNull(session.multi?.current)
            val (a, b) = session.waiting
            session.vote(current, queue = false)
            session.vote(current, queue = false)
            session.vote(a, queue = true)
            until { called.size >= 2 }
            assertFalse(session.busy)
            assertTrue(session.voting(a) && session.voting(current))
            assertFalse(session.voting(b))
            assertEquals(setOf("3:now", "2:a"), called.toSet())
            gate.complete(Unit)
            until { !session.voting(a) && !session.voting(current) }
            assertEquals(13L, session.multi?.current?.likeCount)
            assertTrue(session.multi?.current?.liked == true)
            assertEquals(3L, session.waiting.first().upCount)
            session.vote(a, queue = true)
            session.vote(current, queue = false)
            session.vote(b, queue = true)
            until { !session.voting(b) && !session.voting(current) }
            assertEquals(14L, session.multi?.current?.likeCount)
            assertEquals(1, called.count { it == "2:a" })
            assertEquals(2, called.count { it == "3:now" })
            assertEquals(0L, session.waiting.last().upCount)
            assertFalse(session.waiting.last().upvoted)
            assertEquals("不能顶歌", state.notice?.message)
            session.visible = true
            session.vote(b, queue = true)
            until { !session.voting(b) }
            assertEquals("不能顶歌", session.voteError)
            assertNull(session.message)
            assertFalse(session.busy)
        } finally { job.cancel() }
    }

    @Test
    fun rejectedMultiInvitationKeepsTheOriginalLinkForRetry() = runBlocking {
        val invite = RoomInvitation("abc_1700000000000", 8_000_000_001uL, multi = true)
        val joins = mutableListOf<JsonObject>()
        val rooms = Rooms(LocalIeyRepository.dailySongs())
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms, CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject {
                assertEquals("join", action)
                joins += parameters
                return when (joins.size) {
                    1 -> throw RoomRejected("暂时无法使用一起听功能")
                    2 -> throw RoomRejected("房间已满")
                    else -> buildJsonObject { putJsonObject("multiLtRoomSnapshot") { put("roomId", invite.room) } }
                }
            }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        val session = checkNotNull(state.together)
        session.invitation = RoomInvitation.parse(invite.url())
        session.enter(session.invitation)
        assertEquals("网易云暂未允许加入该房间，请稍后重试", session.message)
        assertNull(session.room)
        assertFalse(session.busy)
        assertEquals(invite, session.invitation)
        assertEquals(invite.room, joins.single().text("roomId"))
        assertEquals(invite.inviter.toString(), joins.single().text("inviterUid"))
        assertEquals(JsonPrimitive(true), joins.single()["agree"])
        session.enter(session.invitation)
        assertEquals("房间已满", session.message)
        session.enter(session.invitation)
        assertEquals(3, joins.size)
        assertEquals(1, joins.distinct().size)
        assertEquals(invite.room, session.room?.id)
        assertNull(session.invitation)
        assertNull(session.message)
    }

    @Test
    fun naturalEndInSoloMultiRoomFollowsTheNextServerEntryWithoutSkipping() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val first = songs[0]
        val next = songs[2] // not the local queue's next song
        var beats = 0
        var operations = 0
        fun snapshot(song: TrackSummary, entry: Int) = Json.parseToJsonElement("""{
            "roomId":"solo","heartBeatDuration":30,"multiLtRoomUserAgg":{"onlineNums":1},
            "roomPlaySongInfo":{"playedTime":100,"version":$entry,"forceSync":true,
            "playSong":{"songId":"${song.id}","songBizId":"$entry"}}}""").jsonObject
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by Rooms(songs), CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject =
                when (action) {
                    "create", "status" -> snapshot(first, 1)
                    "heartbeat" -> when (++beats) {
                        1, 2 -> snapshot(first, 1) // the first refresh still returns the finished entry
                        3 -> Json.parseToJsonElement("""{"heartBeatDuration":30,"roomPlaySongInfo":{"playSong":null}}""").jsonObject
                        else -> snapshot(next, 2)
                    }
                    "operate" -> { operations++; buildJsonObject {} }
                    else -> buildJsonObject {}
                }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        state.play(first, songs)
        val session = checkNotNull(state.together)
        session.createMulti(public = false)
        val job = launch { session.follow() }
        try {
            kotlinx.coroutines.withTimeout(2000) { while (beats == 0) yield() }
            assertEquals(1, session.multi?.count)
            state.finishTrack()
            kotlinx.coroutines.withTimeout(3500) {
                while (state.track?.id == first.id) {
                    assertFalse(state.playing, "The completed entry must not restart")
                    kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(next.id, state.track?.id)
            assertTrue(state.playing)
            assertEquals(0, operations)
            assertEquals(4, beats)
        } finally { job.cancel() }
    }

    @Test
    fun previewEndOnlyRequestsOneSkipForTheConfirmedSoloEntry() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val song = songs.first()
        suspend fun checkRoom(count: Int?, entry: String, expected: Int) {
            var finished = false
            var checks = 0
            var beats = 0
            val requests = mutableListOf<JsonObject>()
            fun reply(key: String, online: Int?) = Json.parseToJsonElement("""{
                "roomId":"solo","heartBeatDuration":30,"multiLtRoomUserAgg":{"onlineNums":$online},
                "roomPlaySongInfo":{"playedTime":30000,"songDuration":180000,
                "playSong":{"songId":"${song.id}","songBizId":"$key"}}}""").jsonObject
            val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by Rooms(songs), CompanionRepository by emptyCompanion {
                override suspend fun listener() = Listener(8u, "我", null)
                override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject =
                    when (action) {
                        "create" -> reply("A", 1)
                        "heartbeat" -> { beats++; reply("A", 1) }
                        "status" -> { checks++; if (finished) reply(entry, count) else reply("A", 1) }
                        "operate" -> { requests += parameters; buildJsonObject {} }
                        else -> buildJsonObject {}
                    }
            }
            val state = PlayerState(repository = repo)
            state.libraryRequests.values.forEach { it() }
            state.play(song, songs)
            val session = checkNotNull(state.together)
            session.createMulti(public = false)
            val job = launch { session.follow() }
            try {
                kotlinx.coroutines.withTimeout(2000) {
                    while (checks == 0) yield()
                    state.resolved(StreamResolution(song.id, null, null, null, TrialRange(0, 30000), Availability.TrialOnly))
                    finished = true
                    state.finishTrack()
                    while (checks < 2) yield()
                    val previous = beats
                    state.finishTrack()
                    while (beats == previous) yield()
                }
                assertEquals(expected, requests.size)
                requests.forEach {
                    assertEquals("4", it.text("operate"))
                    assertEquals("A", it.text("bizId"))
                }
            } finally { job.cancel() }
        }
        checkRoom(1, "A", 1)
        checkRoom(2, "A", 0)
        checkRoom(null, "A", 0)
        checkRoom(1, "B", 0)
    }

    @Test
    fun multiRoomControlsUseTheServerQueueAndKeepRejectedDraft() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val rooms = Rooms(songs)
        val song = songs[2]
        val snapshot = Json.parseToJsonElement("""{"multiLtRoomSnapshot":{"roomId":"R",
            "multiRoomInfoDTO":{"chatRoomId":"900","roomUsers":[{"userId":8,"nickname":"我"}]},
            "roomPlaySongInfo":{"playedTime":10000,"version":11,
            "playSong":{"songId":"${song.id}","songBizId":"1"}}}}""").jsonObject
        var joined = false
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms, CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject {
                calls += action to parameters
                return when (action) {
                    "match" -> buildJsonObject { put("maxWaitTimeMills", 30000) }
                    "status", "create", "join" -> snapshot
                    "heartbeat" -> snapshot.obj("multiLtRoomSnapshot")
                    "members" -> if (joined) Json.parseToJsonElement("""{"multiLtRoomUserDTOList":[
                        {"userId":8,"nickname":"我"},{"userId":22,"nickname":"听友"},
                        {"userId":33,"nickname":"已离开","leave":true}]}""").jsonObject else buildJsonObject {}
                    "waiting" -> Json.parseToJsonElement("""{"songLists":[
                        {"songInfo":{"resourceId":66,"bizId":"2"},"selfRcmd":true},
                        {"songInfo":{"resourceId":66,"bizId":"3"},"selfRcmd":false}]}""").jsonObject
                    "history" -> Json.parseToJsonElement("""{"records":[
                        {"sendUid":22,"sendTime":123,"msg":"第一句"},{"sendUid":22,"sendTime":123,"msg":"第二句"}]}""").jsonObject
                    "operate" -> {
                        if (parameters.text("operate") == "1" && parameters.id("songId") == song.id) throw RoomRejected("1 分钟以后可以将这首歌推到播放列表哦")
                        buildJsonObject { }
                    }
                    "send" -> {
                        if (calls.count { it.first == "send" } == 1) error("频率限制")
                        buildJsonObject { put("result", true) }
                    }
                    else -> buildJsonObject { }
                }
            }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        state.play(songs.first(), songs)
        val session = checkNotNull(state.together)
        session.match()
        assertTrue(session.matching)
        assertEquals(songs.first().id, calls.last().second.id("songId"))
        session.cancelMatch()
        assertFalse(session.matching)
        state.play(songs[1], songs)
        session.createMulti(public = true)
        assertEquals(songs[1].id, calls.last().second.id("songId"))
        assertEquals("2", calls.last().second.text("type"))
        assertEquals("R", session.multi?.id)
        val job = launch { session.follow() }
        try {
            kotlinx.coroutines.withTimeout(3000) {
                while (session.waiting.isEmpty() || session.messages.isEmpty()) yield()
            }
            assertEquals(song.id, state.track?.id)
            assertEquals(2, session.messages.size)
            assertEquals(listOf(8uL), session.members.map { it.id })
            joined = true
            session.refreshMembers()
            assertEquals(listOf(8uL, 22uL), session.members.map { it.id })
            assertEquals(listOf("2", "3"), session.waiting.map { it.businessId })
            session.operate(7, 66u, "3")
            assertTrue(calls.none { it.first == "operate" })
            session.operate(7, 66u, "2")
            assertEquals("2", calls.last().second.text("bizId"))
            session.recommend(song)
            assertEquals("1 分钟以后可以将这首歌推到播放列表哦", session.message)
            val added = mutableListOf<ULong>()
            val start = calls.size
            session.addSongs(listOf(songs[0], songs[0], song, songs[1])) { added += it.id }
            assertEquals(listOf(songs[0].id), added)
            assertEquals(listOf(songs[0].id, song.id),
                calls.drop(start).filter { it.first == "operate" }.map { checkNotNull(it.second.id("songId")) })
            assertEquals("1 分钟以后可以将这首歌推到播放列表哦", session.message)
            assertFalse(session.busy)
            session.draft = "测试"
            session.sendChat()
            assertEquals("测试", session.draft)
            assertEquals("900", calls.last().second.text("chatroomId"))
            val full = "第一行 🎧\n一緒に聴こう \"quoted\" \\ ".padEnd(98, '歌') + "🎵"
            session.draft = full + "多"
            session.sendChat()
            assertEquals(full + "多", session.draft)
            assertEquals(1, calls.count { it.first == "send" })
            for (line in listOf(full, "连发 A", "连发 B")) {
                session.draft = line
                session.sendChat()
                assertEquals("", session.draft)
                val params = calls.last { it.first == "send" }.second
                assertEquals(line, Json.parseToJsonElement(checkNotNull(params.text("msgBody"))).jsonObject.text("msg"))
                assertEquals("R", Json.parseToJsonElement(checkNotNull(params.text("clientExt"))).jsonObject.text("roomId"))
            }
            assertEquals(4, calls.count { it.first == "send" })
            state.skip(1)
            kotlinx.coroutines.withTimeout(3000) {
                while (calls.none { it.first == "operate" && it.second.text("operate") == "4" }) yield()
            }
            assertEquals(song.id, state.track?.id)
            session.leave()
            assertNull(session.multi)
            assertTrue(session.messages.isEmpty())
        } finally { job.cancel() }
    }

    @Test
    fun joiningOnTheRestoredSongReplacesTheLocalResumePosition() = runBlocking<Unit> {
        val song = LocalIeyRepository.dailySongs().first()
        val store = object : PlaybackSessionStore {
            override suspend fun read(owner: String) =
                PlaybackSession(SavedQueue(listOf(song)), Playhead(song.id, 18_186))
            override suspend fun save(owner: String, value: PlaybackSession) {}
            override suspend fun clear(owner: String) {}
        }
        val audio = object : RequestedAudioController() {
            override fun setVolume(volume: Float) {}
            override suspend fun synchronize(player: PlayerState) {}
        }
        val state = PlayerState(audio = audio, sessionStore = store).apply { autoResume = false }
        val observer = launch { state.observePlaybackSession() }
        try {
            yield()
            assertEquals(18_186L, state.positionMs)
            state.applyRoomPlayback(song, true, 45_000)
            state.syncPlayback(46_000, true)
            state.togglePlayback()
            val request = assertNotNull(audio.requests.value)
            assertFalse(request.play)
            assertEquals(45_000L, request.seekMs)
        } finally {
            observer.cancel()
        }
    }

    @Test
    fun pairSkipDoesNotPublishThePreviousPlayheadToAnInlineReceiver() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs()
        val rooms = Rooms(songs)
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms {
            override suspend fun listener() = Listener(8u, "我", null)
        }
        val audio = object : RequestedAudioController() {
            override fun setVolume(volume: Float) = Unit
            override suspend fun synchronize(player: PlayerState) = Unit
        }
        val state = PlayerState(repository = repo, audio = audio)
        state.libraryRequests.values.forEach { it() }
        state.play(songs.first(), songs)
        state.syncPlayback(48_000, true)
        val session = checkNotNull(state.together)
        session.enter(null)
        val job = launch(Dispatchers.Unconfined) { session.follow() }
        try {
            assertEquals(1, rooms.reports)
            state.skip(1)
            assertEquals(1, rooms.reports)
            state.syncPlayback(73, true)
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            kotlinx.coroutines.withTimeout(1000) { while (rooms.reports < 2) yield() }
            assertEquals(state.track?.id, rooms.command?.song)
            assertTrue(checkNotNull(rooms.command).position in 73L..1000L)
        } finally { job.cancel() }
    }

    @Test
    fun pairWaitsForPeerAndPublishesOneOrderedBatchWithoutSkipping() = runBlocking {
        val tracks = LocalIeyRepository.dailySongs()
        val rooms = Rooms(tracks)
        val calls = mutableListOf<String>()
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms, CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject {
                calls += action
                if (action == "pairAccess") return buildJsonObject {}
                if (rooms.members.size == 1) return Json.parseToJsonElement("""{"roomInfo":{"roomId":"shared",
                    "chatRoomId":"7","roomUsers":[{"userId":8,"nickname":"我"}]}}""").jsonObject
                return Json.parseToJsonElement("""{"roomInfo":{"roomId":"shared","chatRoomId":"7",
                    "roomUsers":[{"userId":8,"nickname":"我"},{"userId":9,"nickname":"好友"}]}}""").jsonObject
            }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        state.play(tracks[0], tracks.take(2))
        val session = checkNotNull(state.together)
        rooms.createRoom(8u)
        session.refresh()
        val job = launch { session.follow() }
        try {
            repeat(5) { yield() }
            assertNull(session.chatError)
            assertFalse(session.canChat)
            assertFalse("pairAccess" in calls)
            session.addSongs(listOf(tracks[4], tracks[2], tracks[4])) {}
            assertEquals(listOf(0, 1, 4, 2).map { tracks[it].id }, rooms.order)
            assertEquals(rooms.order, state.upcoming.map { it.id })
            assertEquals(tracks[0].id, state.track?.id)
        } finally {
            job.cancel()
            job.join()
        }
        rooms.createRoom(9u)
        session.enter(null)
        val ended = CompletableDeferred<Unit>()
        val incoming = Letter(Correspondent(9u, "好友"), "听到了", 900, messageId = "received")
        val posted = Letter(Correspondent(8u, "我"), "双人 🎧\n一緒に".padEnd(18, '歌') + "🎵", 920, messageId = "sent")
        val sent = mutableListOf<String>()
        val stream = kotlinx.coroutines.channels.Channel<PairEvent>(8)
        session.pairChat = object : PairChat {
            override fun events(target: PairTarget, access: JsonObject) = kotlinx.coroutines.flow.flow {
                try {
                    assertEquals("shared", target.room)
                    assertEquals("7", target.chat)
                    assertEquals(9uL, target.peer?.id)
                    emit(PairEvent.Connected(true))
                    emit(PairEvent.Lines(listOf(incoming, incoming)))
                    emit(PairEvent.Lines(listOf(incoming), history = true))
                    for (event in stream) emit(event)
                } finally { ended.complete(Unit) }
            }
            override suspend fun send(target: PairTarget, text: String): Letter {
                sent += text
                if (text == "拒绝") error("未送达")
                return posted
            }
        }
        val again = launch { session.follow() }
        try {
            kotlinx.coroutines.withTimeout(2000) { while (session.messages.isEmpty()) yield() }
            assertTrue(session.canChat)
            assertEquals(1, session.unread)
            assertEquals(1, calls.count { it == "pairAccess" })
            session.draft = "拒绝"
            session.sendChat()
            assertEquals("拒绝", session.draft)
            session.draft = posted.text + "多"
            session.sendChat()
            assertEquals(posted.text + "多", session.draft)
            session.draft = posted.text
            session.sendChat()
            assertEquals(listOf("拒绝", posted.text), sent)
            assertEquals("", session.draft)
            stream.send(PairEvent.Lines(listOf(posted.copy(time = 921))))
            stream.send(PairEvent.Connected(false))
            kotlinx.coroutines.withTimeout(2000) { while (session.canChat) yield() }
            assertEquals(listOf(incoming, posted), session.messages)
            stream.send(PairEvent.Connected(true))
            stream.send(PairEvent.Revoked("sent"))
            kotlinx.coroutines.withTimeout(2000) { while (session.messages.size > 1) yield() }
            assertTrue(session.canChat)
            session.leave()
            kotlinx.coroutines.withTimeout(2000) { ended.await() }
            assertTrue(session.messages.isEmpty())
        } finally { again.cancel() }
    }

    @Test
    fun pairMessagesMustBelongToTheCurrentRoomAndListener() {
        val target = PairTarget("new", "7", 500, Correspondent(8u, "我"), Correspondent(9u, "听友"))
        fun parse(ext: String?, time: Long = 800, channel: String = "7") =
            target.line(channel, "123", false, "你好", time, ext, history = true)
        assertNull(parse("""{"clientExt":{"roomId":"old"}}"""))
        assertNull(parse("""{"clientExt":{"roomId":"new"}}""", 400))
        assertNull(parse("""{"clientExt":{"roomId":"new"}}""", channel = "8"))
        assertNull(parse(null))
        assertNull(parse("""{"serverExt":{"userId":20}}"""))
        assertEquals(9uL, parse("""{"clientExt":{"roomId":"new"}}""")?.sender?.id)
        assertEquals("你好", parse("""{"serverExt":{"userId":9}}""")?.text)
    }
}
