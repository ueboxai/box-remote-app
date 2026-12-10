package ai.uebox.rebox.core

import ai.uebox.rebox.data.ChatMessage
import ai.uebox.rebox.data.TeamLine
import ai.uebox.rebox.data.RemoteTeam
import ai.uebox.rebox.data.FileRef
import ai.uebox.rebox.data.OutputRef
import ai.uebox.rebox.data.PlanItem
import android.content.ContentResolver
import android.util.Base64
import ai.uebox.rebox.data.ChatSettings
import ai.uebox.rebox.data.ContextUsage
import ai.uebox.rebox.data.TimelineItem
import ai.uebox.rebox.data.ModelRef
import ai.uebox.rebox.data.ProjectRef
import ai.uebox.rebox.data.RemoteOptions
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import ai.uebox.rebox.data.ChatSummary
import ai.uebox.rebox.data.Host
import ai.uebox.rebox.data.HostInfo
import ai.uebox.rebox.data.HostSecrets
import ai.uebox.rebox.data.HostStore
import ai.uebox.rebox.data.PairingLink
import ai.uebox.rebox.data.RunEvent
import ai.uebox.rebox.net.EventsHandle
import ai.uebox.rebox.net.EventsListener
import ai.uebox.rebox.net.RelayTransport
import ai.uebox.rebox.net.Route
import ai.uebox.rebox.net.RouteClosed
import ai.uebox.rebox.net.RouteTransport
import ai.uebox.rebox.net.RemoteApi
import ai.uebox.rebox.net.RemoteError
import ai.uebox.rebox.net.json
import kotlinx.serialization.json.JsonPrimitive
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

/**
 * 和当前这台电脑的连接。连不上时尽量说清是哪一头的事：
 * [NoNetwork] 手机没网，[HostOffline] 电脑没开或没连上中转，[Quota] 本月中转流量用完，
 * [Full] 这台电脑连着的手机到上限了；说不清的是 [Offline]。这几种都会自己接着重试。
 */
enum class LinkState { Idle, Connecting, Online, Offline, NoNetwork, HostOffline, Quota, Full, Unauthorized }

/** 一条对话在手机上的样子：盘上的消息 + 正在跑的那一轮 */
data class ChatState(
    val loaded: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    val pending: List<RunEvent> = emptyList(),
    val liveText: String = "",
    val liveTools: List<String> = emptyList(),
    val running: Boolean = false,
    val error: String? = null,
    /** 这条对话此刻的模型、审批档位等；还没取到是 null */
    val settings: ChatSettings? = null,
    /** 正在跑的这一轮按发生顺序：正文、工具、插话。插话要画在它发生的地方 */
    val liveParts: List<TimelineItem> = emptyList(),
    /** `/goal` 定下的目标；没有是 null */
    val goal: ai.uebox.rebox.data.GoalState? = null,
    /** 这一轮已经收到的最后一个序号 */
    val liveSeq: Long = 0,
    /** 团队模式的近况；这条对话没开过团队是 null */
    val team: RemoteTeam? = null,
    /** 队员刚做的几步，新的在后（最多留 40 条） */
    val teamFeed: List<TeamLine> = emptyList(),
    /** 正在跑的工具刚报的一行进度；换了工具或出了正文就清掉 */
    val liveNote: String? = null,
    /** Agent 列的步骤；没列过是空的 */
    val plan: List<PlanItem> = emptyList(),
    /** 还没跑完的工具个数：0 就是在想下一步。电脑不报工具结束时是 null */
    val toolsRunning: Int? = null,
)

/** 接上一个正文或工具事件。序号不比已有的大就是收过的，跳过 */
internal fun ChatState.applyLive(event: RunEvent): ChatState {
    val seq = event.seq
    if (seq != null && seq <= liveSeq) return this
    val next = if (seq != null) copy(liveSeq = seq) else this
    return when (event.type) {
        "text" -> {
            val text = event.text.orEmpty()
            next.copy(running = true, liveText = liveText + text, liveParts = liveParts.appendText(text), liveNote = null)
        }
        "tool" -> {
            val name = event.toolName.orEmpty()
            next.copy(
                running = true,
                liveTools = liveTools + name,
                liveParts = liveParts + TimelineItem("tool", name = name, target = event.target),
                liveNote = null,
                toolsRunning = toolsRunning?.plus(1),
            )
        }
        "tool-done" -> next.copy(
            toolsRunning = toolsRunning?.minus(1)?.coerceAtLeast(0),
            plan = event.plan ?: plan,
            liveNote = null,
        )
        // 答过的提问留在这一轮里：谁选了什么，卡片撤掉以后还看得到
        "question-settled" ->
            if (event.answered.isEmpty()) next
            else next.copy(liveParts = liveParts + TimelineItem("answer", answers = event.answered, auto = event.auto))
        "progress" -> next.copy(liveNote = progressNote(event.toolName, event.text))
        else -> next
    }
}

/** 工具进度里最新的一行。电脑有时在前面带上「工具名：」，去掉 */
internal fun progressNote(toolName: String?, text: String?): String? {
    val body = text.orEmpty().let { if (!toolName.isNullOrEmpty()) it.removePrefix("$toolName：").removePrefix("$toolName:") else it }
    return body.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }?.take(200)
}

/**
 * 提问的截止时刻换成手机的钟：两台设备的钟不一定对得上，电脑同时给了它发出时的时间 [RunEvent.now]，
 * 按「还剩多久」换算。电脑没给就原样用
 */
internal fun RunEvent.onLocalClock(localNow: Long = System.currentTimeMillis()): RunEvent {
    val deadline = autoAnswerAt ?: return this
    val sent = now ?: return this
    return copy(autoAnswerAt = localNow + (deadline - sent), now = null)
}

/** 跑完还没从电脑读回来的那条回复，id 用这个开头 */
const val LIVE_PREFIX = "live-"

/**
 * 这一轮结束：把正在显示的内容留成一条临时回复，不让它先消失、过一会儿再整段冒出来。
 * 盘上那条读回来时整个换掉。
 */
private fun ChatState.settled(): ChatState {
    if (!running && liveParts.isEmpty()) return this
    val text = liveParts.filter { it.kind == "text" }.joinToString("") { it.text.orEmpty() }
    val keep = text.isNotBlank() || liveTools.isNotEmpty()
    return copy(
        running = false,
        messages = if (keep) {
            messages + ChatMessage(
                id = LIVE_PREFIX + System.nanoTime(),
                role = "assistant",
                text = text,
                tools = liveTools,
                timeline = if (liveParts.any { it.kind == "steer" || it.kind == "answer" }) liveParts else emptyList(),
            )
        } else {
            messages
        },
        liveText = "",
        liveTools = emptyList(),
        liveParts = emptyList(),
        liveNote = null,
        plan = emptyList(),
        toolsRunning = null,
    )
}

private fun List<TimelineItem>.appendText(text: String): List<TimelineItem> {
    if (text.isEmpty()) return this
    val last = lastOrNull()
    return if (last?.kind == "text") dropLast(1) + last.copy(text = last.text.orEmpty() + text) else this + TimelineItem("text", text)
}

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
class Remote(
    private val store: HostStore,
    private val foreground: StateFlow<Boolean>,
    /** 手机现在用的网，见 [NetworkWatch]；没网是 null */
    private val network: StateFlow<String?>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _host = MutableStateFlow<Host?>(null)
    val host: StateFlow<Host?> = _host.asStateFlow()

    private val _link = MutableStateFlow(LinkState.Idle)
    val link: StateFlow<LinkState> = _link.asStateFlow()

    private val _options = MutableStateFlow<RemoteOptions?>(null)
    /** 模型、审批档位、项目的可选项；电脑太老不支持时一直是 null */
    val options: StateFlow<RemoteOptions?> = _options.asStateFlow()

    private val _features = MutableStateFlow<Set<String>>(emptySet())
    /** 电脑支持的可选能力（`settings`、`manage`、`media`…），见协议 3.1 */
    val features: StateFlow<Set<String>> = _features.asStateFlow()

    /** 图片缓存：键是 主机 + 对话 + 图编号 + 尺寸 */
    private val images = object : LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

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
    @Volatile private var api: RemoteApi? = null

    /** [api] 连的是哪台电脑。换电脑时先清 [api] 再改它，所以拿着旧 [api] 的回包对不上就知道过期了 */
    @Volatile private var apiHostId: String? = null
    private var secrets: HostSecrets? = null

    /** 推送连上（收到 ready）过几次 */
    @Volatile private var readies = 0
    @Volatile private var events: EventsHandle? = null
    private val eventsLock = Any()
    private var reconnectJob: Job? = null
    private var watchdog: Job? = null
    private var retry = 0
    private val reloadJobs = mutableMapOf<String, Job>()
    private val archiving = mutableMapOf<String, Job>()

    /** 后台提醒开着、或者界面在前台时才保持推送连接 */
    private val wantEvents = MutableStateFlow(false)

    init {
        scope.launch { store.collapseDuplicates() }
        scope.launch {
            combine(store.hosts, store.activeHostId) { hosts, active ->
                hosts.firstOrNull { it.id == active } ?: hosts.firstOrNull()
            }.distinctUntilChanged().collect { next ->
                val current = _host.value
                if (next != null && current != null && next.id == current.id && next.pairedAt == current.pairedAt) {
                    // 还是那次配对，只是电脑报的地址这类信息变了：连接不动，下次挑路用新地址
                    _host.value = next
                    transport?.updateLan(next.lanUrls)
                } else {
                    switchTo(next)
                }
            }
        }
        scope.launch {
            var wasForeground = false
            combine(foreground, store.backgroundAlerts) { fg, bg -> fg to bg }
                .distinctUntilChanged()
                .collect { (fg, bg) ->
                    val cameForward = fg && !wasForeground
                    wasForeground = fg
                    wantEvents.value = fg || bg
                    when {
                        !wantEvents.value -> disconnectEvents()
                        _host.value == null -> Unit
                        // 没连着（后台时收掉了，或者正等着下一次重试）：马上连，不等退避
                        events == null -> {
                            reconnectNow(hard = false)
                            verifyLink()
                        }
                        cameForward && _link.value == LinkState.Online -> {
                            refreshChats()
                            verifyLink()
                        }
                    }
                }
        }
        scope.launch {
            var last = network.value
            network.collectLatest { now ->
                // 换网时系统会连着报几次（先断、再连、再给地址），等它停下来再动
                delay(NETWORK_SETTLE_MS)
                if (now == last) return@collectLatest
                last = now
                if (_host.value == null) return@collectLatest
                if (now == null) {
                    // 没网了：旧连接留着也没用，收掉并说清原因。退避照常走，网一回来马上重连
                    disconnectEvents()
                    transport?.reset()
                    if (_link.value != LinkState.Unauthorized) _link.value = LinkState.NoNetwork
                    scheduleReconnect()
                } else {
                    reconnectNow(hard = true)
                }
            }
        }
    }

    private suspend fun switchTo(host: Host?) {
        disconnectEvents()
        // 先把旧电脑的接口摘掉：它还在路上的回包看到接口换了就作罢，不会记到新电脑头上
        api = null
        apiHostId = null
        secrets = null
        transport?.close()
        transport = null
        routeJob?.cancel()
        _route.value = null
        _options.value = null
        _features.value = emptySet()
        chatStates.clear()
        _chats.value = emptyList()
        _host.value = host
        if (host == null) {
            _link.value = LinkState.Idle
            return
        }
        val stored = store.secrets(host.id)
        secrets = stored
        val next = stored?.let {
            routesFor(host.lanUrls, host.relayOrigins, host.relayHostId, it.relayKey) { _host.value?.instance }
        }
        transport = next
        routeJob = next?.let { t -> scope.launch { t.route.collect { _route.value = it } } }
        apiHostId = host.id
        // 令牌是这台电脑的那份，不跟着之后换电脑变
        api = next?.let { RemoteApi(it) { stored.token } }
        if (next == null) {
            _link.value = LinkState.Unauthorized
            return
        }
        refreshChats()
        refreshCapabilities()
        if (wantEvents.value) connectEvents()
    }

    /** 问一下电脑支持哪些能力；支持设置就顺带把选项拉下来 */
    fun refreshCapabilities() {
        val api = api ?: return
        val hostId = apiHostId ?: return
        scope.launch {
            val info = runCatching { api.info() }.getOrNull() ?: return@launch
            if (this@Remote.api !== api) return@launch
            _features.value = info.features.toSet()
            rememberRoutes(hostId, info)
            if ("settings" in info.features) {
                runCatching { api.options() }.onSuccess { if (this@Remote.api === api) _options.value = it }
            }
        }
    }

    /** 电脑报了标识和现在的局域网地址：记到 [hostId] 那条上。电脑换了地址，下次就能直连到新地址 */
    private suspend fun rememberRoutes(hostId: String, info: HostInfo) {
        val reported = info.lan?.filter { LAN_ENDPOINT.matches(it) }?.map { "http://$it" }
        try {
            // 只换电脑自己报的那一份；配对时带来的地址（用户可能手改过）不动
            store.update(hostId) { host ->
                host.copy(instance = info.instance ?: host.instance, lanReported = reported ?: host.lanReported)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 写不下去（盘满了之类）不碍这次连接，下次连上再记
        }
    }

    // ── 配对 ──────────────────────────────────────────────────────────────

    /** 用配对链接换令牌、存好、切过去。失败抛 [RemoteError] 或网络异常 */
    suspend fun pair(link: PairingLink) {
        val relayOrigins = if (link.relayHostId != null) listOf(link.baseUrl) + link.relays else emptyList()
        val transport = routesFor(link.lan, relayOrigins, link.relayHostId, link.relayKey)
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
                relays = link.relays,
                instance = result.instance,
            )
            store.save(host, HostSecrets(result.token, link.relayKey))
        } finally {
            transport.close()
        }
    }

    private fun routesFor(
        lan: List<String>,
        relayOrigins: List<String>,
        relayHostId: String?,
        relayKey: String?,
        instance: () -> String? = { null },
    ): RouteTransport =
        RouteTransport(
            lanUrls = lan,
            relays = if (relayHostId != null && relayKey != null) {
                relayOrigins.map { origin -> { RelayTransport(origin, relayHostId, relayKey) } }
            } else {
                emptyList()
            },
            instance = instance,
        )

    private fun hostLabel(link: PairingLink): String =
        if (link.relayHostId != null) "Rebox" else link.baseUrl.substringAfter("://").substringBefore(':')

    private fun deviceName(): String =
        listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.distinct().joinToString(" ")
            .ifBlank { "Android" }

    // ── 列表与详情 ────────────────────────────────────────────────────────

    fun refreshChats() = refreshChats(announce = false)

    /** [announce]：断线重连后调。断开那会儿跑完的对话没收到推送，补一条提醒 */
    private fun refreshChats(announce: Boolean) {
        val api = api ?: return
        scope.launch {
            _chatsLoading.value = true
            try {
                val wasRunning = if (announce) _chats.value.filter { it.running }.map { it.id }.toSet() else emptySet()
                val list = api.chats()
                // 读的这会儿换了电脑：这份不是现在这台的
                if (this@Remote.api !== api) return@launch
                _chats.value = list
                list.filter { it.id in wasRunning && !it.running }.forEach { finished ->
                    val last = runCatching { api.chat(finished.id).messages.lastOrNull() }.getOrNull()
                    _alerts.tryEmit(Alert.Finished(finished.id, failed = last?.outcome == "error", message = null))
                }
                if (events == null) {
                    // 推送没连着却读通了：该连的话马上连（下拉刷新就等于手动重试），不该连就只标在线。
                    // 之前标着「令牌不认」的也一样：这次带着令牌读通了，说明令牌是好的
                    if (wantEvents.value) {
                        retry = 0
                        connectEvents()
                    } else {
                        _link.value = LinkState.Online
                    }
                }
            } catch (error: Exception) {
                if (this@Remote.api === api) onFailure(error)
            } finally {
                if (this@Remote.api === api) _chatsLoading.value = false
            }
        }
    }

    fun chat(chatId: String): StateFlow<ChatState> = stateOf(chatId).asStateFlow()

    private fun stateOf(chatId: String): MutableStateFlow<ChatState> =
        synchronized(chatStates) { chatStates.getOrPut(chatId) { MutableStateFlow(ChatState()) } }

    /** 读这条对话的团队；电脑不支持或没开过团队就什么都不做 */
    /** 重读这条对话的目标：进对话、一轮开始和结束时 */
    fun loadGoal(chatId: String) {
        val api = api ?: return
        if ("goal" !in features.value) return
        scope.launch {
            val goal = runCatching { api.goal(chatId) }.getOrElse { return@launch }
            stateOf(chatId).update { it.copy(goal = goal) }
        }
    }

    suspend fun diff(chatId: String, changeId: String): ai.uebox.rebox.data.FileDiff =
        withContext(Dispatchers.IO) { (api ?: throw RemoteError(0, "offline")).diff(chatId, changeId) }

    fun loadTeam(chatId: String) {
        val api = api ?: return
        if ("team" !in features.value) return
        scope.launch {
            val team = runCatching { api.team(chatId) }.getOrNull() ?: return@launch
            stateOf(chatId).update { it.copy(team = team) }
        }
    }

    /** 任务板一变电脑就推一次，几个人同时开工会连着来：合并成一次重读 */
    private fun scheduleTeamReload(chatId: String) {
        teamJobs[chatId]?.cancel()
        teamJobs[chatId] = scope.launch {
            delay(400)
            loadTeam(chatId)
        }
    }

    private val teamJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /** 队员交回的报告原文 */
    suspend fun teamReport(chatId: String, jobId: String): String? =
        runCatching { api?.teamReport(chatId, jobId) }.getOrNull()

    fun loadChat(chatId: String, attempt: Int = 0) {
        val api = api ?: return
        scope.launch {
            try {
                val detail = api.chat(chatId).let { it.copy(pending = it.pending.map { p -> p.onLocalClock() }) }
                if (this@Remote.api !== api) return@launch
                val last = detail.messages.lastOrNull()
                val typing = last?.status == "typing"
                val current = stateOf(chatId).value
                // 这一轮已经跑完、手机上留着临时回复，可盘上还是跑到一半的那份（电脑每 2 秒才落一次盘）：
                // 先不换，过一会儿再读，免得刚显示完的内容又缩回去
                if (current.messages.lastOrNull()?.id?.startsWith(LIVE_PREFIX) == true &&
                    !current.running && (typing || last?.role != "assistant") && attempt < 4
                ) {
                    delay(1_500)
                    loadChat(chatId, attempt + 1)
                    return@launch
                }
                val live = detail.live
                stateOf(chatId).update {
                    if (live != null) {
                        // 电脑给了这一轮到目前为止的样子：从它接上，再补上读的这会儿已经推过来的
                        val resumed = it.copy(
                            loaded = true,
                            messages = detail.messages,
                            pending = detail.pending,
                            running = true,
                            liveParts = live.parts,
                            liveText = live.parts.filter { p -> p.kind == "text" }.joinToString("") { p -> p.text.orEmpty() },
                            liveTools = live.parts.filter { p -> p.kind == "tool" }.mapNotNull { p -> p.name },
                            liveSeq = live.seq,
                            plan = live.plan,
                            toolsRunning = live.toolsRunning,
                            error = null,
                        )
                        recentEvents(chatId).filter { e -> (e.seq ?: 0) > live.seq }.fold(resumed) { state, e -> state.applyLive(e) }
                    } else {
                        it.copy(
                            loaded = true,
                            messages = detail.messages,
                            pending = detail.pending,
                            running = typing,
                            liveText = if (typing) it.liveText else "",
                            liveTools = if (typing) it.liveTools else emptyList(),
                            liveParts = if (typing) it.liveParts else emptyList(),
                            error = null,
                        )
                    }
                }
            } catch (error: Exception) {
                if (this@Remote.api !== api) return@launch
                stateOf(chatId).update { it.copy(loaded = true, error = error.message) }
                onFailure(error)
            }
        }
    }

    // ── 操作 ──────────────────────────────────────────────────────────────

    /**
     * 把一个附件分片传到电脑，回上传编号。[onProgress] 给 0..1。
     * 失败抛异常（[RemoteError] 带电脑给的错误码）。
     */
    suspend fun upload(resolver: ContentResolver, item: Attachment, onProgress: (Float) -> Unit): String = withContext(Dispatchers.IO) {
        val api = api ?: throw RemoteError(0, "offline")
        val source = uploadSource(resolver, item)
        if (source.size > MAX_UPLOAD_BYTES) throw RemoteError(413, "tooLarge")
        if (source.size <= 0) throw RemoteError(400, "empty")
        val id = api.uploadBegin(source.name, source.size, source.mime)
        val buffer = ByteArray(UPLOAD_CHUNK_BYTES)
        var sent = 0L
        var index = 0
        source.open().use { input ->
            while (true) {
                val read = input.readChunk(buffer)
                if (read <= 0) break
                api.uploadChunk(id, index++, Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP))
                sent += read
                onProgress((sent.toFloat() / source.size).coerceAtMost(1f))
            }
        }
        api.uploadFinish(id)
        id
    }

    /** 回 null 表示成功，否则是错误码 */
    suspend fun send(chatId: String, text: String, attachments: List<Attachment> = emptyList()): String? = act {
        val steered = it.send(chatId, text, attachments.mapNotNull { a -> a.uploadId })
        stateOf(chatId).update { state ->
            // 电脑说插进去了：画在这一轮里此刻的位置。否则就是新的一轮
            if (steered) return@update state.copy(running = true, liveParts = state.liveParts + TimelineItem("steer", text))
            state.copy(
                messages = state.messages + localUserMessage(text, attachments),
                running = true,
                liveText = "",
                liveTools = emptyList(),
                liveParts = emptyList(),
            )
        }
    }

    suspend fun newChat(
        text: String,
        model: ModelRef? = null,
        approvalMode: String? = null,
        project: ProjectRef? = null,
        attachments: List<Attachment> = emptyList(),
    ): Result<String> = runCatching {
        val chatId = api?.newChat(text, model, approvalMode, project, attachments.mapNotNull { it.uploadId }) ?: error("offline")
        stateOf(chatId).value = ChatState(
            loaded = true,
            messages = listOf(localUserMessage(text, attachments)),
            running = true,
        )
        val title = text.ifBlank { attachments.firstOrNull()?.name.orEmpty() }
        _chats.update { list ->
            listOf(ChatSummary(id = chatId, title = title.take(20), updatedAt = System.currentTimeMillis(), running = true)) + list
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

    /** 用户开始答这一问了：让电脑撤掉自动作答。没送到就留着倒计时，下次点选项再发 */
    fun holdQuestion(chatId: String, toolCallId: String) {
        val api = api ?: return
        // 电脑确认撤掉了才收起倒计时：没送到的话它到点照样会选，卡片上得一直看得到
        scope.launch {
            runCatching { api.answer(chatId, toolCallId, "hold", null) }.onSuccess {
                stateOf(chatId).update { it.copy(pending = it.pending.map { p -> if (p.toolCallId == toolCallId) p.copy(autoAnswerAt = null) else p }) }
            }
        }
    }

    /** 压缩这条对话的上下文；成功后面板上的用量跟着变 */
    suspend fun compact(chatId: String): String? = act { api ->
        val result = api.compact(chatId)
        stateOf(chatId).update { state ->
            state.copy(settings = state.settings?.copy(contextUsage = ContextUsage(result.tokensAfter, result.contextWindow)))
        }
    }

    // ── 回退 ──────────────────────────────────────────────────────────────

    /** 重新生成这条回复：手机上先把它和之后的都收掉，等新的一轮流过来 */
    suspend fun regenerate(chatId: String, messageId: String): String? = act { api ->
        api.regenerate(chatId, messageId)
        stateOf(chatId).update { state ->
            val index = state.messages.indexOfFirst { it.id == messageId }
            state.copy(
                messages = if (index >= 0) state.messages.take(index) else state.messages,
                running = true,
                liveText = "",
                liveTools = emptyList(),
                liveParts = emptyList(),
            )
        }
    }

    /** 改了这句再发：这句和之后的都换掉 */
    suspend fun edit(chatId: String, messageId: String, text: String): String? = act { api ->
        api.edit(chatId, messageId, text)
        stateOf(chatId).update { state ->
            val index = state.messages.indexOfFirst { it.id == messageId }
            val kept = if (index >= 0) state.messages.take(index) else state.messages
            state.copy(
                messages = kept + ChatMessage(id = "local-${System.nanoTime()}", role = "user", text = text),
                running = true,
                liveText = "",
                liveTools = emptyList(),
                liveParts = emptyList(),
            )
        }
    }

    // ── 设置 ──────────────────────────────────────────────────────────────

    fun loadSettings(chatId: String) {
        val api = api ?: return
        if ("settings" !in _features.value) return
        scope.launch {
            runCatching { api.settings(chatId) }.onSuccess { settings ->
                stateOf(chatId).update { it.copy(settings = settings) }
            }
        }
    }

    /** 改模型、思考档位或审批档位。先在手机上改掉，桌面没改成再拉回来 */
    suspend fun setSettings(
        chatId: String,
        model: ModelRef? = null,
        approvalMode: String? = null,
        thinkingLevel: String? = null,
    ): String? {
        val state = stateOf(chatId)
        state.value.settings?.let { current ->
            state.update {
                it.copy(
                    settings = current.copy(
                        model = model ?: current.model,
                        approvalMode = approvalMode ?: current.approvalMode,
                        thinkingLevel = thinkingLevel ?: current.thinkingLevel,
                    ),
                )
            }
        }
        val error = act { it.setSettings(chatId, model, approvalMode, thinkingLevel) }
        loadSettings(chatId)
        return error
    }

    fun reloadOptions() {
        val api = api ?: return
        if ("settings" !in _features.value) return
        scope.launch { runCatching { api.options() }.onSuccess { _options.value = it } }
    }

    // ── 管理对话 ──────────────────────────────────────────────────────────

    suspend fun rename(chatId: String, title: String): String? {
        _chats.update { list -> list.map { if (it.id == chatId) it.copy(title = title) else it } }
        return act { it.rename(chatId, title) }.also { refreshChats() }
    }

    suspend fun pin(chatId: String, pinned: Boolean): String? {
        _chats.update { list -> sortChats(list.map { if (it.id == chatId) it.copy(pinned = pinned) else it }) }
        return act { it.pin(chatId, pinned) }.also { refreshChats() }
    }

    /** 归档请求放在自己的作用域里跑：离开列表页不会被掐断，撤销时也能等它先到电脑 */
    fun archive(chatId: String) {
        val chat = _chats.value.firstOrNull { it.id == chatId }
        _chats.update { list -> list.filterNot { it.id == chatId } }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (act { it.archive(chatId) } != null && chat != null) {
                _chats.update { list -> if (list.any { it.id == chatId }) list else sortChats(list + chat) }
            }
        }
        synchronized(archiving) { archiving[chatId] = job }
        job.invokeOnCompletion { synchronized(archiving) { archiving.remove(chatId, job) } }
        job.start()
    }

    /** 撤销归档：放回列表，再按桌面的排序刷一遍。归档时电脑顺手取消了置顶，这里也放回去 */
    suspend fun unarchive(chat: ChatSummary): String? {
        _chats.update { list -> sortChats(list.filterNot { it.id == chat.id } + chat) }
        // 归档还没到电脑就发撤销，两个请求可能反着到，最后还是归档的
        synchronized(archiving) { archiving[chat.id] }?.join()
        return act {
            it.archive(chat.id, archived = false)
            if (chat.pinned) it.pin(chat.id, true)
        }.also { refreshChats() }
    }

    /**
     * 把一张图的原图下到 [dir]，回本机文件。电脑太老没有原图接口时退回 1280 的大图。
     * 经中转没订阅时抛 [RemoteError]（402）。
     */
    suspend fun downloadImage(chatId: String, mediaId: String, dir: java.io.File): java.io.File = withContext(Dispatchers.IO) {
        val api = api ?: throw RemoteError(0, "offline")
        val out = java.io.ByteArrayOutputStream()
        var part = 0
        while (true) {
            val bytes = api.mediaOriginalPart(chatId, mediaId, part++) ?: break
            out.write(bytes)
            if (bytes.size < 512 * 1024) break
        }
        val data = if (out.size() > 0) out.toByteArray() else api.image(chatId, mediaId, full = true) ?: throw RemoteError(404, "notFound")
        val folder = java.io.File(dir, "images").apply { mkdirs() }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date())
        val file = java.io.File(folder, "rebox-$stamp-${mediaId.replace('.', '-')}.${imageExtension(data.copyOf(minOf(16, data.size)))}")
        file.writeBytes(data)
        file
    }

    /**
     * 把工具产出的音频、视频、模型下到 [dir]，回本机文件。下过的（大小对得上）直接用。
     * [onProgress] 给 0..1。
     */
    suspend fun download(chatId: String, output: OutputRef, dir: java.io.File, onProgress: (Float) -> Unit): java.io.File =
        withContext(Dispatchers.IO) {
            val api = api ?: throw RemoteError(0, "offline")
            val safe = output.name.replace(Regex("""[\\/:*?"<>|]"""), "_")
            val folder = java.io.File(dir, "${chatId.hashCode().toUInt()}-${output.id}").apply { mkdirs() }
            val target = java.io.File(folder, safe)
            if (target.exists() && target.length() == output.size && output.size > 0) return@withContext target
            val partial = java.io.File(folder, "$safe.part")
            partial.outputStream().use { out ->
                var part = 0
                var received = 0L
                while (true) {
                    val bytes = api.outputPart(chatId, output.id, part++) ?: break
                    if (bytes.isEmpty()) break
                    out.write(bytes)
                    received += bytes.size
                    if (output.size > 0) onProgress((received.toFloat() / output.size).coerceAtMost(1f))
                    if (output.size in 1..received) break
                }
            }
            if (partial.length() == 0L) throw RemoteError(404, "notFound")
            partial.renameTo(target)
            target
        }

    suspend fun delete(chatId: String): String? {
        val before = _chats.value
        _chats.update { list -> list.filterNot { it.id == chatId } }
        return act { it.delete(chatId) }.also { if (it != null) _chats.value = before }
    }

    private fun sortChats(list: List<ChatSummary>) =
        list.sortedWith(compareByDescending<ChatSummary> { it.pinned }.thenByDescending { it.updatedAt })

    // ── 图片 ──────────────────────────────────────────────────────────────

    /** 工具产出的图，解码好的。拿不到回 null */
    suspend fun image(chatId: String, mediaId: String, full: Boolean): ImageBitmap? {
        val key = "${_host.value?.id}|$chatId|$mediaId|$full"
        images.get(key)?.let { return it }
        // 读包体和解码都放到 IO 线程：调用方在界面线程上
        val bitmap = withContext(Dispatchers.IO) {
            val bytes = runCatching { api?.image(chatId, mediaId, full) }.getOrNull() ?: return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        } ?: return null
        images.put(key, bitmap)
        return bitmap
    }

    private fun localUserMessage(text: String, attachments: List<Attachment>) = ChatMessage(
        id = "local-${System.nanoTime()}",
        role = "user",
        text = text,
        files = attachments.filterNot { it.isImage }.map { FileRef(it.name, fileKind(it.name)) },
        localImages = attachments.filter { it.isImage }.map { it.uri.toString() },
    )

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
        if (error is RemoteError && error.unauthorized) {
            _link.value = LinkState.Unauthorized
        } else if (error is IOException && events == null && _link.value == LinkState.Online) {
            // 推送没连着时（后台提醒关着、人在后台）靠请求的成败知道还连不连得上
            _link.value = offlineState((error as? RouteClosed)?.code ?: 1006)
        }
    }

    private fun offlineState(code: Int): LinkState = when {
        network.value == null -> LinkState.NoNetwork
        code == 4404 -> LinkState.HostOffline
        code == 4402 -> LinkState.Quota
        code == 4029 -> LinkState.Full
        else -> LinkState.Offline
    }

    // ── 推送 ──────────────────────────────────────────────────────────────

    private fun connectEvents() {
        val transport = transport ?: return
        val token = secrets?.token ?: return
        // 回前台、换网、退避到点可能同时来：一次只开一条，回调里也只认现在这条
        synchronized(eventsLock) {
            if (events != null) return
            _link.value = LinkState.Connecting
            val listener = object : EventsListener {
                var handle: EventsHandle? = null

                private fun mine(): EventsHandle? = synchronized(eventsLock) { handle?.takeIf { events === it } }

                override fun onOpen() {
                    mine()?.send("""{"type":"auth","token":${JsonPrimitive(token)}}""")
                }

                override fun onMessage(text: String) {
                    if (mine() == null) return
                    val event = runCatching { json.decodeFromString<RunEvent>(text) }.getOrNull() ?: return
                    onEvent(event)
                }

                override fun onClosed(code: Int) {
                    synchronized(eventsLock) {
                        if (handle == null || events !== handle) return
                        events = null
                    }
                    watchdog?.cancel()
                    if (code == 4003) {
                        _link.value = LinkState.Unauthorized
                        return
                    }
                    _link.value = offlineState(code)
                    scheduleReconnect()
                }
            }
            val answeredBefore = transport.answered()
            val handle = transport.openEvents(listener)
            listener.handle = handle
            events = handle
            watchdog?.cancel()
            watchdog = scope.launch {
                delay(CONNECT_TIMEOUT_MS)
                // 一直等不到 ready（帧丢了、电脑那头卡住）：别一直挂着「连接中」，换条路再来
                val stuck = synchronized(eventsLock) {
                    (events === handle && _link.value == LinkState.Connecting).also { if (it) events = null }
                }
                if (!stuck) return@launch
                handle.close()
                // 这么久里路上一个回音都没有：当它断了。有请求答上来过就只是推送没连上，在传的东西不打断
                if (transport.answered() == answeredBefore) transport.reset() else transport.refresh()
                _link.value = offlineState(1006)
                scheduleReconnect()
            }
        }
    }

    private fun disconnectEvents() {
        reconnectJob?.cancel()
        watchdog?.cancel()
        val handle = synchronized(eventsLock) { events.also { events = null } }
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

    /**
     * 马上重新连一遍，不等退避。[hard]：手机换了网，旧的路肯定不通，上面在等的请求也一并断掉。
     * 否则（回到前台、问了没回音）只是可能不通：路空着才重新挑，传到一半的文件不打断。
     */
    private fun reconnectNow(hard: Boolean) {
        val transport = transport ?: return
        if (hard) transport.reset() else transport.refresh()
        if (_link.value == LinkState.Unauthorized) {
            // 电脑说过令牌不认，不反复去撞。带着令牌读一次：读通了说明令牌是好的
            // （电脑刚启动时会误报一次），[refreshChats] 会接着把推送连上
            refreshChats()
            return
        }
        retry = 0
        disconnectEvents()
        if (wantEvents.value) connectEvents()
    }

    /**
     * 回到前台时看着还连着，不一定真连着：系统可能把进程冻过、把网断过，要等心跳超时才报错。
     * 问一句最轻的，几秒没回音就当它断了，连在等的请求一起断掉重来。
     *
     * 路上还有别的请求在等时多给一阵：可能只是在传大文件，这一问排在它后面。这期间有任何一个请求答上来、
     * 或者推送连上了，路就是好的；一个都没有才断。
     */
    private fun verifyLink() {
        val api = api ?: return
        val transport = transport ?: return
        val answeredBefore = transport.answered()
        val readiesBefore = readies
        scope.launch {
            val answer = withTimeoutOrNull(VERIFY_TIMEOUT_MS) {
                try {
                    api.info()
                    true
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    false
                }
            }
            // 答了；或者明确失败了，那条路已经作废，推送会自己重连
            if (answer != null) return@launch
            val quiet = { transport.answered() == answeredBefore && readies == readiesBefore }
            var waited = VERIFY_TIMEOUT_MS
            while (waited < STALL_TIMEOUT_MS && transport.inFlight() > 0 && quiet()) {
                delay(1_000)
                waited += 1_000
            }
            if (this@Remote.api === api && quiet() && _link.value != LinkState.Unauthorized) reconnectNow(hard = true)
        }
    }

    private fun onEvent(event: RunEvent) {
        if (event.type == "ready") {
            retry = 0
            readies += 1
            watchdog?.cancel()
            _link.value = LinkState.Online
            // 断开期间推过的都没收到：打开过的对话重新读一遍，正在跑的从电脑给的进度接上
            val open = synchronized(chatStates) { chatStates.filterValues { it.value.loaded }.keys.toList() }
            open.forEach { loadChat(it) }
            refreshChats(announce = true)
            // 电脑的局域网地址、中转档位可能变了
            refreshCapabilities()
            return
        }
        val chatId = event.chatId ?: return
        val state = stateOf(chatId)
        when (event.type) {
            "started" -> {
                recentEvents(chatId).clear()
                state.update {
                    it.copy(
                        running = true,
                        liveText = "",
                        liveTools = emptyList(),
                        liveParts = emptyList(),
                        liveNote = null,
                        plan = emptyList(),
                        // 电脑会报工具结束才数得出来；不报就一直不知道
                        toolsRunning = if ("toolDone" in _features.value) 0 else null,
                        liveSeq = event.seq ?: 0,
                    )
                }
                markRunning(chatId, true)
                loadGoal(chatId)
            }
            "text", "tool", "tool-done" -> {
                remember(chatId, event)
                state.update { it.applyLive(event) }
            }
            "progress" -> state.update { it.applyLive(event) }
            "team" -> scheduleTeamReload(chatId)
            "team-activity" -> {
                val member = event.member ?: return
                val text = event.text ?: return
                state.update { s ->
                    val line = TeamLine(member, text, event.at ?: System.currentTimeMillis())
                    s.copy(
                        teamFeed = (s.teamFeed + line).takeLast(40),
                        // 先在手机上把这个人标成在干活，等重读的那份到了再以它为准
                        team = s.team?.let { team ->
                            team.copy(
                                members = team.members.map { m ->
                                    if (m.name.equals(member, ignoreCase = true)) m.copy(status = "working", activity = text) else m
                                },
                            )
                        },
                    )
                }
            }
            "approval" -> {
                state.update { it.copy(pending = it.pending.filterNot { p -> p.toolCallId == event.toolCallId } + event) }
                _alerts.tryEmit(Alert.Approval(chatId, event))
            }
            "question" -> {
                val asked = event.onLocalClock()
                state.update { it.copy(pending = it.pending.filterNot { p -> p.toolCallId == event.toolCallId } + asked) }
                _alerts.tryEmit(Alert.Question(chatId, asked))
            }
            "question-held" -> {
                val id = event.toolCallId ?: return
                state.update { it.copy(pending = it.pending.map { p -> if (p.toolCallId == id) p.copy(autoAnswerAt = null) else p }) }
            }
            "approval-settled", "question-settled" -> {
                val id = event.toolCallId ?: return
                if (event.type == "question-settled") remember(chatId, event)
                state.update { it.applyLive(event).copy(pending = it.pending.filterNot { p -> p.toolCallId == id }) }
                _alerts.tryEmit(Alert.Settled(chatId, id))
            }
            "done", "stopped", "error" -> {
                state.update { it.settled().copy(pending = emptyList()) }
                _alerts.tryEmit(Alert.Finished(chatId, failed = event.type == "error", message = event.message))
                scheduleReload(chatId)
            }
            "released" -> {
                state.update { it.settled() }
                markRunning(chatId, false)
                loadGoal(chatId)
                scheduleReload(chatId)
            }
        }
    }

    /** 每条对话最近收到的正文、工具事件：读对话的那一会儿推过来的，读完要补上 */
    private val recent = mutableMapOf<String, ArrayDeque<RunEvent>>()

    private fun recentEvents(chatId: String): ArrayDeque<RunEvent> =
        synchronized(recent) { recent.getOrPut(chatId) { ArrayDeque() } }

    private fun remember(chatId: String, event: RunEvent) {
        val list = recentEvents(chatId)
        synchronized(list) {
            list.addLast(event)
            while (list.size > 200) list.removeFirst()
        }
    }

    private fun markRunning(chatId: String, running: Boolean) {
        _chats.update { list -> list.map { if (it.id == chatId) it.copy(running = running) else it } }
    }

    /** 桌面端每 2 秒落一次盘，跑完等它写完再读 */
    private fun scheduleReload(chatId: String) {
        reloadJobs[chatId]?.cancel()
        scheduleTeamReload(chatId)
        reloadJobs[chatId] = scope.launch {
            delay(2_500)
            loadChat(chatId)
            refreshChats()
        }
    }

    // ── 主机管理 ──────────────────────────────────────────────────────────

    fun switchHost(hostId: String) = scope.launch { store.setActive(hostId) }

    private companion object {
        const val NETWORK_SETTLE_MS = 400L
        const val CONNECT_TIMEOUT_MS = 25_000L
        const val VERIFY_TIMEOUT_MS = 5_000L

        /** 路上有请求在等时，最多等这么久没有任何回音就当它断了 */
        const val STALL_TIMEOUT_MS = 15_000L

        /** 电脑报的局域网地址：`地址:端口` */
        val LAN_ENDPOINT = Regex("""\d{1,3}(\.\d{1,3}){3}:\d{1,5}""")
    }

    fun forget(hostId: String) = scope.launch { store.remove(hostId) }
}
