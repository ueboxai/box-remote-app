package ai.uebox.rebox

import ai.uebox.rebox.net.EventsListener
import ai.uebox.rebox.net.LanTransport
import ai.uebox.rebox.net.RelayCrypto
import ai.uebox.rebox.net.RelayTransport
import ai.uebox.rebox.net.RouteClosed
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/**
 * 对方先关连接时，关闭码要马上传到上面。OkHttp 这时只调 `onClosing`，
 * 没接的话电脑不在线（4404）、令牌失效（4003）都收不到，只能等超时。
 */
class TransportCloseTest {
    private val key = "BwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwc"
    private val hostId = "host_abcdefghijklmnopqrstuvwxyz"
    private val server = MockWebServer()

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    /** 一连上就用 [code] 关掉 */
    private fun closesWith(code: Int) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.close(code, "bye")
        }
    })

    /** 像桌面端那样先发 hello，之后什么都不回 */
    private fun saysHelloThenSilent() = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(RelayCrypto(key, hostId).seal("""{"kind":"hello","nonce":"n1","seq":1}"""))
        }
    })

    private fun listener(opened: CompletableDeferred<Unit>? = null, closed: CompletableDeferred<Int>) = object : EventsListener {
        override fun onOpen() {
            opened?.complete(Unit)
        }

        override fun onMessage(text: String) = Unit
        override fun onClosed(code: Int) {
            closed.complete(code)
        }
    }

    private fun base() = server.url("/").toString()

    @Test
    fun relayRefusalReachesTheRequestAtOnce() = runBlocking {
        server.enqueue(closesWith(4404))
        val transport = RelayTransport(base(), hostId, key)
        val started = System.nanoTime()
        try {
            transport.request("GET", "/rc/info", null, null)
            fail("host is offline")
        } catch (error: RouteClosed) {
            assertEquals(4404, error.code)
        }
        // 没接 onClosing 的话要等满 15 秒的 hello 超时
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
        transport.close()
    }

    @Test
    fun relayRefusalReachesTheEventStream() = runBlocking {
        server.enqueue(closesWith(4402))
        val transport = RelayTransport(base(), hostId, key)
        val closed = CompletableDeferred<Int>()
        transport.openEvents(listener(closed = closed))
        assertEquals(4402, withTimeout(5_000) { closed.await() })
        transport.close()
    }

    @Test
    fun lanCloseCodeReachesTheEventStream() = runBlocking {
        server.enqueue(closesWith(4003))
        val transport = LanTransport(base())
        val closed = CompletableDeferred<Int>()
        transport.openEvents(listener(closed = closed))
        assertEquals(4003, withTimeout(5_000) { closed.await() })
    }

    @Test
    fun closingARelayFailsWhatIsWaitingOnIt() = runBlocking {
        server.enqueue(saysHelloThenSilent())
        val transport = RelayTransport(base(), hostId, key)
        val opened = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Int>()
        transport.openEvents(listener(opened, closed))
        withTimeout(5_000) { opened.await() }
        val pending = async { runCatching { transport.request("GET", "/rc/chats", null, "t") } }
        delay(200)
        transport.close()
        // 等着回包的请求马上失败（原来要挂满 30 秒），开着的推送收到断开
        val failure = withTimeout(5_000) { pending.await() }.exceptionOrNull()
        assertTrue("got $failure", failure is IOException)
        assertEquals(1006, withTimeout(5_000) { closed.await() })
        // 关过的不再新开连接
        try {
            transport.request("GET", "/rc/chats", null, "t")
            fail("closed transport must not reconnect")
        } catch (_: IOException) {
        }
    }
}
