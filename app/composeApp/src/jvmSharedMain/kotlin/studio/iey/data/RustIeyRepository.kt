package studio.iey.data

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.toLocalDateTime
import studio.iey.bindings.Availability as RustAvailability
import studio.iey.bindings.BridgeException
import studio.iey.bindings.CatalogEntry as RustEntry
import studio.iey.bindings.CatalogKind as RustKind
import studio.iey.bindings.IeyCore
import studio.iey.bindings.PlaylistSummary as RustPlaylist
import studio.iey.bindings.QrChallenge
import studio.iey.bindings.QrLoginState
import studio.iey.bindings.Quality as RustQuality
import studio.iey.bindings.TrackSummary as RustTrack

class RustIeyRepository(
    private val core: IeyCore,
    private val saveSession: ((String) -> Unit)? = null,
    private val removeSession: (() -> Unit)? = null,
) : IeyRepository, PlaylistSongReader, MoreDiscovery, SearchSuggestions, CommentEditor, ListeningServices, PlaylistManagement, TrackCollections, AccountLoginRepository, SavedCatalogRepository, ListeningRankRepository, PlaylistEditor, RecommendationArchive, NewReleaseRepository, TogetherRepository, CompanionRepository, PublicProfiles, AutoCloseable {
    override suspend fun publicProfile(id: ULong) = withContext(Dispatchers.IO) {
        val profile = core.publicProfile(id)
        val details = profile.details
        PublicProfile(profile.contact.toContact(), ListenerDetails(details.backgroundUrl, details.signature,
            details.follows, details.followeds, details.level, details.listenSongs))
    }

    override suspend fun profilePlaylists(id: ULong) = withContext(Dispatchers.IO) {
        core.userPlaylists(id).map { it.toPlaylist(id, inLibrary = true) }
    }

    override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject) = withContext(Dispatchers.IO) {
        val response = try {
            Json.parseToJsonElement(core.roomAction(owner, action, parameters.toString()))
        } catch (error: BridgeException.RoomRejected) {
            throw RoomRejected(error.hint)
        }
        response as? JsonObject ?: buildJsonObject { put("result", response) }
    }

    override suspend fun messages(owner: ULong, section: String, peer: ULong, cursor: Long, message: String) =
        withContext(Dispatchers.IO) {
            val page = core.inbox(owner, section, peer, cursor, message)
            val counts = InboxSection.entries.mapNotNull { tab -> page.counts[tab.method]?.let { tab to it } }.toMap()
            InboxPage(page.messages.map { it.toLetter() }, page.more, counts)
        }

    override suspend fun songContext(id: ULong, section: String) = withContext(Dispatchers.IO) {
        val data = core.songContext(id, section)
        SongInfo(data.publishedMs, data.aliases, data.credits.associate { it.title to it.values },
            data.playlists.map { it.toPlaylist() })
    }

    private val qrLock = Mutex()
    private var challenge: QrChallenge? = null

    override suspend fun personalizedPlaylists(limit: Int) =
        withContext(Dispatchers.IO) {
            core.personalizedPlaylists(limit.pageValue()).map { it.toPlaylist() }
        }

    override suspend fun playlistCategories() = withContext(Dispatchers.IO) {
        core.playlistCategories().map { PlaylistTag(it.group, it.name, it.hot, it.featured) }
    }

    override suspend fun browsePlaylists(category: String, featured: Boolean, offset: Int, before: ULong, limit: Int) = withContext(Dispatchers.IO) {
        val page = core.browsePlaylists(category, featured, offset.pageValue(), before, limit.pageValue())
        PlaylistBatch(page.items.map { it.toPlaylist() }, page.more, page.before)
    }

    private fun studio.iey.bindings.TogetherRoom.toRoom() = ListeningRoom(roomId,
        roomUsers.map { it.nickname?.takeIf(String::isNotBlank) ?: it.userId.toString() },
        roomUsers.mapTo(mutableSetOf()) { it.userId })

    // UniFFI polls Rust futures and converts room queues on the caller's dispatcher.
    override suspend fun room(owner: ULong) = withContext(Dispatchers.IO) { core.togetherStatus(owner)?.toRoom() }
    override suspend fun createRoom(owner: ULong) = withContext(Dispatchers.IO) { core.togetherCreate(owner).toRoom() }
    override suspend fun joinRoom(owner: ULong, room: String, inviter: ULong) = withContext(Dispatchers.IO) {
        core.togetherJoin(owner, room, inviter).toRoom()
    }
    override suspend fun leaveRoom(owner: ULong, room: String) = withContext(Dispatchers.IO) {
        core.togetherLeave(owner, room)
    }
    override suspend fun roomPlayback(owner: ULong, room: String, song: ULong, order: List<ULong>) = withContext(Dispatchers.IO) {
        val result = core.togetherPoll(owner, room, song, order)
        RoomSnapshot(result.play?.let { RoomPlayback(it.song, it.user, it.playing, it.progress.toLong(), it.sequence) }, result.order)
    }
    override suspend fun publishQueue(owner: ULong, room: String, song: ULong, order: List<ULong>, sequence: ULong) =
        withContext(Dispatchers.IO) { core.togetherQueue(owner, room, song, order, sequence) }
    override suspend fun roomHeartbeat(owner: ULong, room: String, song: ULong, playing: Boolean, position: Long) =
        withContext(Dispatchers.IO) { core.togetherBeat(owner, room, song, playing, position.coerceAtLeast(0).toULong()) }
    override suspend fun reportRoomPlayback(owner: ULong, room: String, command: RoomCommand, sequence: ULong) =
        withContext(Dispatchers.IO) {
            core.togetherReport(owner, room, command.former, command.song, command.action, command.playing,
                command.position.coerceAtLeast(0).toULong(), sequence)
        }
    override suspend fun roomTracks(owner: ULong, ids: List<ULong>) = withContext(Dispatchers.IO) { accountTracks(owner, ids) }

    private suspend fun accountTracks(owner: ULong, ids: List<ULong>) =
        if (ids.isEmpty()) emptyList() else core.togetherTracks(owner, ids).map { it.toTrack() }

    override suspend fun dailySongs() = todaySelection()?.tracks ?: newSongs()

    override suspend fun todaySelection() = withContext(Dispatchers.IO) {
        if (core.profile() == null) null
        else core.todaySelection().toEdition()
    }

    override suspend fun recommendationDates() = withContext(Dispatchers.IO) {
        core.recommendationDates().mapNotNull(::recordedDate).distinct().sortedDescending()
    }

    override suspend fun pastSelection(date: kotlinx.datetime.LocalDate) = withContext(Dispatchers.IO) {
        core.pastSelection(date.toString()).toEdition()
    }

    private fun studio.iey.bindings.DailySelection.toEdition() = DailySelection(tracks.map { it.toTrack() }, reasons)

    override suspend fun newSongs() =
        withContext(Dispatchers.IO) { core.personalizedNewSongs(18u).map { it.toTrack() } }

    override suspend fun newReleases(region: ReleaseRegion): List<NewRelease> {
        val area = region.areaId ?: return newSongs().map { NewRelease(it) }
        return withContext(Dispatchers.IO) {
            val zone = kotlinx.datetime.TimeZone.of("Asia/Shanghai")
            core.newReleases(area).map { item ->
                NewRelease(item.song.toTrack(), item.albumPublishedMs?.let { kotlin.time.Instant.fromEpochMilliseconds(it).toLocalDateTime(zone).date })
            }
        }
    }

    override suspend fun lyricSearch(query: String, offset: Int, limit: Int) =
        withContext(Dispatchers.IO) { core.lyricSearch(query, offset.toUInt(), limit.toUInt()).map { it.toTrack() } }
    override suspend fun radioMode(owner: ULong, mode: RadioMode) =
        withContext(Dispatchers.IO) { core.radioMode(owner, mode.name).map { it.toTrack() } }
    override suspend fun dislikeDaily(owner: ULong, song: ULong) =
        withContext(Dispatchers.IO) { core.dislikeDaily(owner, song) }

    override suspend fun personalFm() =
        withContext(Dispatchers.IO) { core.personalFm().map { it.toTrack() } }

    override suspend fun discardFmTrack(id: ULong, listenedSeconds: UInt) =
        withContext(Dispatchers.IO) { core.discardFmTrack(id, listenedSeconds) }

    override suspend fun listener() =
        withContext(Dispatchers.IO) {
            core.profile()?.let { Listener(it.userId, it.nickname, cover(it.avatarUrl)) }
        }

    override suspend fun listenerDetails(owner: ULong) = withContext(Dispatchers.IO) {
        val details = core.listenerDetails(owner)
        ListenerDetails(cover(details.backgroundUrl?.takeIf { it.isNotBlank() }), details.signature?.trim()?.ifEmpty { null },
            details.follows, details.followeds, details.level, details.listenSongs)
    }

    override suspend fun userPlaylists() =
        withContext(Dispatchers.IO) {
            core
                .profile()
                ?.let { user -> core.userPlaylists(user.userId).map { it.toPlaylist(user.userId, inLibrary = true) } }
                .orEmpty()
        }

    override suspend fun chartCatalog() = withContext(Dispatchers.IO) {
        val catalog = core.toplists().associateBy { it.id }
        listOf(19723756uL, 3779629uL, 3778678uL, 2884035uL).mapNotNull { catalog[it]?.toPlaylist() }
    }

    override suspend fun chartTracks(id: ULong) = withContext(Dispatchers.IO) {
        core.playlistDetail(id, 0u, 3u).tracks.map { it.toTrack() }
    }

    override suspend fun recentSongs() = recentHistory().map { it.track }

    override suspend fun recentHistory() = withContext(Dispatchers.IO) {
        if (core.profile() == null) emptyList()
        else core.recentHistory(100u).map { RecentPlay(it.track.toTrack(), it.playedAtMs?.takeIf { time -> time > 0 }) }
    }

    override suspend fun likedSongs() = withContext(Dispatchers.IO) {
        val owner = core.profile()?.userId ?: return@withContext LikedSongs(emptySet(), emptyList())
        val ids = core.likelist(owner)
        // Membership survives missing metadata. The service may return details out of order.
        val tracks = accountTracks(owner, ids).associateBy { it.id }
        LikedSongs(ids.toSet(), ids.mapNotNull(tracks::get))
    }

    override suspend fun setLiked(id: ULong, liked: Boolean) =
        withContext(Dispatchers.IO) { core.likeTrack(id, liked) }

    override suspend fun setPlaylistSaved(id: ULong, saved: Boolean) =
        withContext(Dispatchers.IO) { core.setPlaylistSaved(id, saved) }

    override suspend fun addPlaylistSong(owner: ULong, playlist: ULong, song: ULong) = withContext(Dispatchers.IO) {
        val result = core.addPlaylistSong(owner, playlist, song)
        PlaylistAddition(result.alreadyPresent, result.trackCount.toLong())
    }

    override suspend fun createPlaylist(owner: ULong, name: String, privateList: Boolean, draftId: String) = withContext(Dispatchers.IO) {
        core.createPlaylist(owner, name, privateList, draftId).toPlaylist(owner, inLibrary = true)
    }

    override suspend fun playStats() =
        withContext(Dispatchers.IO) {
            core.profile()?.let { account ->
                PlayStats(List(7) { 0L }, ranking(account.userId, week = true))
            }
        }

    override suspend fun allTimeRanking() = withContext(Dispatchers.IO) {
        core.profile()?.let { ranking(it.userId, week = false) }.orEmpty()
    }

    private suspend fun ranking(owner: ULong, week: Boolean) =
        core.userPlayRecord(owner, week).map { ListeningRank(it.track.toTrack(), it.playCount.toLong()) }

    override suspend fun editInfo(owner: ULong, id: ULong, name: String, description: String) =
        withContext(Dispatchers.IO) { core.editPlaylistInfo(owner, id, name, description) }

    override suspend fun deleteList(owner: ULong, id: ULong) =
        withContext(Dispatchers.IO) { core.deletePlaylist(owner, id) }

    override suspend fun editTracks(owner: ULong, id: ULong, edit: TrackEdit, songs: List<ULong>) =
        withContext(Dispatchers.IO) { core.changePlaylistTracks(owner, id, edit.wire, songs) }

    override suspend fun trackDetail(song: ULong) = withContext(Dispatchers.IO) { core.trackDetail(song).toTrack() }

    override suspend fun cloudTracks(owner: ULong) = withContext(Dispatchers.IO) {
        core.cloudTracks(owner).let { lib -> CloudContents(lib.tracks.map { it.toTrack() }, lib.used, lib.capacity) }
    }
    override suspend fun deleteCloudSong(owner: ULong, song: ULong) =
        withContext(Dispatchers.IO) { core.deleteCloudSong(owner, song) }
    override suspend fun matchCloudSong(owner: ULong, song: ULong, target: ULong) =
        withContext(Dispatchers.IO) { core.matchCloudSong(owner, song, target) }

    override suspend fun similarTracks(song: ULong) = withContext(Dispatchers.IO) {
        core.similarTracks(song).map { it.toTrack() }
    }

    override suspend fun searchTracks(keywords: String, offset: Int, limit: Int) =
        withContext(Dispatchers.IO) {
            core.searchTracks(keywords, offset.pageValue(), limit.pageValue()).map { it.toTrack() }
        }

    override suspend fun searchPlaylists(keywords: String, offset: Int, limit: Int) =
        withContext(Dispatchers.IO) {
            core.searchPlaylists(keywords, offset.pageValue(), limit.pageValue()).map { it.toPlaylist() }
        }

    override suspend fun searchArtists(keywords: String, offset: Int, limit: Int) =
        withContext(Dispatchers.IO) {
            core.searchArtists(keywords, offset.pageValue(), limit.pageValue()).map { it.toEntry() }
        }

    override suspend fun searchAlbums(keywords: String, offset: Int, limit: Int) =
        withContext(Dispatchers.IO) {
            core.searchAlbums(keywords, offset.pageValue(), limit.pageValue()).map { it.toEntry() }
        }

    override suspend fun savedCatalog(kind: SavedMedia, offset: Int, limit: Int) = withContext(Dispatchers.IO) {
        val page = core.savedCatalog(kind.rustKind(), offset.pageValue(), limit.pageValue())
        CatalogSlice(page.items.map { it.toEntry() }, page.more, page.total?.toInt())
    }

    override suspend fun catalogSaved(kind: SavedMedia, id: ULong) = withContext(Dispatchers.IO) {
        core.catalogSaved(kind.rustKind(), id)
    }

    override suspend fun setCatalogSaved(owner: ULong, kind: SavedMedia, id: ULong, saved: Boolean) = withContext(Dispatchers.IO) {
        core.setCatalogSaved(owner, kind.rustKind(), id, saved)
    }

    private fun SavedMedia.rustKind() = when (this) {
        SavedMedia.Albums -> RustKind.ALBUM
        SavedMedia.Artists -> RustKind.ARTIST
    }

    override suspend fun artistAlbums(id: ULong, offset: Int, limit: Int) = withContext(Dispatchers.IO) {
        core.artistAlbums(id, offset.pageValue(), limit.pageValue()).map { it.toEntry() }
    }

    override suspend fun artistSongs(id: ULong, offset: Int, limit: Int) = withContext(Dispatchers.IO) {
        core.artistSongs(id, offset.pageValue(), limit.pageValue()).map { it.toTrack() }
    }

    override suspend fun artistTopSongs(id: ULong) = withContext(Dispatchers.IO) {
        val detail = core.artistTopSongs(id)
        val portrait = cover(detail.portraitUrl)
        CatalogDetail(CatalogEntry(detail.id, detail.name, cover(detail.coverUrl) ?: portrait),
            detail.tracks.map { it.toTrack() }, detail.biography, portrait)
    }

    override suspend fun albumDetail(id: ULong) = withContext(Dispatchers.IO) {
        val detail = core.albumDetail(id)
        CatalogDetail(
            CatalogEntry(detail.id, detail.name, cover(detail.coverUrl), detail.artists, detail.publishedMs),
            detail.tracks.map { it.toTrack() },
            artistRefs = detail.artistRefs.map { ArtistRef(it.id, it.name) },
        )
    }

    override suspend fun playlistSongs(ids: List<ULong>) =
        withContext(Dispatchers.IO) { core.playlistSongs(ids).map { it.toTrack() } }

    override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int) =
        withContext(Dispatchers.IO) {
            val page = core.playlistDetail(id, offset.pageValue(), limit.pageValue())
            PlaylistDetail(
                page.summary.toPlaylist(core.profile()?.userId),
                cover(page.coverUrl),
                page.totalTracks.toInt(),
                page.offset.toInt(),
                page.tracks.map { it.toTrack() },
                page.creatorName, page.description, page.trackIds,
            )
        }

    override suspend fun searchTerms(query: String) = withContext(Dispatchers.IO) { core.searchTerms(query) }

    override suspend fun changeComment(owner: ULong, song: ULong, comment: ULong?, action: String, content: String) =
        withContext(Dispatchers.IO) { core.changeSongComment(owner, song, comment, action, content) }

    override suspend fun songHearts(id: ULong) = withContext(Dispatchers.IO) { core.songHearts(id).toLong() }
    override suspend fun songCommentCount(id: ULong) = withContext(Dispatchers.IO) { core.songCommentCount(id).toLong() }

    override suspend fun comments(id: ULong, latest: Boolean, page: Int, cursor: String) =
        withContext(Dispatchers.IO) {
            core.songComments(id, latest, page.toUInt(), cursor).toPage()
        }

    override suspend fun commentReplies(id: ULong, parent: ULong, afterMs: Long?) = withContext(Dispatchers.IO) {
        core.commentReplies(id, parent, afterMs).toPage()
    }

    override suspend fun reportListen(owner: ULong, song: ULong, source: ULong?, seconds: UInt) =
        withContext(Dispatchers.IO) { core.reportListen(owner, song, source, seconds) }

    override suspend fun heartTracks(owner: ULong, playlist: ULong, song: ULong) =
        withContext(Dispatchers.IO) { core.heartTracks(owner, playlist, song).map { it.toTrack() } }

    override suspend fun cloudLyrics(owner: ULong, song: ULong) =
        withContext(Dispatchers.IO) { core.cloudLyrics(owner, song).toDocument() }

    override suspend fun lyrics(id: ULong) = withContext(Dispatchers.IO) { core.lyrics(id).toDocument() }

    override suspend fun songQualities(id: ULong) = withContext(Dispatchers.IO) {
        core.songQualities(id).mapTo(mutableSetOf()) { level ->
            Quality.entries.first { it.name.equals(level.name, ignoreCase = true) }
        }
    }

    override suspend fun prepareStream(id: ULong, quality: Quality) = withContext(Dispatchers.IO) {
        core.prepareStream(id, RustQuality.valueOf(quality.name.uppercase()))
    }

    override suspend fun playbackStream(id: ULong, quality: Quality) = withContext(Dispatchers.IO) {
        toStream(core.playbackStream(id, RustQuality.valueOf(quality.name.uppercase())))
    }

    override suspend fun streamInfo(id: ULong, quality: Quality) = withContext(Dispatchers.IO) {
        toStream(core.resolveStream(id, RustQuality.valueOf(quality.name.uppercase())))
    }

    private fun toStream(stream: studio.iey.bindings.StreamResolution) =
            StreamResolution(
                stream.songId,
                stream.url,
                stream.actualQuality?.let {
                    Quality.entries.first { q -> q.name.equals(it.name, ignoreCase = true) }
                },
                stream.expiresAtEpochMs?.toLong(),
                stream.trialRange?.let { TrialRange(it.startMs.toLong(), it.endMs.toLong()) },
                when (stream.availability) {
                    RustAvailability.PLAYABLE -> Availability.Playable
                    RustAvailability.TRIAL_ONLY -> Availability.TrialOnly
                    RustAvailability.EXPIRED -> Availability.Expired
                    RustAvailability.UNAVAILABLE -> Availability.Unavailable
                },
                StreamFormat(stream.format.codec, stream.format.sampleRateHz?.toInt(), stream.format.bitrateBps?.toInt(),
                    stream.format.sizeBytes?.toLong()),
            )

    internal suspend fun restoreSession(stored: String): String =
        withContext(Dispatchers.IO) { core.restore(stored).nickname }

    internal suspend fun abandonRestoration() = withContext(Dispatchers.IO) { core.logout() }

    override suspend fun signOut() = withContext(Dispatchers.IO) {
        qrLock.withLock {
            removeSession?.invoke()
            core.logout()
            challenge?.close()
            challenge = null
        }
    }

    private fun authorized(nickname: String): LoginStatus.Authorized {
        val failed =
            try {
                saveSession?.invoke(checkNotNull(core.exportCredentials()))
                false
            } catch (_: Exception) {
                true
            }
        return LoginStatus.Authorized(nickname, failed)
    }

    private suspend fun <T> loginRequest(block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (error: BridgeException.Upstream) {
                throw LoginFailure(
                    when (error.code) {
                        502L -> "账号或密码有误，请重新输入"
                        429L -> "请求过于频繁，请稍后再试"
                        else -> "网易云未接受本次请求（${error.code}）"
                    }
                )
            } catch (_: BridgeException.Transport) {
                throw LoginFailure("连接网易云失败，请稍后重试")
            }
        }

    private val regionsLock = Mutex()
    private var regions: List<DialingRegion> = emptyList()

    override suspend fun dialingRegions(): List<DialingRegion> =
        regionsLock.withLock {
            if (regions.isEmpty())
                regions =
                    withContext(Dispatchers.IO) {
                        core.dialingRegions().map {
                            DialingRegion(it.zh, it.en, it.code, it.locale)
                        }
                    }
            regions
        }

    override suspend fun sendLoginCode(phone: String, country: String) = loginRequest {
        core.sendLoginCode(phone, country)
    }

    override suspend fun loginPhoneCode(phone: String, country: String, code: String) =
        loginRequest {
            authorized(core.loginPhoneCode(phone, country, code).nickname)
        }

    override suspend fun loginPhonePassword(phone: String, country: String, password: String) =
        loginRequest {
            authorized(core.loginPhonePassword(phone, country, password).nickname)
        }

    override suspend fun loginEmail(email: String, password: String) = loginRequest {
        authorized(core.loginEmail(email, password).nickname)
    }

    override suspend fun startQrLogin(): LoginQrCode =
        withContext(Dispatchers.IO) {
            qrLock.withLock {
                val next = core.startQrLogin()
                challenge?.close()
                challenge = next
                val url = next.url()
                val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0)
                LoginQrCode(
                    url,
                    List(matrix.height) { y -> BooleanArray(matrix.width) { x -> matrix[x, y] } },
                )
            }
        }

    override suspend fun pollQrLogin(): LoginStatus =
        withContext(Dispatchers.IO) {
            qrLock.withLock {
                val current = checkNotNull(challenge) { "请先获取登录二维码" }
                val status =
                    when (val result = core.pollQrLogin(current)) {
                        QrLoginState.WaitingScan -> LoginStatus.WaitingScan
                        QrLoginState.WaitingConfirm -> LoginStatus.WaitingConfirm
                        QrLoginState.Expired -> LoginStatus.Expired
                        is QrLoginState.Authorized -> authorized(result.profile.nickname)
                    }
                if (status is LoginStatus.Authorized || status == LoginStatus.Expired) {
                    current.close()
                    challenge = null
                }
                status
            }
        }

    override fun close() {
        challenge?.close()
        core.close()
    }
}

private fun cover(url: String?) =
    url?.secureArtwork()

private fun RustEntry.toEntry() = CatalogEntry(id, name, cover(coverUrl), artists, publishedMs, trackCount?.toInt())

private fun studio.iey.bindings.SongComments.toPage() = CommentPage(
    comments.map { SongComment(it.id, it.author, it.content, it.likes.toLong(), it.timeMs.toLong(),
        it.quote, cover(it.avatarUrl), it.replyCount.toLong(), it.authorId, it.liked) },
    totalCount.toLong(), hasMore, cursor,
)

private fun RustTrack.toTrack() =
    TrackSummary(id, name, artists, album, durationMs.toLong(), cover(coverUrl), artistRefs.map { ArtistRef(it.id, it.name) }, albumId)

private fun RustPlaylist.toPlaylist(listenerId: ULong? = null, inLibrary: Boolean = false): PlaylistSummary {
    val kind = when {
        listenerId == null -> null
        creatorId == listenerId -> PlaylistKind.Created
        subscribed == true || inLibrary && creatorId != null -> PlaylistKind.Saved
        inLibrary && subscribed == false -> PlaylistKind.Created
        else -> null
    }
    return PlaylistSummary(id, name, trackCount.toLong(), cover(coverUrl), specialType == 5u, creatorName, kind)
}

private fun Int.pageValue(): UInt {
    require(this >= 0) { "分页参数不能为负数" }
    return toUInt()
}

internal fun studio.iey.bindings.LyricDocument.toDocument() =
    LyricDocument(
        lines.map { line ->
            LyricLine(
                line.startMs.toLong(),
                line.durationMs?.toLong(),
                line.text,
                line.words.map {
                    WordTiming(it.startMs.toLong(), it.durationMs.toLong(), it.text)
                },
                line.translation,
                line.romanization,
            )
        }
    )

private fun studio.iey.bindings.Contact.toContact() = Correspondent(id, name, avatar)

internal fun studio.iey.bindings.Message.toLetter() = Letter(
    sender?.toContact(), text, time, unread, link, messageId,
    shared = shared?.let { SharedResource(it.title, it.caption, it.image) },
)
