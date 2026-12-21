package studio.iey.data

import studio.iey.bindings.Multi
import studio.iey.bindings.MultiReply

object LocalIeyRepository : TestCatalog() {
    override suspend fun room(owner: ULong): ListeningRoom? = null
    override suspend fun connectPair(owner: ULong, room: String?, inviter: ULong?): RoomConnection = error("Unexpected connectPair")
    override suspend fun leaveRoom(owner: ULong, room: String): Unit = error("Unexpected leaveRoom")
    override suspend fun roomPlayback(owner: ULong, room: String, song: ULong, order: List<ULong>): RoomSnapshot = error("Unexpected roomPlayback")
    override suspend fun publishQueue(owner: ULong, room: String, song: ULong, order: List<ULong>, sequence: ULong): Unit = error("Unexpected publishQueue")
    override suspend fun roomHeartbeat(owner: ULong, room: String, song: ULong, playing: Boolean, position: Long): Unit = error("Unexpected roomHeartbeat")
    override suspend fun reportRoomPlayback(owner: ULong, room: String, command: RoomCommand, sequence: ULong): Unit = error("Unexpected reportRoomPlayback")
    override suspend fun roomTracks(owner: ULong, ids: List<ULong>): List<TrackSummary> = error("Unexpected roomTracks")
    override suspend fun roomRequest(owner: ULong, action: Multi): MultiReply = error("Unexpected roomRequest")
    override suspend fun messages(owner: ULong, section: String, peer: ULong, cursor: Long, message: String): InboxPage = InboxPage()
    override suspend fun songContext(id: ULong, section: String): SongInfo = SongInfo()
}

abstract class TestCatalog : IeyRepository {
    override suspend fun songQualities(id: ULong): Set<Quality> = error("Unexpected songQualities")
    override suspend fun editInfo(owner: ULong, id: ULong, name: String, description: String): Unit = error("Unexpected editInfo")
    override suspend fun deleteList(owner: ULong, id: ULong): Unit = error("Unexpected deleteList")
    override suspend fun editTracks(owner: ULong, id: ULong, edit: TrackEdit, songs: List<ULong>): Unit = error("Unexpected editTracks")
    override suspend fun addPlaylistSong(owner: ULong, playlist: ULong, song: ULong): PlaylistAddition = error("Unexpected addPlaylistSong")
    override suspend fun createPlaylist(owner: ULong, name: String, privateList: Boolean, draftId: String): PlaylistSummary = error("Unexpected createPlaylist")
    override suspend fun playlistSongs(ids: List<ULong>): List<TrackSummary> = error("Unexpected playlistSongs")
    override suspend fun todaySelection(): DailySelection? = DailySelection(dailySongs())
    override suspend fun recommendationDates(): List<kotlinx.datetime.LocalDate> = error("Unexpected recommendationDates")
    override suspend fun pastSelection(date: kotlinx.datetime.LocalDate): DailySelection = error("Unexpected pastSelection")
    override suspend fun savedCatalog(kind: SavedMedia, offset: Int, limit: Int): CatalogSlice<CatalogEntry> = error("Unexpected savedCatalog")
    override suspend fun catalogSaved(kind: SavedMedia, id: ULong): Boolean = error("Unexpected catalogSaved")
    override suspend fun setCatalogSaved(owner: ULong, kind: SavedMedia, id: ULong, saved: Boolean): Unit = error("Unexpected setCatalogSaved")
    override suspend fun allTimeRanking(): List<ListeningRank> = error("Unexpected allTimeRanking")
    override suspend fun lyricSearch(query: String, offset: Int, limit: Int): List<TrackSummary> = error("Unexpected lyricSearch")
    override suspend fun radioMode(owner: ULong, mode: RadioMode): List<TrackSummary> = error("Unexpected radioMode")
    override suspend fun dislikeDaily(owner: ULong, song: ULong): Unit = error("Unexpected dislikeDaily")
    override suspend fun reportListen(owner: ULong, song: ULong, source: ULong?, seconds: UInt): Unit = Unit
    override suspend fun heartTracks(owner: ULong, playlist: ULong, song: ULong): List<TrackSummary> = error("Unexpected heartTracks")
    override suspend fun cloudLyrics(owner: ULong, song: ULong): LyricDocument = error("Unexpected cloudLyrics")
    override suspend fun trackDetail(song: ULong): TrackSummary = error("Unexpected trackDetail")
    override suspend fun cloudTracks(owner: ULong): CloudContents = error("Unexpected cloudTracks")
    override suspend fun deleteCloudSong(owner: ULong, song: ULong): Unit = error("Unexpected deleteCloudSong")
    override suspend fun matchCloudSong(owner: ULong, song: ULong, target: ULong): Unit = error("Unexpected matchCloudSong")
    override suspend fun similarTracks(song: ULong): List<TrackSummary> = error("Unexpected similarTracks")
    override suspend fun publicProfile(id: ULong): PublicProfile = error("Unexpected publicProfile")
    override suspend fun profilePlaylists(id: ULong): List<PlaylistSummary> = error("Unexpected profilePlaylists")
    override suspend fun changeComment(owner: ULong, song: ULong, comment: ULong?, action: String, content: String): Unit = error("Unexpected changeComment")
    override suspend fun searchTerms(query: String): List<String> = emptyList()
    override suspend fun startQrLogin(): LoginQrCode = error("Unexpected startQrLogin")
    override suspend fun pollQrLogin(): LoginStatus = error("Unexpected pollQrLogin")
    override suspend fun signOut(): Unit = Unit
    override suspend fun dialingRegions(): List<DialingRegion> = error("Unexpected dialingRegions")
    override suspend fun sendLoginCode(phone: String, country: String): Unit = error("Unexpected sendLoginCode")
    override suspend fun loginPhoneCode(phone: String, country: String, code: String): LoginStatus.Authorized = error("Unexpected loginPhoneCode")
    override suspend fun loginPhonePassword(phone: String, country: String, password: String): LoginStatus.Authorized = error("Unexpected loginPhonePassword")
    override suspend fun loginEmail(email: String, password: String): LoginStatus.Authorized = error("Unexpected loginEmail")

    override val defaultQuality = Quality.Lossless

    private fun song(
        id: Int,
        title: String,
        artist: String,
        album: String,
        seconds: Int,
        cover: String? = null,
    ) =
        TrackSummary(
            id.toULong(),
            title,
            artist.split(" / "),
            album,
            seconds * 1000L,
            cover?.let { "https://chriszabriskie.com/img/covers/$it-600.jpg" },
        )

    private val rawSongs =
        listOf(
            song(6000, "落日航线", "林间电台", "落日之后", 256),
            song(6001, "潜入深蓝", "岛屿信号", "深蓝潜行", 232),
            song(6002, "花房来信", "南方花园", "春日通信", 206),
            song(6003, "林雾", "青苔与石", "山野手记", 281),
            song(6004, "月面漫游", "白噪轨道", "月球背面", 221),
            song(6005, "砂丘以西", "游牧合成器", "风的刻度", 264),
            song(6006, "晚班渡轮", "岛屿信号 / 林间电台", "靠岸以前", 218),
            song(6007, "十二点的公园", "南方花园", "春日通信", 183),
            song(6008, "倒影练习", "玻璃剧场", "窗与镜", 194),
            song(6009, "山雨将至", "青苔与石", "山野手记", 247),
            song(6010, "回声档案", "白噪轨道 / 玻璃剧场", "夜间频段", 302),
            song(6011, "慢车去北方", "游牧合成器", "风的刻度", 229),
            song(6012, "Cylinder One", "Chris Zabriskie", "Cylinders", 176, "cylinders"),
            song(6013, "Heliograph", "Chris Zabriskie", "Divider", 340, "divider"),
            song(6014, "Rewound", "Chris Zabriskie", "Thoughtless", 438, "thoughtless"),
            song(6015, "Direct to Video", "Chris Zabriskie", "Direct to Video", 345, "dtv"),
            song(
                6016,
                "The Oceans Continue to Rise",
                "Chris Zabriskie",
                "Music from Neptune Flux",
                200,
                "neptuneflux",
            ),
            song(6017, "Readers! Do You Read?", "Chris Zabriskie", "Reappear", 305, "reappear"),
        )

    private val artistIds = rawSongs.flatMap { it.artists }.distinct().mapIndexed { index, name ->
        name to index.toULong() + 1u
    }.toMap()
    private val albumIds = rawSongs.groupBy { it.album }.mapValues { (_, tracks) -> tracks.first().id }
    private val songs = rawSongs.map { song ->
        song.copy(
            artistRefs = song.artists.map { ArtistRef(artistIds.getValue(it), it) },
            albumId = albumIds.getValue(song.album),
        )
    }

    private data class Selection(val summary: PlaylistSummary, val tracks: List<TrackSummary>)

    private fun selection(id: Int, name: String, vararg positions: Int): Selection {
        val tracks = positions.map(songs::get)
        return Selection(
            PlaylistSummary(id.toULong(), name, tracks.size.toLong(), tracks.first().coverUrl),
            tracks,
        )
    }

    private val selections =
        listOf(
            selection(9000, "黄昏公路", 0, 11, 5, 13, 6, 4, 12, 2, 8, 15),
            selection(9001, "潮间带", 1, 16, 6, 12, 8, 10, 0, 14),
            selection(9007, "窗边工作室", 13, 7, 12, 2, 9, 16, 10, 8),
            selection(9002, "花园慢拍", 2, 7, 3, 8, 13, 9, 0),
            selection(9003, "山野录音簿", 3, 9, 11, 5, 7, 12),
            selection(9004, "夜航频率", 4, 10, 16, 1, 15, 8, 6, 0),
            selection(9005, "向西的列车", 5, 11, 0, 6, 13, 14, 3),
            selection(9006, "独处钢琴集", 12, 17, 13, 8, 14, 2),
            selection(9008, "午夜放映室", 15, 4, 8, 14, 17, 10, 6),
            selection(9009, "无人海岸", 16, 1, 6, 4, 12, 9),
            selection(9010, "回带片刻", 14, 10, 15, 17, 0, 12, 11),
            selection(9011, "周末留声", 17, 2, 7, 12, 13, 1, 3, 8, 0),
        )
    private val verses =
        listOf(
            "海岸的灯 一盏一盏|晚风写下你的名字|我们沿着落日航行|把黄昏唱给远方听|潮水漫过旧的回声|星光落进你的眼睛",
            "蓝色藏在海的背面|我听见水的呼吸|穿过无声的海沟|你的声音缓缓浮起",
            "一朵花落在信封|春天盖上邮戳|你的名字藏在风里|开满窗前的山坡",
            "把脚步放轻一些|山林还在梦中|雨停在青苔边上|鸟鸣穿过薄雾",
            "沿着银色的轨迹|一步踏入月光|没有重力的心事|在夜空缓慢旋转",
            "风从砂丘以西来|带着远行的消息|我沿金色的脊线|走进温柔的夜里",
        )

    override suspend fun personalizedPlaylists(limit: Int) =
        selections.take(limit).map { it.summary }

    private val taggedLists = mapOf(
        PlaylistTag("场景", "旅行", true, true) to listOf(9000, 9005, 9009),
        PlaylistTag("场景", "学习", false, false) to listOf(9007, 9006),
        PlaylistTag("情感", "安静", true, true) to listOf(9003, 9006, 9009),
    )
    override suspend fun playlistCategories() = taggedLists.keys.toList()

    override suspend fun browsePlaylists(category: String, featured: Boolean, offset: Int, before: ULong, limit: Int): PlaylistBatch {
        val ids = taggedLists.entries.firstOrNull { it.key.name == category }?.value.orEmpty()
        val lists = selections.map { it.summary }.filter { category == "全部" || it.id.toInt() in ids }
        val ordered = if (featured) lists.filter { it.id.toInt() in setOf(9000, 9003, 9006) } else lists
        val page = ordered.drop(offset).take(limit)
        return PlaylistBatch(page, offset + page.size < ordered.size, null)
    }

    private val daily =
        songs.take(6) +
            songs.subList(6, 12).zip(songs.drop(12)).flatMap { (local, instrumental) ->
                listOf(instrumental, local)
            }

    fun dailySongs() = daily

    private val charts =
        listOf(
            selection(19723756, "飙升榜", 1, 4, 6, 11, 3),
            selection(3779629, "新歌榜", 2, 7, 3, 9, 1),
            selection(3778678, "热歌榜", 0, 6, 11, 10, 13),
            selection(2884035, "原创榜", 4, 10, 8, 14, 7),
        )

    override suspend fun chartCatalog() = charts.map { it.summary }

    override suspend fun recentSongs() = listOf(0, 2, 6, 3, 10, 8, 4, 5).map(songs::get)

    override suspend fun playStats(): PlayStats {
        val weekday = today().dayOfWeek.ordinal
        return PlayStats(
            listOf(3520L, 2460L, 1740L, 2810L, 3750L, 5410L, 3190L).mapIndexed { index, seconds ->
                if (index <= weekday) seconds else 0L
            },
            songs.take(5).mapIndexed { i, song -> ListeningRank(song, (9 - i).toLong()) },
        )
    }

    override suspend fun newSongs() = songs.takeLast(10).reversed()

    override suspend fun personalFm() = listOf(1, 9, 6, 14, 4, 2).map(songs::get)

    override suspend fun discardFmTrack(owner: ULong, id: ULong, listenedSeconds: UInt) = Unit

    override suspend fun likedSongs(): LikedSongs {
        val liked = listOf(3, 11, 7, 13, 4, 2).map(songs::get)
        return LikedSongs(liked.map { it.id }.toSet(), liked)
    }

    // Offline edits belong to the current player, not the shared demo catalog.
    override suspend fun setLiked(owner: ULong, id: ULong, liked: Boolean) = Unit
    override suspend fun setPlaylistSaved(owner: ULong, id: ULong, saved: Boolean) = Unit

    override suspend fun userPlaylists() = selections.take(6).mapIndexed { index, list ->
        list.summary.copy(libraryKind = if (index < 3) PlaylistKind.Created else PlaylistKind.Saved)
    }

    override suspend fun searchTracks(keywords: String, offset: Int, limit: Int) =
        songs.filter { track ->
            (track.artists + track.name + track.album).any { it.contains(keywords.trim(), true) }
        }.drop(offset).take(limit)

    override suspend fun searchPlaylists(keywords: String, offset: Int, limit: Int) =
        selections.map { it.summary }.filter { it.name.contains(keywords.trim(), true) }.drop(offset).take(limit)

    private val albums = songs.groupBy { it.album }.map { (name, tracks) ->
        val first = tracks.first()
        CatalogDetail(CatalogEntry(first.id, name, first.coverUrl, tracks.flatMap { it.artists }.distinct()), tracks,
            artistRefs = tracks.flatMap { it.artistRefs }.distinctBy { it.id })
    }

    private val artists = artistIds.map { (name, id) ->
        val tracks = songs.filter { name in it.artists }
        CatalogDetail(CatalogEntry(id, name, null), tracks)
    }

    override suspend fun searchAlbums(keywords: String, offset: Int, limit: Int) =
        albums.map { it.entry }.filter { entry ->
            (entry.artists + entry.name).any { it.contains(keywords.trim(), true) }
        }.drop(offset).take(limit)

    override suspend fun searchArtists(keywords: String, offset: Int, limit: Int) =
        artists.map { it.entry }.filter { it.name.contains(keywords.trim(), true) }.drop(offset).take(limit)

    override suspend fun artistAlbums(id: ULong, offset: Int, limit: Int) =
        albums.filter { album -> album.tracks.any { track -> track.artistRefs.any { it.id == id } } }
            .map { it.entry }.drop(offset).take(limit)

    override suspend fun albumDetail(id: ULong) = albums.first { it.entry.id == id }

    override suspend fun artistSongs(id: ULong, offset: Int, limit: Int) =
        artistTopSongs(id).tracks.drop(offset).take(limit)

    override suspend fun artistTopSongs(id: ULong) = artists.first { it.entry.id == id }

    override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int): PlaylistDetail {
        val list = (selections + charts).first { it.summary.id == id }
        return PlaylistDetail(
            list.summary,
            list.summary.coverUrl,
            list.tracks.size,
            offset.coerceAtMost(list.tracks.size),
            list.tracks.drop(offset).take(limit),
            trackIds = if (offset == 0 && limit < list.tracks.size) list.tracks.map { it.id } else null,
        )
    }

    override suspend fun lyrics(id: ULong): LyricDocument {
        val index = songs.indexOfFirst { it.id == id }
        require(index >= 0)
        val text = verses.getOrNull(index)?.split('|') ?: return LyricDocument(emptyList())
        val duration = songs[index].durationMs / text.size
        return LyricDocument(
            text.mapIndexed { row, line ->
                LyricLine(row * duration, duration, line, emptyList(), null)
            }
        )
    }

    override suspend fun streamInfo(id: ULong, quality: Quality): StreamResolution {
        require(songs.any { it.id == id })
        val trial = if (id == 6005uL) TrialRange(30_000, 60_000) else null
        return StreamResolution(
            id,
            null,
            quality,
            null,
            trial,
            if (trial == null) Availability.Playable else Availability.TrialOnly,
        )
    }
}
