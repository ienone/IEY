package studio.iey

import android.app.Application
import com.netease.nimlib.sdk.NIMClient
import com.netease.nimlib.sdk.SDKOptions
import com.netease.nimlib.sdk.v2.*
import com.netease.nimlib.sdk.v2.auth.V2NIMLoginService
import com.netease.nimlib.sdk.v2.auth.enums.V2NIMDataSyncLevel
import com.netease.nimlib.sdk.v2.auth.option.V2NIMLoginOption
import com.netease.nimlib.sdk.v2.chatroom.*
import com.netease.nimlib.sdk.v2.chatroom.enums.*
import com.netease.nimlib.sdk.v2.chatroom.model.*
import com.netease.nimlib.sdk.v2.chatroom.option.V2NIMChatroomMessageListOption
import com.netease.nimlib.sdk.v2.chatroom.params.V2NIMChatroomEnterParams.V2NIMChatroomEnterParamsBuilder
import com.netease.nimlib.sdk.v2.chatroom.result.V2NIMChatroomEnterResult
import com.netease.nimlib.sdk.v2.chatroom.result.V2NIMSendChatroomMessageResult
import com.netease.nimlib.sdk.v2.message.enums.V2NIMMessageQueryDirection
import com.netease.nimlib.sdk.v2.message.enums.V2NIMMessageType.V2NIM_MESSAGE_TYPE_TEXT
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.*
import studio.iey.data.*
import studio.iey.bindings.MultiReply
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class NimPairChat(private val app: Application) : PairChat {
    // Public application identifier for the NetEase Music ChatRoom service.
    @Suppress("DEPRECATION") // Retain the opt-outs for the SDK's legacy reporting paths.
    private val login by lazy {
        NIMClient.initV2(app, SDKOptions().apply {
            appKey = "3a6a3e48f6854dfa4e4464f3bdaec3b4"
            sdkStorageRootPath = app.noBackupFilesDir.resolve("room-chat").absolutePath
            openLog = false
            consoleLogEnabled = false
            disableReport = true
            reportImLog = false
            enableChatRoomLocation = false
        })
        NIMClient.getService(V2NIMLoginService::class.java)
    }
    private var connection: Pair<PairTarget, V2NIMChatroomClient>? = null

    private suspend fun <T> request(stage: String, call: (V2NIMSuccessCallback<T>, V2NIMFailureCallback) -> Unit): T =
        try {
            withTimeout(18000) { suspendCancellableCoroutine { result ->
                call(V2NIMSuccessCallback { value ->
                    if (result.isActive) result.resume(value)
                }, V2NIMFailureCallback { failure ->
                    if (result.isActive) result.resumeWithException(IllegalStateException("$stage 失败（${failure.code}）"))
                })
            } }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            error("$stage 超时")
        }

    override fun events(target: PairTarget, access: MultiReply.Access) = callbackFlow<PairEvent> {
        val account = access.account
        val token = access.token
        val auth = login
        var active: V2NIMChatroomClient? = null
        fun decode(message: V2NIMChatroomMessage, history: Boolean): Letter? {
            if (message.messageType != V2NIM_MESSAGE_TYPE_TEXT) return null
            return target.line(message.roomId, message.messageClientId, message.isSelf || message.senderId == account,
                message.text, message.createTime, message.serverExtension, history)
        }
        fun backfill(client: V2NIMChatroomClient) {
            // Keep real-time delivery running even if the recent history query fails.
            launch {
                val recent = V2NIMChatroomMessageListOption(V2NIMMessageQueryDirection.V2NIM_QUERY_DIRECTION_DESC,
                    listOf(V2NIM_MESSAGE_TYPE_TEXT), 0L, 50)
                repeat(2) { attempt ->
                    try {
                        val rows = request<List<V2NIMChatroomMessage>>("读取聊天记录") { ok, fail ->
                            client.chatroomService.getMessageList(recent, ok, fail)
                        }
                        send(PairEvent.Lines(rows.mapNotNull { decode(it, true) }, history = true))
                        return@launch
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (attempt == 0) delay(1500)
                    }
                }
            }
        }
        var connected = false
        fun ready(value: Boolean) {
            if (connected == value) return
            val client = active ?: return
            if (connection?.second !== client) return
            connected = value
            trySend(PairEvent.Connected(value))
            if (value) backfill(client)
        }
        val observer = object : V2NIMChatroomClientListener {
            override fun onChatroomEntered() = ready(true)
            override fun onChatroomStatus(state: V2NIMChatroomStatus, error: V2NIMError?) {
                ready(state == V2NIMChatroomStatus.V2NIM_CHATROOM_STATUS_ENTERED)
            }
            override fun onChatroomExited(error: V2NIMError?) { close() }
            override fun onChatroomKicked(info: V2NIMChatroomKickedInfo?) { close(PairChatEnded()) }
        }
        val receiver = object : V2NIMChatroomListener {
            override fun onReceiveMessages(messages: List<V2NIMChatroomMessage>) {
                trySend(PairEvent.Lines(messages.mapNotNull { decode(it, false) }))
            }
            override fun onMessageRevokedNotification(id: String, time: Long) { trySend(PairEvent.Revoked(id)) }
            override fun onSendMessage(message: V2NIMChatroomMessage) {}
            override fun onChatroomMemberEnter(member: V2NIMChatroomMember) {}
            override fun onChatroomMemberExit(id: String) {}
            override fun onChatroomMemberRoleUpdated(role: V2NIMChatroomMemberRole, member: V2NIMChatroomMember) {}
            override fun onChatroomMemberInfoUpdated(member: V2NIMChatroomMember) {}
            override fun onSelfChatBannedUpdated(banned: Boolean) {}
            override fun onSelfTempChatBannedUpdated(banned: Boolean, duration: Long) {}
            override fun onChatroomInfoUpdated(info: V2NIMChatroomInfo) {}
            override fun onChatroomChatBannedUpdated(banned: Boolean) {}
            override fun onChatroomTagsUpdated(tags: List<String>) {}
        }
        try {
            request<Void?>("聊天室登录") { ok, fail ->
                auth.login(account, token, V2NIMLoginOption().apply {
                    syncLevel = V2NIMDataSyncLevel.V2NIM_DATA_SYNC_TYPE_LEVEL_BASIC
                    retryCount = 1
                    forceMode = false
                }, ok, fail)
            }
            val links = request<List<String>>("获取聊天室地址") { ok, fail ->
                auth.getChatroomLinkAddress(target.chat, ok, fail)
            }
            check(links.isNotEmpty())
            val client = V2NIMChatroomClient.newInstance()
            active = client
            val service = client.chatroomService
            client.addChatroomClientListener(observer)
            service.addChatroomListener(receiver)
            val params = V2NIMChatroomEnterParamsBuilder.builder { _, _ -> links }
                .withAccountId(account).withToken(token).withRoomNick(target.self.name)
                .apply { target.self.avatar?.let { withRoomAvatar(it) } }.build()
            request<V2NIMChatroomEnterResult>("进入聊天室") { ok, fail -> client.enter(target.chat, params, ok, fail) }
            connection = target to client
            ready(true)
            awaitClose()
        } finally {
            active?.let { client ->
                if (connection?.second === client) connection = null
                client.removeChatroomClientListener(observer)
                client.chatroomService.removeChatroomListener(receiver)
                client.exit()
                V2NIMChatroomClient.destroyInstance(client.instanceId)
            }
            withContext(NonCancellable) {
                withTimeoutOrNull(2500) {
                    suspendCancellableCoroutine { done ->
                        auth.logout({ if (done.isActive) done.resume(Unit) }, { if (done.isActive) done.resume(Unit) })
                    }
                }
            }
        }
    }

    override suspend fun send(target: PairTarget, text: String): Letter {
        val client = checkNotNull(connection?.takeIf { it.first == target }?.second) { "聊天室连接已更改" }
        val id = UUID.randomUUID().toString()
        val message = V2NIMChatroomMessageCreator.createTextMessage(text)
        message.serverExtension = buildJsonObject {
            put("appName", "music")
            put("clientExt", buildJsonObject {
                put("bizType", "listenTogether")
                put("ltType", "FRIEND")
                put("roomId", target.room)
                put("clientMsgId", id)
            })
            put("serverExt", buildJsonObject {
                put("userId", target.self.id.toLong())
                put("nickname", target.self.name)
                target.self.avatar?.let { put("avatarUrl", it) }
            })
        }.toString()
        val receipt = request<V2NIMSendChatroomMessageResult>("发送消息") { ok, fail ->
            client.chatroomService.sendMessage(message, null, ok, fail, null)
        }
        val posted = checkNotNull(receipt.message) { "没有收到发送回执" }
        return Letter(target.self, text, posted.createTime, messageId = posted.messageClientId ?: id)
    }
}
