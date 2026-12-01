package ai.uebox.rebox.core

import ai.uebox.rebox.data.ChatMessage
import ai.uebox.rebox.data.ChatSummary
import ai.uebox.rebox.data.Host
import ai.uebox.rebox.data.HostSecrets
import ai.uebox.rebox.data.HostStore
import ai.uebox.rebox.data.PairingLink
import ai.uebox.rebox.data.RunEvent
import ai.uebox.rebox.net.EventsHandle
import ai.uebox.rebox.net.EventsListener
import ai.uebox.rebox.net.RelayTransport
import ai.uebox.rebox.net.Route
import ai.uebox.rebox.net.RouteTransport
import ai.uebox.rebox.net.RemoteApi
import ai.uebox.rebox.net.RemoteError
import ai.uebox.rebox.net.json
import kotlinx.serialization.json.JsonPrimitive
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

enum class LinkState { Idle, Connecting, Online, Offline, Unauthorized }

/** 一条对话在手机上的样子：盘上的消息 + 正在跑的那一轮 */
data class ChatState(
    val loaded: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    val pending: List<RunEvent> = emptyList(),
    val liveText: String = "",
    val liveTools: List<String> = emptyList(),
    val running: Boolean = false,
    val error: String? = null,
)

/** 后台时要弹的提醒 */
sealed interface Alert {
    val chatId: String
    data class Approval(override val chatId: String, val event: RunEvent) : Alert
    data class Question(override val chatId: String, val event: RunEvent) : Alert
    data class Settled(override val chatId: String, val toolCallId: String) : Alert
    data class Finished(override val chatId: String, val failed: Boolean, val message: String?) : Alert
}

/** 本 App 支持的 Rebox 协议版本，见 docs/PROTOCOL.md */
const val PROTOCOL = 1

/**
 * 当前这台电脑的连接、对话缓存和实时进度。界面和后台服务共用这一份。
 */
class Remote(private val store: HostStore, private val foreground: StateFlow<Boolean>) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _host = MutableStateFlow<Host?>(null)
    val host: StateFlow<Host?> = _host.asStateFlow()

    private val _link = MutableStateFlow(LinkState.Idle)
    val link: StateFlow<LinkState> = _link.asStateFlow()

    private val _chats = MutableStateFlow<List<ChatSummary>>(emptyList())
    val chats: StateFlow<List<ChatSummary>> = _chats.asStateFlow()

    private val _chatsLoading = MutableStateFlow(false)
    val chatsLoading: StateFlow<Boolean> = _chatsLoading.asStateFlow()

    private val chatStates = mutableMapOf<String, MutableStateFlow<ChatState>>()

    private val _alerts = MutableSharedFlow<Alert>(extraBufferCapacity = 32)
    val alerts: SharedFlow<Alert> = _alerts

    private var transport: RouteTransport? = null
    private var routeJob: Job? = null

    private val _route = MutableStateFlow<Route?>(null)
    /** 当前电脑走的是局域网还是中转；还没连上是 null */
    val route: StateFlow<Route?> = _route
    private var api: RemoteApi? = null
    private var secrets: HostSecrets? = null
    private var events: EventsHandle? = null
    private var reconnectJob: Job? = null
    private var retry = 0
    private val reloadJobs = mutableMapOf<String, Job>()

    /** 后台提醒开着、或者界面在前台时才保持推送连接 */
    private val wantEvents = MutableStateFlow(false)

    init {
        scope.launch {
            combine(store.hosts, store.activeHostId) { hosts, active ->
                hosts.firstOrNull { it.id == active } ?: hosts.firstOrNull()
            }.distinctUntilChanged().collect { switchTo(it) }
        }
        scope.launch {
            combine(foreground, store.backgroundAlerts) { fg, bg -> fg || bg }
                .distinctUntilChanged()
                .collect { want ->
                    wantEvents.value = want
                    if (want) connectEvents() else disconnectEvents()
                }
        }
        scope.launch {
            foreground.collect { visible -> if (visible && _host.value != null) refreshChats() }
        }
    }

    private suspend fun switchTo(host: Host?) {
        disconnectEvents()
        transport?.close()
        routeJob?.cancel()
        _route.value = null
        chatStates.clear()
        _chats.value = emptyList()
        _host.value = host
        if (host == null) {
            transport = null
            api = null
            secrets = null
            _link.value = LinkState.Idle
            return
        }
        val stored = store.secrets(host.id)
        secrets = stored
        val next = stored?.let { routesFor(host.lanUrls, host.baseUrl, host.relayHostId, it.relayKey) }
        transport = next
        routeJob?.cancel()
        routeJob = next?.let { t -> scope.launch { t.route.collect { _route.value = it } } }
        api = next?.let { RemoteApi(it) { secrets?.token } }
        if (next == null) {
            _link.value = LinkState.Unauthorized
            return
        }
        refreshChats()
        if (wantEvents.value) connectEvents()
    }

    // ── 配对 ──────────────────────────────────────────────────────────────

    /** 用配对链接换令牌、存好、切过去。失败抛 [RemoteError] 或网络异常 */
    suspend fun pair(link: PairingLink) {
        val transport = routesFor(link.lan, link.baseUrl, link.relayHostId, link.relayKey)
        try {
            val result = RemoteApi(transport) { null }.pair(link.code, deviceName())
            if (result.protocol > PROTOCOL) throw RemoteError(426, "protocolTooNew")
            val host = Host(
                id = UUID.randomUUID().toString(),
                name = result.host?.takeIf { it.isNotBlank() } ?: hostLabel(link),
                baseUrl = link.baseUrl,
                relayHostId = link.relayHostId,
                scope = result.scope,
                product = result.product?.name,
                lan = link.lan,
            )
            store.save(host, HostSecrets(result.token, link.relayKey))
        } finally {
            transport.close()
        }
    }

    private fun routesFor(lan: List<String>, base: String, relayHostId: String?, relayKey: String?): RouteTransport =
        RouteTransport(
            lanUrls = lan,
            relay = if (relayHostId != null && relayKey != null) {
                { RelayTransport(base, relayHostId, relayKey) }
            } else {
                null
            },
        )

    private fun hostLabel(link: PairingLink): String =
        if (link.relayHostId != null) "Rebox" else link.baseUrl.substringAfter("://").substringBefore(':')

    private fun deviceName(): String =
        listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.distinct().joinToString(" ")
            .ifBlank { "Android" }

    // ── 列表与详情 ────────────────────────────────────────────────────────

    fun refreshChats() {
        val api = api ?: return
        scope.launch {
            _chatsLoading.value = true
            try {
                _chats.value = api.chats()
                if (_link.value != LinkState.Online && events == null) _link.value = LinkState.Online
            } catch (error: Exception) {
                onFailure(error)
            } finally {
                _chatsLoading.value = false
            }
        }
    }

    fun chat(chatId: String): StateFlow<ChatState> = stateOf(chatId).asStateFlow()

    private fun stateOf(chatId: String): MutableStateFlow<ChatState> =
        synchronized(chatStates) { chatStates.getOrPut(chatId) { MutableStateFlow(ChatState()) } }

    fun loadChat(chatId: String) {
        val api = api ?: return
        scope.launch {
            try {
                val detail = api.chat(chatId)
                val last = detail.messages.lastOrNull()
                val typing = last?.status == "typing"
                stateOf(chatId).update {
                    it.copy(
                        loaded = true,
                        messages = detail.messages,
                        pending = detail.pending,
                        running = typing,
                        liveText = if (typing) it.liveText else "",
                        liveTools = if (typing) it.liveTools else emptyList(),
                        error = null,
                    )
                }
            } catch (error: Exception) {
                stateOf(chatId).update { it.copy(loaded = true, error = error.message) }
                onFailure(error)
            }
        }
    }

    // ── 操作 ──────────────────────────────────────────────────────────────

    /** 回 null 表示成功，否则是错误码 */
    suspend fun send(chatId: String, text: String): String? = act {
        it.send(chatId, text)
        stateOf(chatId).update { state ->
            state.copy(
                messages = state.messages + ChatMessage(id = "local-${System.nanoTime()}", role = "user", text = text),
                running = true,
                liveText = "",
                liveTools = emptyList(),
            )
        }
    }

    suspend fun newChat(text: String): Result<String> = runCatching {
        val chatId = api?.newChat(text) ?: error("offline")
        stateOf(chatId).value = ChatState(
            loaded = true,
            messages = listOf(ChatMessage(id = "local", role = "user", text = text)),
            running = true,
        )
        _chats.update { list ->
            listOf(ChatSummary(id = chatId, title = text.take(20), updatedAt = System.currentTimeMillis(), running = true)) + list
        }
        chatId
    }

    suspend fun stop(chatId: String): String? = act { it.stop(chatId) }

    suspend fun approve(chatId: String, toolCallId: String, verdict: String): String? = act {
        it.approve(chatId, toolCallId, verdict)
        dropPending(chatId, toolCallId)
    }

    suspend fun answer(chatId: String, toolCallId: String, action: String, answers: List<String>?): String? = act {
        it.answer(chatId, toolCallId, action, answers)
        dropPending(chatId, toolCallId)
    }

    private suspend fun act(block: suspend (RemoteApi) -> Unit): String? {
        val api = api ?: return "offline"
        return try {
            block(api)
            null
        } catch (error: RemoteError) {
            onFailure(error)
            error.code
        } catch (error: Exception) {
            "offline"
        }
    }

    private fun dropPending(chatId: String, toolCallId: String) {
        stateOf(chatId).update { it.copy(pending = it.pending.filterNot { p -> p.toolCallId == toolCallId }) }
        _alerts.tryEmit(Alert.Settled(chatId, toolCallId))
    }

    fun titleOf(chatId: String): String? = _chats.value.firstOrNull { it.id == chatId }?.title

    private fun onFailure(error: Exception) {
        if (error is RemoteError && error.unauthorized) _link.value = LinkState.Unauthorized
    }

    // ── 推送 ──────────────────────────────────────────────────────────────

    private fun connectEvents() {
        val transport = transport ?: return
        val token = secrets?.token ?: return
        if (events != null) return
        _link.value = LinkState.Connecting
        val listener = object : EventsListener {
            override fun onOpen() {
                handle?.send("""{"type":"auth","token":${JsonPrimitive(token)}}""")
            }

            override fun onMessage(text: String) {
                val event = runCatching { json.decodeFromString<RunEvent>(text) }.getOrNull() ?: return
                onEvent(event)
            }

            override fun onClosed(code: Int) {
                if (events !== handle) return
                events = null
                if (code == 4003) {
                    _link.value = LinkState.Unauthorized
                    return
                }
                _link.value = LinkState.Offline
                scheduleReconnect()
            }

            var handle: EventsHandle? = null
        }
        val handle = transport.openEvents(listener)
        listener.handle = handle
        events = handle
    }

    private fun disconnectEvents() {
        reconnectJob?.cancel()
        val handle = events
        events = null
        handle?.close()
    }

    private fun scheduleReconnect() {
        if (!wantEvents.value) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(minOf(30_000L, 1_000L shl minOf(retry++, 5)))
            if (wantEvents.value && events == null) connectEvents()
        }
    }

    private fun onEvent(event: RunEvent) {
        if (event.type == "ready") {
            retry = 0
            _link.value = LinkState.Online
            return
        }
        val chatId = event.chatId ?: return
        val state = stateOf(chatId)
        when (event.type) {
            "started" -> {
                state.update { it.copy(running = true, liveText = "", liveTools = emptyList()) }
                markRunning(chatId, true)
            }
            "text" -> state.update { it.copy(running = true, liveText = it.liveText + event.text.orEmpty()) }
            "tool" -> state.update { it.copy(running = true, liveTools = it.liveTools + event.toolName.orEmpty()) }
            "approval" -> {
                state.update { it.copy(pending = it.pending.filterNot { p -> p.toolCallId == event.toolCallId } + event) }
                _alerts.tryEmit(Alert.Approval(chatId, event))
            }
            "question" -> {
                state.update { it.copy(pending = it.pending.filterNot { p -> p.toolCallId == event.toolCallId } + event) }
                _alerts.tryEmit(Alert.Question(chatId, event))
            }
            "approval-settled", "question-settled" -> {
                val id = event.toolCallId ?: return
                state.update { it.copy(pending = it.pending.filterNot { p -> p.toolCallId == id }) }
                _alerts.tryEmit(Alert.Settled(chatId, id))
            }
            "done", "stopped", "error" -> {
                state.update { it.copy(pending = emptyList()) }
                _alerts.tryEmit(Alert.Finished(chatId, failed = event.type == "error", message = event.message))
                scheduleReload(chatId)
            }
            "released" -> {
                state.update { it.copy(running = false) }
                markRunning(chatId, false)
                scheduleReload(chatId)
            }
        }
    }

    private fun markRunning(chatId: String, running: Boolean) {
        _chats.update { list -> list.map { if (it.id == chatId) it.copy(running = running) else it } }
    }

    /** 桌面端每 2 秒落一次盘，跑完等它写完再读 */
    private fun scheduleReload(chatId: String) {
        reloadJobs[chatId]?.cancel()
        reloadJobs[chatId] = scope.launch {
            delay(2_500)
            loadChat(chatId)
            refreshChats()
        }
    }

    // ── 主机管理 ──────────────────────────────────────────────────────────

    fun switchHost(hostId: String) = scope.launch { store.setActive(hostId) }

    fun forget(hostId: String) = scope.launch { store.remove(hostId) }
}
