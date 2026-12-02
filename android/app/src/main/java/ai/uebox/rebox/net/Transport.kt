package ai.uebox.rebox.net

import ai.uebox.rebox.data.RelayFrame
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 一次请求的结果。回的是图、音视频这类二进制时 [bytes] 有值、[body] 为空 */
class HttpResult(val status: Int, val body: String, val bytes: ByteArray? = null)

interface EventsListener {
    fun onOpen()
    fun onMessage(text: String)
    fun onClosed(code: Int)
}

interface EventsHandle {
    fun send(text: String)
    fun close()
}

/**
 * 到一台桌面端的连接。局域网直连和经中转两种实现，上面的 [RemoteApi] 不用管走的是哪条。
 *
 * [close] 之后这条连接上的一切都算断了：等着回包的请求抛 [IOException]，开着的推送收到 `onClosed`。
 */
interface Transport {
    suspend fun request(method: String, path: String, body: String?, token: String?): HttpResult
    fun openEvents(listener: EventsListener): EventsHandle
    fun close()
}

/**
 * 连接断了，带着对方给的关闭码：`4404` 电脑不在线、`4402` 本月中转流量用完、`4029` 连着的手机太多，
 * 其余是 `1006`。界面据此说清是哪一头的事。
 */
class RouteClosed(val code: Int) : IOException("closed ($code)")

internal val sharedHttp: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
}

internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }

private val JSON_TYPE = "application/json".toMediaType()

/** 协程取消时把请求也取消掉 */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
    })
}

private fun wsUrl(base: String, path: String): String =
    base.replaceFirst(Regex("^http"), "ws").trimEnd('/') + path

/** 局域网直连：普通 HTTP + WebSocket */
class LanTransport(private val baseUrl: String, private val client: OkHttpClient = sharedHttp) : Transport {
    private val streams = CopyOnWriteArraySet<Stream>()

    override suspend fun request(method: String, path: String, body: String?, token: String?): HttpResult {
        val builder = Request.Builder().url(baseUrl.trimEnd('/') + path)
        token?.let { builder.header("Authorization", "Bearer $it") }
        if (method == "POST") builder.post((body ?: "{}").toRequestBody(JSON_TYPE)) else builder.get()
        client.newCall(builder.build()).await().use { response ->
            val type = response.header("Content-Type").orEmpty()
            // 和中转那边同一个认法：不是 JSON、文本的都当二进制（图、音视频、模型）
            return if (type.isNotEmpty() && !Regex("json|text").containsMatchIn(type)) {
                HttpResult(response.code, "", response.body.bytes())
            } else {
                HttpResult(response.code, response.body.string())
            }
        }
    }

    /** 一条推送。结束只报一次：对方关、连接断、这边整条路作废，谁先到算谁的 */
    private inner class Stream(private val listener: EventsListener) : WebSocketListener() {
        @Volatile var socket: WebSocket? = null
        private val done = AtomicBoolean(false)

        fun finish(code: Int) {
            if (!done.compareAndSet(false, true)) return
            streams.remove(this)
            listener.onClosed(code)
        }

        /** 上面自己不要了：不再回调 */
        fun detach() {
            done.set(true)
            streams.remove(this)
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!done.get()) listener.onOpen()
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!done.get()) listener.onMessage(text)
        }

        // 对方先关的时候 OkHttp 只调这个，要这边也关一下才会走到 onClosed。
        // 不接的话关闭码（令牌失效是 4003）收不到，连接半开着挂到心跳超时
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            finish(code)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish(code)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = finish(1006)
    }

    override fun openEvents(listener: EventsListener): EventsHandle {
        val stream = Stream(listener)
        streams += stream
        stream.socket = client.newWebSocket(Request.Builder().url(wsUrl(baseUrl, "/rc/events")).build(), stream)
        return object : EventsHandle {
            override fun send(text: String) {
                stream.socket?.send(text)
            }

            override fun close() {
                stream.detach()
                stream.socket?.close(1000, null)
            }
        }
    }

    override fun close() {
        streams.toList().forEach { stream ->
            stream.socket?.cancel()
            stream.finish(1006)
        }
    }
}

/**
 * 经中转：一条加密的 WebSocket 上复用请求和推送。
 *
 * 通道开头桌面端先发 `hello` 带 nonce，之后这边每帧都带上 nonce 和递增的序号；
 * 收到的帧序号必须递增，否则丢掉（防中转重放）。
 */
class RelayTransport(
    baseUrl: String,
    private val hostId: String,
    relayKey: String,
    private val client: OkHttpClient = sharedHttp,
) : Transport {
    private val url = wsUrl(baseUrl, "/relay/c/$hostId")
    private val crypto = RelayCrypto(relayKey, hostId)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectLock = Mutex()
    private val sendLock = Any()
    private val nextId = AtomicLong(1)
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<HttpResult>>()
    private val events = AtomicReference<EventsListener?>(null)

    @Volatile private var channel: Channel? = null

    /** [close] 过了：不再新开连接 */
    @Volatile private var closed = false

    /** 一条到中转的连接。断了就整条作废，下次用的时候新开一条 */
    private inner class Channel : WebSocketListener() {
        val hello = CompletableDeferred<Unit>()
        @Volatile var socket: WebSocket? = null
        @Volatile var nonce = ""
        var outSeq = 0L
        private var inSeq = 0L

        override fun onMessage(webSocket: WebSocket, text: String) {
            val plain = crypto.open(text) ?: return
            val frame = runCatching { json.decodeFromString<RelayFrame>(plain) }.getOrNull() ?: return
            if (frame.seq <= inSeq) return
            inSeq = frame.seq
            when (frame.kind) {
                "hello" -> {
                    nonce = frame.nonce.orEmpty()
                    hello.complete(Unit)
                }
                "res" -> waiting.remove(frame.id)?.complete(
                    if (frame.encoding == "base64") {
                        HttpResult(frame.status, "", Base64.decode(frame.body.orEmpty(), Base64.DEFAULT))
                    } else {
                        HttpResult(frame.status, frame.body.orEmpty())
                    },
                )
                "ws-msg" -> frame.data?.let { data -> events.get()?.onMessage(data) }
                // 电脑那头把推送关了（令牌失效之类）；这条通道本身还能用
                "ws-close" -> events.getAndSet(null)?.onClosed(frame.code)
            }
        }

        // 中转先关的时候（电脑不在线 4404、流量用完 4402、手机太多 4029）OkHttp 只调这个。
        // 不接的话收不到关闭码，只能干等 hello 超时
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            drop(this, code)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = drop(this, code)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = drop(this, 1006)
    }

    /** 这条连接作废：等着的请求都失败，开着的推送收到关闭码。只对当前那条生效，重复调没事 */
    private fun drop(target: Channel, code: Int) {
        synchronized(sendLock) {
            if (channel !== target) return
            channel = null
        }
        target.socket?.cancel()
        val error = RouteClosed(if (code in RELAY_CODES) code else 1006)
        target.hello.completeExceptionally(error)
        waiting.values.toList().forEach { it.completeExceptionally(error) }
        waiting.clear()
        events.getAndSet(null)?.onClosed(error.code)
    }

    private suspend fun ensureOpen(): Channel {
        val current = connectLock.withLock {
            if (closed) throw RouteClosed(1006)
            channel ?: Channel().also { fresh ->
                channel = fresh
                fresh.socket = client.newWebSocket(Request.Builder().url(url).build(), fresh)
                // 建到一半时被 close 了：close 那边可能没看到这条连接，这里自己收掉，不然它一直占着名额
                if (closed) {
                    fresh.socket?.cancel()
                    drop(fresh, 1006)
                    throw RouteClosed(1006)
                }
            }
        }
        // 只认自己这个超时：外面取消（比如几台中转比快、这台输了）照常往外抛，不动这条连接
        val opened = withTimeoutOrNull(HELLO_TIMEOUT_MS) {
            current.hello.await()
            true
        }
        if (opened == null) {
            drop(current, 1006)
            throw SocketTimeoutException("relay hello timeout")
        }
        return current
    }

    private fun send(frame: RelayFrame) {
        synchronized(sendLock) {
            val current = channel ?: throw RouteClosed(1006)
            val socket = current.socket ?: throw RouteClosed(1006)
            val sealed = crypto.seal(
                json.encodeToString(RelayFrame.serializer(), frame.copy(nonce = current.nonce, seq = ++current.outSeq)),
            )
            if (!socket.send(sealed)) throw IOException("relay send failed")
        }
    }

    override suspend fun request(method: String, path: String, body: String?, token: String?): HttpResult {
        ensureOpen()
        val id = nextId.getAndIncrement().toString()
        val result = CompletableDeferred<HttpResult>()
        waiting[id] = result
        try {
            send(
                RelayFrame(
                    kind = "req",
                    id = id,
                    method = method,
                    path = path,
                    headers = token?.let { mapOf("authorization" to "Bearer $it") } ?: emptyMap(),
                    body = body,
                ),
            )
            // 超时要报成 IOException：上面据此把这条路作废重挑。withTimeout 抛的是取消，会被当成「没事」
            return withTimeoutOrNull(REQUEST_TIMEOUT_MS) { result.await() }
                ?: throw SocketTimeoutException("relay request timeout")
        } finally {
            waiting.remove(id)
        }
    }

    override fun openEvents(listener: EventsListener): EventsHandle {
        events.set(listener)
        scope.launch {
            try {
                ensureOpen()
                // 还没连上就被上面收掉了：不用再开
                if (events.get() !== listener) return@launch
                send(RelayFrame(kind = "ws-open"))
                listener.onOpen()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // drop 已经报过的话这里就不是它的了
                if (events.compareAndSet(listener, null)) listener.onClosed((error as? RouteClosed)?.code ?: 1006)
            }
        }
        return object : EventsHandle {
            override fun send(text: String) {
                runCatching { this@RelayTransport.send(RelayFrame(kind = "ws-send", data = text)) }
            }

            override fun close() {
                events.compareAndSet(listener, null)
            }
        }
    }

    override fun close() {
        closed = true
        channel?.let { drop(it, 1006) }
    }

    private companion object {
        const val HELLO_TIMEOUT_MS = 15_000L
        const val REQUEST_TIMEOUT_MS = 30_000L

        /** 中转给的、要让上面知道的关闭码 */
        val RELAY_CODES = setOf(4404, 4402, 4029)
    }
}
