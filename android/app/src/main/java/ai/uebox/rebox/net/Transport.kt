package ai.uebox.rebox.net

import ai.uebox.rebox.data.RelayFrame
import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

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
 */
interface Transport {
    suspend fun request(method: String, path: String, body: String?, token: String?): HttpResult
    fun openEvents(listener: EventsListener): EventsHandle
    fun close()
}

internal val sharedHttp: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
}

internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }

private val JSON_TYPE = "application/json".toMediaType()

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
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

    override fun openEvents(listener: EventsListener): EventsHandle {
        val socket = client.newWebSocket(
            Request.Builder().url(wsUrl(baseUrl, "/rc/events")).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()
                override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(text)
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = listener.onClosed(code)
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                    listener.onClosed(1006)
            },
        )
        return object : EventsHandle {
            override fun send(text: String) {
                socket.send(text)
            }

            override fun close() {
                socket.close(1000, null)
            }
        }
    }

    override fun close() = Unit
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

    @Volatile private var socket: WebSocket? = null
    @Volatile private var ready: CompletableDeferred<Unit>? = null
    @Volatile private var nonce = ""
    @Volatile private var events: EventsListener? = null
    private var outSeq = 0L
    private var inSeq = 0L

    private suspend fun ensureOpen() {
        val gate = connectLock.withLock {
            ready ?: CompletableDeferred<Unit>().also { fresh ->
                ready = fresh
                synchronized(sendLock) { outSeq = 0 }
                inSeq = 0
                nonce = ""
                socket = client.newWebSocket(Request.Builder().url(url).build(), Listener(fresh))
            }
        }
        try {
            withTimeout(15_000) { gate.await() }
        } catch (error: Exception) {
            connectLock.withLock {
                if (ready === gate) {
                    ready = null
                    socket?.cancel()
                    socket = null
                }
            }
            throw error
        }
    }

    private inner class Listener(private val gate: CompletableDeferred<Unit>) : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val plain = crypto.open(text) ?: return
            val frame = runCatching { json.decodeFromString<RelayFrame>(plain) }.getOrNull() ?: return
            if (frame.seq <= inSeq) return
            inSeq = frame.seq
            when (frame.kind) {
                "hello" -> {
                    nonce = frame.nonce.orEmpty()
                    gate.complete(Unit)
                }
                "res" -> waiting.remove(frame.id)?.complete(
                    if (frame.encoding == "base64") {
                        HttpResult(frame.status, "", Base64.decode(frame.body.orEmpty(), Base64.DEFAULT))
                    } else {
                        HttpResult(frame.status, frame.body.orEmpty())
                    },
                )
                "ws-msg" -> frame.data?.let { events?.onMessage(it) }
                "ws-close" -> events?.onClosed(frame.code)
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket, code)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket, 1006)

        private fun dropped(webSocket: WebSocket, code: Int) {
            if (socket !== webSocket) return
            socket = null
            ready = null
            gate.completeExceptionally(IOException("relay closed ($code)"))
            waiting.values.forEach { it.completeExceptionally(IOException("relay closed ($code)")) }
            waiting.clear()
            events?.onClosed(if (code == 4404) 4404 else 1006)
        }
    }

    private fun send(frame: RelayFrame) {
        synchronized(sendLock) {
            val socket = socket ?: throw IOException("relay not connected")
            val sealed = crypto.seal(json.encodeToString(RelayFrame.serializer(), frame.copy(nonce = nonce, seq = ++outSeq)))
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
            return withTimeout(30_000) { result.await() }
        } finally {
            waiting.remove(id)
        }
    }

    override fun openEvents(listener: EventsListener): EventsHandle {
        events = listener
        scope.launch {
            try {
                ensureOpen()
                send(RelayFrame(kind = "ws-open"))
                listener.onOpen()
            } catch (_: Exception) {
                if (events === listener) {
                    events = null
                    listener.onClosed(1006)
                }
            }
        }
        return object : EventsHandle {
            override fun send(text: String) {
                runCatching { this@RelayTransport.send(RelayFrame(kind = "ws-send", data = text)) }
            }

            override fun close() {
                if (events === listener) events = null
            }
        }
    }

    override fun close() {
        events = null
        socket?.close(1000, null)
        socket = null
        ready = null
    }
}
