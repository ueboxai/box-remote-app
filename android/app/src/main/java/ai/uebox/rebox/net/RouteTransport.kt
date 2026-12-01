package ai.uebox.rebox.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 现在走的是哪条路 */
enum class Route { Lan, Relay }

/**
 * 一台电脑可能有好几条路：几个局域网地址，外加一到几台中转。每次需要连接时先并行试局域网
 * （`GET /rc/info`，很快超时），哪个先通就用哪个；都不通再并行试中转，经中转一路问到电脑，
 * 先答的那台就是这会儿最快的（在大陆一般是大陆那台，在海外是海外那台）。
 *
 * 连不上的请求不重发（发消息可能已经到了），只是把当前路线作废，下一次请求重新挑。
 */
class RouteTransport(
    private val lanUrls: List<String>,
    private val relays: List<() -> Transport>,
    private val probeClient: OkHttpClient = probeHttp,
) : Transport {
    private val lock = Mutex()
    private var current: Transport? = null
    private var currentRoute: Route? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _route = MutableStateFlow<Route?>(null)
    val route: StateFlow<Route?> = _route

    private suspend fun pick(): Transport = lock.withLock {
        current?.let { return it }
        val lan = fastestLan()
        val (next, kind) = when {
            lan != null -> LanTransport(lan) to Route.Lan
            relays.isNotEmpty() -> fastestRelay() to Route.Relay
            lanUrls.isNotEmpty() -> LanTransport(lanUrls.first()) to Route.Lan
            else -> throw IOException("no route")
        }
        current = next
        currentRoute = kind
        _route.value = kind
        next
    }

    /** 并行试所有局域网地址，回最先应答的那个；都不通回 null */
    private suspend fun fastestLan(): String? {
        if (lanUrls.isEmpty()) return null
        return withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            coroutineScope {
                val probes = lanUrls.map { url -> async(Dispatchers.IO) { url.takeIf { reachable(it) } } }
                var found: String? = null
                val pending = probes.toMutableList()
                while (found == null && pending.isNotEmpty()) {
                    val (done, value) = select {
                        pending.forEach { probe -> probe.onAwait { probe to it } }
                    }
                    pending.remove(done)
                    found = value
                }
                pending.forEach { it.cancel() }
                found
            }
        }
    }

    /** 只有一台直接用；几台就并行经中转问电脑 `/rc/info`，用先答的，其余关掉。都不答用第一台 */
    private suspend fun fastestRelay(): Transport {
        if (relays.size == 1) return relays.first().invoke()
        val candidates = relays.map { it.invoke() }
        val winner = withTimeoutOrNull(RELAY_PROBE_TIMEOUT_MS) {
            coroutineScope {
                val probes = candidates.map { transport ->
                    async(Dispatchers.IO) {
                        transport.takeIf {
                            runCatching { it.request("GET", "/rc/info", null, null).status in 200..299 }.getOrDefault(false)
                        }
                    }
                }
                var found: Transport? = null
                val pending = probes.toMutableList()
                while (found == null && pending.isNotEmpty()) {
                    val (done, value) = select {
                        pending.forEach { probe -> probe.onAwait { probe to it } }
                    }
                    pending.remove(done)
                    found = value
                }
                pending.forEach { it.cancel() }
                found
            }
        }
        candidates.filter { it !== winner }.forEach { it.close() }
        return winner ?: relays.first().invoke()
    }

    private fun reachable(url: String): Boolean = runCatching {
        probeClient.newCall(Request.Builder().url(url.trimEnd('/') + "/rc/info").build()).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    /** 当前路线作废：关掉它，下次用的时候重新挑 */
    fun invalidate() {
        scope.launch {
            lock.withLock {
                current?.close()
                current = null
            }
        }
    }

    override suspend fun request(method: String, path: String, body: String?, token: String?): HttpResult {
        val transport = pick()
        return try {
            transport.request(method, path, body, token)
        } catch (error: IOException) {
            invalidate()
            throw error
        }
    }

    /** 推送每次重连都重新挑路：从外面回到家里，下一次就换回局域网 */
    override fun openEvents(listener: EventsListener): EventsHandle {
        var inner: EventsHandle? = null
        var closed = false
        val job = scope.launch {
            if (currentRoute == Route.Relay && lanUrls.isNotEmpty()) {
                lock.withLock {
                    current?.close()
                    current = null
                }
            }
            val transport = runCatching { pick() }.getOrNull()
            if (transport == null) {
                listener.onClosed(1006)
                return@launch
            }
            val handle = transport.openEvents(object : EventsListener {
                override fun onOpen() = listener.onOpen()
                override fun onMessage(text: String) = listener.onMessage(text)
                override fun onClosed(code: Int) {
                    if (code != 4003) invalidate()
                    listener.onClosed(code)
                }
            })
            synchronized(this@RouteTransport) {
                if (closed) handle.close() else inner = handle
            }
        }
        return object : EventsHandle {
            override fun send(text: String) {
                inner?.send(text)
            }

            override fun close() {
                synchronized(this@RouteTransport) {
                    closed = true
                    inner?.close()
                }
                job.cancel()
            }
        }
    }

    override fun close() {
        scope.cancel()
        current?.close()
        current = null
    }

    companion object {
        private const val PROBE_TIMEOUT_MS = 2_500L
        private const val RELAY_PROBE_TIMEOUT_MS = 8_000L

        private val probeHttp: OkHttpClient by lazy {
            sharedHttp.newBuilder()
                .connectTimeout(1500, TimeUnit.MILLISECONDS)
                .readTimeout(2000, TimeUnit.MILLISECONDS)
                .build()
        }
    }
}
