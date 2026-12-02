package ai.uebox.rebox.core

import ai.uebox.rebox.data.ChatMessage
import ai.uebox.rebox.data.TeamLine
import ai.uebox.rebox.data.RemoteTeam
import ai.uebox.rebox.data.FileRef
import ai.uebox.rebox.data.OutputRef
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
import kotlinx.coroutines.withContext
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
)

/** 接上一个正文或工具事件。序号不比已有的大就是收过的，跳过 */
private fun ChatState.applyLive(event: RunEvent): ChatState {
    val seq = event.seq
    if (seq != null && seq <= liveSeq) return this
    val next = if (seq != null) copy(liveSeq = seq) else this
    return when (event.type) {
        "text" -> {
            val text = event.text.orEmpty()
            next.copy(running = true, liveText = liveText + text, liveParts = liveParts.appendText(text))
        }
        "tool" -> {
            val name = event.toolName.orEmpty()
            next.copy(running = true, liveTools = liveTools + name, liveParts = liveParts + TimelineItem("tool", name = name))
        }
        else -> next
    }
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
                timeline = if (liveParts.any { it.kind == "steer" }) liveParts else emptyList(),
            )
        } else {
            messages
        },
        liveText = "",
        liveTools = emptyList(),
        liveParts = emptyList(),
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
class Remote(private val store: HostStore, private val foreground: StateFlow<Boolean>) {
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
    private var api: RemoteApi? = null
    private var secrets: HostSecrets? = null
    private var events: EventsHandle? = null
    private var reconnectJob: Job? = null
    private var retry = 0
    private val reloadJobs = mutableMapOf<String, Job>()

    /** 后台提醒开着、或者界面在前台时才保持推送连接 */
    private val wantEvents = MutableStateFlow(false)

    init {
        scope.launch { store.collapseDuplicates() }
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
        _options.value = null
        _features.value = emptySet()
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
        val next = stored?.let { routesFor(host.lanUrls, host.relayOrigins, host.relayHostId, it.relayKey) }
        transport = next
        routeJob?.cancel()
        routeJob = next?.let { t -> scope.launch { t.route.collect { _route.value = it } } }
        api = next?.let { RemoteApi(it) { secrets?.token } }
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
        scope.launch {
            val info = runCatching { api.info() }.getOrNull() ?: return@launch
            _features.value = info.features.toSet()
            if ("settings" in info.features) {
                runCatching { api.options() }.onSuccess { _options.value = it }
            }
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
            )
            store.save(host, HostSecrets(result.token, link.relayKey))
        } finally {
            transport.close()
        }
    }

    private fun routesFor(lan: List<String>, relayOrigins: List<String>, relayHostId: String?, relayKey: String?): RouteTransport =
        RouteTransport(
            lanUrls = lan,
            relays = if (relayHostId != null && relayKey != null) {
                relayOrigins.map { origin -> { RelayTransport(origin, relayHostId, relayKey) } }
            } else {
                emptyList()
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
                val detail = api.chat(chatId)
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

    suspend fun archive(chatId: String): String? {
        val before = _chats.value
        _chats.update { list -> list.filterNot { it.id == chatId } }
        return act { it.archive(chatId) }.also { if (it != null) _chats.value = before }
    }

    /** 撤销归档：放回列表，再按桌面的排序刷一遍。归档时电脑顺手取消了置顶，这里也放回去 */
    suspend fun unarchive(chat: ChatSummary): String? {
        _chats.update { list -> sortChats(list + chat) }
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
            // 断开期间推过的都没收到：打开过的对话重新读一遍，正在跑的从电脑给的进度接上
            val open = synchronized(chatStates) { chatStates.filterValues { it.value.loaded }.keys.toList() }
            open.forEach { loadChat(it) }
            refreshChats()
            return
        }
        val chatId = event.chatId ?: return
        val state = stateOf(chatId)
        when (event.type) {
            "started" -> {
                recentEvents(chatId).clear()
                state.update {
                    it.copy(running = true, liveText = "", liveTools = emptyList(), liveParts = emptyList(), liveSeq = event.seq ?: 0)
                }
                markRunning(chatId, true)
                loadGoal(chatId)
            }
            "text", "tool" -> {
                remember(chatId, event)
                state.update { it.applyLive(event) }
            }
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
                state.update { it.copy(pending = it.pending.filterNot { p -> p.toolCallId == event.toolCallId } + event) }
                _alerts.tryEmit(Alert.Question(chatId, event))
            }
            "approval-settled", "question-settled" -> {
                val id = event.toolCallId ?: return
                state.update { it.copy(pending = it.pending.filterNot { p -> p.toolCallId == id }) }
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

    fun forget(hostId: String) = scope.launch { store.remove(hostId) }
}
