package ai.uebox.rebox.net

import ai.uebox.rebox.data.HostInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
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
import kotlinx.serialization.decodeFromString
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** 现在走的是哪条路 */
enum class Route { Lan, Relay }

/**
 * 一台电脑可能有好几条路：几个局域网地址，外加一到几台中转。需要连接时局域网和中转一起试：
 * 局域网的地址并行问 `GET /rc/info`，中转的每台各开一条通道经它问到电脑。局域网通就用局域网，
 * 不通用最先答的那台中转（在大陆一般是大陆那台，在海外是海外那台）。两边一起试，
 * 人在外面时不用先等局域网超时。
 *
 * 探路的时间给得短。到点都没答上、又没有哪一头明说不行（电脑不在线、连接被拒）时，
 * 不当成连不上：拿一条没探过的直接用，让真正的请求按平时的超时去等。慢的电脑、慢的网只是慢，不是断。
 *
 * 连不上的请求不重发（发消息可能已经到了），只是把当前路线作废：这条路上开着的推送跟着断，
 * 下一次请求或重连推送时重新挑。
 *
 * @param lanUrls 局域网候选地址，电脑换了地址后用 [updateLan] 换掉
 * @param instance 这台电脑报过的标识；试局域网地址时对一下，免得同一个地址上换成了别的电脑。还不知道回 null
 * @param lanReachable 试一个局域网地址：通回 true，明确不通（被拒、不是这台电脑）回 false，到点没答回 null
 */
class RouteTransport(
    lanUrls: List<String>,
    private val relays: List<() -> Transport>,
    private val probeClient: OkHttpClient = probeHttp,
    private val instance: () -> String? = { null },
    private val lanTransport: (String) -> Transport = { LanTransport(it) },
    lanReachable: (suspend (String) -> Boolean?)? = null,
    private val relayProbeMs: Long = RELAY_PROBE_TIMEOUT_MS,
) : Transport {
    private val lock = Mutex()
    @Volatile private var current: Transport? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lanReachable: suspend (String) -> Boolean? = lanReachable ?: { reachable(it) }

    @Volatile private var lanUrls: List<String> = lanUrls

    /** 下次用之前先把现在这条丢掉 */
    @Volatile private var stale = false

    /** 下次用之前，现在这条要是空着就丢掉 */
    @Volatile private var doubtful = false

    @Volatile private var shutDown = false

    /** 正在等回包的请求数 */
    private val busy = AtomicInteger()

    /** 答上来过的请求数 */
    private val answers = AtomicInteger()

    /** 到现在一共有多少个请求答上来了。隔一阵再看，数没变就是这阵子路上没有回音 */
    fun answered(): Int = answers.get()

    /** 现在有几个请求在等回包 */
    fun inFlight(): Int = busy.get()

    private val _route = MutableStateFlow<Route?>(null)
    val route: StateFlow<Route?> = _route

    /** 电脑报了新的局域网地址：下次挑路时用 */
    fun updateLan(urls: List<String>) {
        lanUrls = urls
    }

    /**
     * 现在这条路肯定不能用了（手机换了网、推送一直连不上）：下次用的时候丢掉重新挑，
     * 上面还在等的请求马上失败。调用方应先把推送收掉再调。
     */
    fun reset() {
        stale = true
    }

    /**
     * 现在这条路可能不能用了（应用在后台待过）：空着的话下次用时丢掉重新挑。
     * 上面还有请求在等就先留着，免得打断传到一半的文件；那个请求成了说明路是好的，失败了自然会作废。
     */
    fun refresh() {
        if (current != null) doubtful = true
    }

    /** [lease]：这次是拿去发请求的，记上一笔「有请求在用」，调用方用完要减回去 */
    private suspend fun pick(lease: Boolean = false): Transport = lock.withLock {
        // 关过的不再新开：换了电脑之后，旧电脑那边还没跑完的请求不能再连出去
        if (shutDown) throw RouteClosed(1006)
        if (stale || (doubtful && busy.get() == 0)) {
            stale = false
            doubtful = false
            current?.close()
            current = null
        }
        val picked = current ?: choose().let { chosen ->
            current = chosen.transport
            _route.value = chosen.kind
            // 挑的这会儿整条路被关了（换了电脑）：close 那边没看到这条，这里自己收掉。
            // 先写 current 再看 shutDown，close 先写 shutDown 再看 current，两边总有一边看得到
            if (shutDown) {
                current = null
                chosen.transport.close()
                throw RouteClosed(1006)
            }
            chosen.transport
        }
        // 在锁里记：出了锁再记的话，中间那一下别的调用会当它空着、把它关掉
        if (lease) busy.incrementAndGet()
        picked
    }

    private class Chosen(val transport: Transport, val kind: Route)

    /** 局域网探下来的结果：通的那个地址；都没通时，哪些是到点还没答的 */
    private class LanPick(val url: String?, val unsure: List<String>)

    /** 中转探下来的结果：通了给连接，不通给关闭码；[unsure] 是到点还有没答的 */
    private class RelayPick(val transport: Transport?, val code: Int, val unsure: Boolean = false)

    private suspend fun choose(): Chosen = coroutineScope {
        // 中转那边探通的连接。没用上的（局域网赢了、调用方中途取消了）一定要关掉，
        // 不然它一直占着电脑的手机名额，免费档两个名额很快占满
        val probed = AtomicReference<Transport?>()
        var keep = false
        val lan = async { fastestLan(lanUrls) }
        val relay = async { fastestRelay().also { probed.set(it.transport) } }
        try {
            // 局域网先通就用它。中转先通也再等局域网一小会儿：在家时局域网几十毫秒就答了，别因为它抢跑就绕远路
            val lanFirst = select<LanPick?> {
                lan.onAwait { it }
                relay.onAwait { picked ->
                    if (picked.transport == null) lan.await() else withTimeoutOrNull(LAN_GRACE_MS) { lan.await() }
                }
            }
            lanFirst?.url?.let { url -> return@coroutineScope Chosen(lanTransport(url), Route.Lan) }
            val picked = relay.await()
            picked.transport?.let {
                keep = true
                return@coroutineScope Chosen(it, Route.Relay)
            }
            // 中转明说了原因（电脑不在线、流量用完、手机太多）：照实报
            if (picked.code != 1006) throw RouteClosed(picked.code)
            // 都没探通。到点还没答的不当成断了，拿它直接用；明确不通的（连接被拒）不再试。
            // 两边都只是没答时用中转：人多半在外面
            if (picked.unsure) return@coroutineScope Chosen(relays.first().invoke(), Route.Relay)
            val unsure = (lanFirst ?: lan.await()).unsure.firstOrNull() ?: throw RouteClosed(1006)
            Chosen(lanTransport(unsure), Route.Lan)
        } finally {
            lan.cancel()
            if (!keep) {
                relay.cancel()
                relay.invokeOnCompletion { probed.get()?.close() }
            }
        }
    }

    /** 并行试所有局域网地址，回最先应答的那个 */
    private suspend fun fastestLan(urls: List<String>): LanPick {
        if (urls.isEmpty()) return LanPick(null, emptyList())
        val refused = ConcurrentHashMap.newKeySet<String>()
        val found = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            coroutineScope {
                val probes = urls.map { url ->
                    async {
                        val answer = lanReachable(url)
                        if (answer == false) refused += url
                        url.takeIf { answer == true }
                    }
                }
                first(probes) { it }
            }
        }
        return LanPick(found, urls.filterNot { it in refused })
    }

    /** 每台中转各开一条通道，经它问电脑 `/rc/info`，用先答的，其余关掉 */
    private suspend fun fastestRelay(): RelayPick {
        if (relays.isEmpty()) return RelayPick(null, 1006)
        var finished = false
        val candidates = relays.map { it.invoke() }
        var winner: Transport? = null
        var handed = false
        // 几台都不通时报最说明问题的那个码（电脑不在线、流量用完），而不是含糊的 1006
        var code = 1006
        try {
            withTimeoutOrNull(relayProbeMs) {
                coroutineScope {
                    val probes = candidates.map { transport -> async { transport to probeRelay(transport) } }
                    winner = first<Pair<Transport, Int?>, Any>(probes) { (transport, failure) ->
                        if (failure != null && failure != 1006) code = failure
                        when (failure) {
                            null -> transport
                            // 电脑答了，答的是错：换哪台中转都是同一台电脑，不用再等别的
                            HOST_ERROR -> HOST_ERROR
                            else -> null
                        }
                    } as? Transport
                }
                finished = true
            }
            handed = true
            return RelayPick(winner, code, unsure = !finished)
        } finally {
            // 中途被取消时连赢的那条也关：没人接手
            candidates.filter { !handed || it !== winner }.forEach { it.close() }
        }
    }

    /** 通了回 null，不通回关闭码。经中转问到了电脑、它却没好好答（它那头的服务没在跑、被别的程序顶了）回 [HOST_ERROR] */
    private suspend fun probeRelay(transport: Transport): Int? = try {
        if (transport.request("GET", "/rc/info", null, null).status in 200..299) null else HOST_ERROR
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        (error as? RouteClosed)?.code ?: 1006
    }

    /** 按完成的先后看这些任务，[accept] 第一个给出非空的就用它，剩下的取消 */
    private suspend fun <T, R : Any> first(tasks: List<Deferred<T>>, accept: (T) -> R?): R? {
        val pending = tasks.toMutableList()
        var found: R? = null
        while (found == null && pending.isNotEmpty()) {
            val (done, value) = select { pending.forEach { task -> task.onAwait { task to it } } }
            pending.remove(done)
            found = accept(value)
        }
        pending.forEach { it.cancel() }
        return found
    }

    private suspend fun reachable(url: String): Boolean? = try {
        probeClient.newCall(Request.Builder().url(url.trimEnd('/') + "/rc/info").build()).await().use { response ->
            if (!response.isSuccessful) return@use false
            val expected = instance() ?: return@use true
            val actual = runCatching { json.decodeFromString<HostInfo>(response.body.string()).instance }.getOrNull()
            // 老电脑不报标识：照旧只看通不通
            actual == null || actual == expected
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: InterruptedIOException) {
        // 到点没答（连接超时、读超时）：不算明确不通
        null
    } catch (_: Exception) {
        false
    }

    /** 这条路作废：关掉它（上面开着的推送跟着收到断开），下次用的时候重新挑 */
    private fun invalidate(target: Transport) {
        scope.launch {
            lock.withLock {
                if (current !== target) return@withLock
                current = null
                target.close()
            }
        }
    }

    override suspend fun request(method: String, path: String, body: String?, token: String?): HttpResult {
        val transport = pick(lease = true)
        return try {
            transport.request(method, path, body, token).also {
                // 答上来了：这条路是好的，不用再怀疑
                answers.incrementAndGet()
                if (current === transport) doubtful = false
            }
        } catch (error: IOException) {
            invalidate(transport)
            throw error
        } finally {
            busy.decrementAndGet()
        }
    }

    /** 推送每次重连都走一遍挑路：现在这条还好就接着用，作废了就重新挑 */
    override fun openEvents(listener: EventsListener): EventsHandle {
        val gate = Any()
        var inner: EventsHandle? = null
        var closed = false
        // 路还没挑好就要发的（连上后的第一句认证）：先记着，挑好了补发
        val early = mutableListOf<String>()
        val job = scope.launch {
            val transport = try {
                pick()
            } catch (error: IOException) {
                listener.onClosed((error as? RouteClosed)?.code ?: 1006)
                return@launch
            }
            val handle = transport.openEvents(object : EventsListener {
                override fun onOpen() = listener.onOpen()
                override fun onMessage(text: String) = listener.onMessage(text)
                override fun onClosed(code: Int) {
                    // 令牌失效是电脑明说的，路本身没问题
                    if (code != 4003) invalidate(transport)
                    listener.onClosed(code)
                }
            })
            synchronized(gate) {
                if (closed) {
                    handle.close()
                } else {
                    inner = handle
                    early.forEach(handle::send)
                    early.clear()
                }
            }
        }
        return object : EventsHandle {
            override fun send(text: String) {
                synchronized(gate) {
                    val handle = inner
                    if (handle != null) handle.send(text) else if (!closed) early += text
                }
            }

            override fun close() {
                synchronized(gate) {
                    closed = true
                    early.clear()
                    inner?.close()
                }
                job.cancel()
            }
        }
    }

    override fun close() {
        shutDown = true
        scope.cancel()
        current?.close()
        current = null
    }

    companion object {
        private const val PROBE_TIMEOUT_MS = 2_500L
        private const val RELAY_PROBE_TIMEOUT_MS = 8_000L

        /** 电脑答了但答的是错。和主机的接口没在运行时推送收到的关闭码是同一个 */
        private const val HOST_ERROR = 1011

        /** 中转先通之后再给局域网的时间 */
        private const val LAN_GRACE_MS = 400L

        private val probeHttp: OkHttpClient by lazy {
            sharedHttp.newBuilder()
                .connectTimeout(1500, TimeUnit.MILLISECONDS)
                .readTimeout(2000, TimeUnit.MILLISECONDS)
                .build()
        }
    }
}
