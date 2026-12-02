package ai.uebox.rebox

import ai.uebox.rebox.net.EventsHandle
import ai.uebox.rebox.net.EventsListener
import ai.uebox.rebox.net.HttpResult
import ai.uebox.rebox.net.Route
import ai.uebox.rebox.net.RouteClosed
import ai.uebox.rebox.net.RouteTransport
import ai.uebox.rebox.net.Transport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class RouteTransportTest {
    /**
     * 假的一条路：过 [delayMs] 毫秒才答；[fails] 时连不上，[closeCode] 有值时像中转那样带着关闭码拒绝。
     * [breakAfter] 次请求之后开始断。[hold] 有值时，探路之外的请求等它放行才答。
     */
    private class Fake(
        val name: String,
        val delayMs: Long = 0,
        val fails: Boolean = false,
        val closeCode: Int? = null,
        val breakAfter: Int = Int.MAX_VALUE,
        val hold: CompletableDeferred<Unit>? = null,
        val status: Int = 200,
    ) : Transport {
        @Volatile var closed = false
        @Volatile var listener: EventsListener? = null
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
        private var requests = 0

        override suspend fun request(method: String, path: String, body: String?, token: String?): HttpResult {
            delay(delayMs)
            closeCode?.let { throw RouteClosed(it) }
            if (fails || requests++ >= breakAfter) throw IOException("down")
            if (path != "/rc/info") hold?.await()
            return HttpResult(status, """{"via":"$name"}""")
        }

        override fun openEvents(listener: EventsListener): EventsHandle {
            this.listener = listener
            listener.onOpen()
            return object : EventsHandle {
                override fun send(text: String) {
                    sent += text
                }

                override fun close() {
                    this@Fake.listener = null
                }
            }
        }

        // 和真的一样：整条路关掉时，开着的推送收到断开
        override fun close() {
            closed = true
            listener?.also { listener = null }?.onClosed(1006)
        }
    }

    private fun via(routes: RouteTransport): String = runBlocking { routes.request("GET", "/rc/chats", null, "t").body }

    @Test
    fun picksTheRelayThatAnswersFirst() = runBlocking {
        val made = mutableListOf<Fake>()
        val routes = RouteTransport(
            lanUrls = emptyList(),
            relays = listOf(
                { Fake("us", 300).also { made += it } },
                { Fake("cn", 20).also { made += it } },
            ),
        )
        assertEquals("""{"via":"cn"}""", routes.request("GET", "/rc/chats", null, "t").body)
        assertEquals(Route.Relay, routes.route.value)
        assertTrue(made.first { it.name == "us" }.closed)
        routes.close()
    }

    @Test
    fun skipsARelayThatIsDown() = runBlocking {
        val routes = RouteTransport(
            lanUrls = emptyList(),
            relays = listOf({ Fake("cn", 10, fails = true) }, { Fake("us", 50) }),
        )
        assertEquals("""{"via":"us"}""", routes.request("GET", "/rc/chats", null, "t").body)
        routes.close()
    }

    @Test
    fun prefersLanEvenWhenTheRelayAnswersFirst() {
        val relay = Fake("relay", 10)
        val routes = RouteTransport(
            lanUrls = listOf("http://192.168.1.5:17880"),
            relays = listOf({ relay }),
            lanTransport = { Fake("lan") },
            lanReachable = {
                delay(120)
                true
            },
        )
        assertEquals("""{"via":"lan"}""", via(routes))
        assertEquals(Route.Lan, routes.route.value)
        // 探通了没用上的中转通道要关掉，别占着电脑的手机名额
        assertTrue(relay.closed)
        routes.close()
    }

    @Test
    fun awayFromHomeDoesNotWaitForLanToTimeOut() {
        val routes = RouteTransport(
            lanUrls = listOf("http://192.168.1.5:17880"),
            relays = listOf({ Fake("relay", 30) }),
            lanReachable = {
                delay(2_000)
                false
            },
        )
        val started = System.nanoTime()
        assertEquals("""{"via":"relay"}""", via(routes))
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $tookMs ms", tookMs < 1_500)
        assertEquals(Route.Relay, routes.route.value)
        routes.close()
    }

    @Test
    fun reportsWhyTheRelayRefused() = runBlocking {
        val routes = RouteTransport(
            lanUrls = emptyList(),
            relays = listOf({ Fake("us", fails = true) }, { Fake("cn", closeCode = 4404) }),
        )
        try {
            routes.request("GET", "/rc/chats", null, "t")
            fail("should not connect")
        } catch (error: RouteClosed) {
            assertEquals(4404, error.code)
        }
        // 推送那边也拿到同一个原因
        val closed = CompletableDeferred<Int>()
        routes.openEvents(object : EventsListener {
            override fun onOpen() = Unit
            override fun onMessage(text: String) = Unit
            override fun onClosed(code: Int) {
                closed.complete(code)
            }
        })
        assertEquals(4404, withTimeout(2_000) { closed.await() })
        routes.close()
    }

    @Test
    fun aFailedRequestDropsTheRouteAndItsEvents() = runBlocking {
        val made = mutableListOf<Fake>()
        val routes = RouteTransport(
            lanUrls = emptyList(),
            // 第一条：探路那一问答得上，之后就断
            relays = listOf({ Fake("relay${made.size}", breakAfter = if (made.isEmpty()) 1 else Int.MAX_VALUE).also { made += it } }),
        )
        val opened = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Int>()
        routes.openEvents(object : EventsListener {
            override fun onOpen() {
                opened.complete(Unit)
            }

            override fun onMessage(text: String) = Unit
            override fun onClosed(code: Int) {
                closed.complete(code)
            }
        })
        withTimeout(2_000) { opened.await() }
        try {
            routes.request("GET", "/rc/chats", null, "t")
            fail("first route should be broken")
        } catch (_: IOException) {
        }
        // 这条路上的推送跟着断，上面才知道要重连
        assertEquals(1006, withTimeout(2_000) { closed.await() })
        assertTrue(made[0].closed)
        // 下一次请求重新挑了一条
        assertEquals("""{"via":"relay1"}""", routes.request("GET", "/rc/chats", null, "t").body)
        routes.close()
    }

    @Test
    fun resetPicksAgain() {
        var reachable = false
        val made = mutableListOf<Fake>()
        val routes = RouteTransport(
            lanUrls = listOf("http://192.168.1.5:17880"),
            relays = listOf({ Fake("relay").also { made += it } }),
            lanTransport = { Fake("lan") },
            lanReachable = { reachable },
        )
        assertEquals("""{"via":"relay"}""", via(routes))
        // 到家了：换了网之后重新挑，走回局域网，原来那条中转关掉
        reachable = true
        routes.reset()
        assertEquals("""{"via":"lan"}""", via(routes))
        assertTrue(made.first().closed)
        routes.close()
    }

    @Test
    fun cancellingWhileWaitingForLanClosesTheProbedRelay() = runBlocking {
        val relay = Fake("relay", 10)
        val routes = RouteTransport(
            lanUrls = listOf("http://192.168.1.5:17880"),
            relays = listOf({ relay }),
            lanReachable = {
                delay(2_000)
                false
            },
        )
        val job = launch(Dispatchers.IO) { runCatching { routes.request("GET", "/rc/chats", null, "t") } }
        // 中转已经探通，正等着局域网那一小会儿：这时调用方不要了
        delay(150)
        job.cancelAndJoin()
        // 探通的那条没人接手，不关就一直占着电脑的手机名额
        assertTrue(relay.closed)
        routes.close()
    }

    @Test
    fun aLanAddressThatDidNotAnswerInTimeIsStillTried() {
        // 慢的电脑、慢的网：探路到点没答，不等于连不上
        val routes = RouteTransport(
            lanUrls = listOf("http://192.168.1.5:17880"),
            relays = emptyList(),
            lanTransport = { Fake("lan") },
            lanReachable = { null },
        )
        assertEquals("""{"via":"lan"}""", via(routes))
        assertEquals(Route.Lan, routes.route.value)
        routes.close()
    }

    @Test
    fun aLanAddressThatRefusedIsNotTried() = runBlocking {
        val routes = RouteTransport(
            lanUrls = listOf("http://192.168.1.5:17880"),
            relays = emptyList(),
            lanTransport = { Fake("lan") },
            lanReachable = { false },
        )
        try {
            routes.request("GET", "/rc/chats", null, "t")
            fail("refused address must not be used")
        } catch (error: RouteClosed) {
            assertEquals(1006, error.code)
        }
        routes.close()
    }

    @Test
    fun aRelayThatDidNotAnswerInTimeGetsOneRealTry() = runBlocking {
        val made = mutableListOf<Fake>()
        val routes = RouteTransport(
            lanUrls = emptyList(),
            // 探路那一条到点没答；真正的请求再连一条，按平时的超时去等
            relays = listOf({ Fake("relay${made.size}", delayMs = if (made.isEmpty()) 2_000 else 0).also { made += it } }),
            relayProbeMs = 100,
        )
        assertEquals("""{"via":"relay1"}""", routes.request("GET", "/rc/chats", null, "t").body)
        assertTrue(made[0].closed)
        routes.close()
    }

    @Test
    fun aDeadRelayDoesNotHideASlowLanAddress() {
        // 中转明确连不上，局域网只是到点没答：该试的是局域网那条
        val made = mutableListOf<Fake>()
        val routes = RouteTransport(
            lanUrls = listOf("http://192.168.1.5:17880"),
            relays = listOf({ Fake("relay", fails = true).also { made += it } }),
            lanTransport = { Fake("lan") },
            lanReachable = { null },
        )
        assertEquals("""{"via":"lan"}""", via(routes))
        assertEquals(1, made.size)
        routes.close()
    }

    @Test
    fun aComputerThatAnswersWithAnErrorFailsAtOnce() = runBlocking {
        // 经中转问到了电脑，它回 426（它那头的服务被别的程序顶了）。另一台中转连的也是这台电脑，
        // 不用等它：等的话每次重连都要干挂到探路超时，界面上一直是「连接中」
        val slow = Fake("slow", delayMs = 5_000)
        val routes = RouteTransport(
            lanUrls = listOf("http://192.168.1.5:17880"),
            relays = listOf({ Fake("broken", delayMs = 30, status = 426) }, { slow }),
            lanTransport = { Fake("lan") },
            // 人在外面：局域网地址到点没答
            lanReachable = {
                delay(1_000)
                null
            },
        )
        val started = System.nanoTime()
        try {
            routes.request("GET", "/rc/chats", null, "t")
            fail("the computer answered with an error")
        } catch (error: RouteClosed) {
            assertEquals(1011, error.code)
        }
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $tookMs ms", tookMs < 3_000)
        assertTrue(slow.closed)
        routes.close()
    }

    @Test
    fun aDeadRelayIsNotTriedAgain() = runBlocking {
        val made = mutableListOf<Fake>()
        val routes = RouteTransport(
            lanUrls = emptyList(),
            relays = listOf({ Fake("relay", fails = true).also { made += it } }),
        )
        try {
            routes.request("GET", "/rc/chats", null, "t")
            fail("dead relay must not be used")
        } catch (error: RouteClosed) {
            assertEquals(1006, error.code)
        }
        assertEquals(1, made.size)
        routes.close()
    }

    @Test
    fun closingWhileStillPickingLeavesNothingOpen() = runBlocking {
        val relay = Fake("relay", 200)
        val routes = RouteTransport(lanUrls = emptyList(), relays = listOf({ relay }))
        val pending = async(Dispatchers.IO) { runCatching { routes.request("GET", "/rc/chats", null, "t") } }
        // 还在探路的时候换了电脑
        delay(50)
        routes.close()
        assertTrue(withTimeout(2_000) { pending.await() }.exceptionOrNull() is IOException)
        // 探完才发现已经关了：刚挑的那条要自己收掉
        assertTrue(relay.closed)
    }

    @Test
    fun countsAnswersSoTheCallerCanTellSilenceFromSlowness() = runBlocking {
        val hold = CompletableDeferred<Unit>()
        val routes = RouteTransport(lanUrls = emptyList(), relays = listOf({ Fake("relay", hold = hold) }))
        val slow = async(Dispatchers.IO) { routes.request("POST", "/rc/uploads/1/chunk", "{}", "t") }
        delay(150)
        assertEquals(0, routes.answered())
        assertEquals(1, routes.inFlight())
        hold.complete(Unit)
        withTimeout(2_000) { slow.await() }
        assertEquals(1, routes.answered())
        assertEquals(0, routes.inFlight())
        routes.close()
    }

    @Test
    fun refreshLeavesARouteWithRequestsInFlight() = runBlocking {
        val made = mutableListOf<Fake>()
        val hold = CompletableDeferred<Unit>()
        val routes = RouteTransport(
            lanUrls = emptyList(),
            relays = listOf({ Fake("relay${made.size}", hold = hold.takeIf { made.isEmpty() }).also { made += it } }),
        )
        val upload = async(Dispatchers.IO) { routes.request("POST", "/rc/uploads/1/chunk", "{}", "t") }
        delay(150)
        // 回到前台：路可能断了，但上面正传着东西，不能关
        routes.refresh()
        assertEquals(200, routes.request("GET", "/rc/info", null, null).status)
        assertEquals(1, made.size)
        assertFalse(made[0].closed)
        hold.complete(Unit)
        assertEquals("""{"via":"relay0"}""", withTimeout(2_000) { upload.await() }.body)
        // 传完答上来了，说明路是好的：不再重新挑
        assertEquals("""{"via":"relay0"}""", routes.request("GET", "/rc/chats", null, "t").body)
        // 空着的时候再怀疑一次：这回丢掉重新挑
        routes.refresh()
        assertEquals("""{"via":"relay1"}""", routes.request("GET", "/rc/chats", null, "t").body)
        assertTrue(made[0].closed)
        routes.close()
    }

    @Test
    fun whatIsSentBeforeTheRouteIsPickedGoesOutOnceItIs() = runBlocking {
        val relay = Fake("relay", 80)
        val routes = RouteTransport(lanUrls = emptyList(), relays = listOf({ relay }))
        val handle = routes.openEvents(object : EventsListener {
            override fun onOpen() = Unit
            override fun onMessage(text: String) = Unit
            override fun onClosed(code: Int) = Unit
        })
        // 路还在挑：这句（连上后的认证）不能丢
        handle.send("auth")
        withTimeout(2_000) { while (relay.sent.isEmpty()) delay(10) }
        assertEquals(listOf("auth"), relay.sent.toList())
        handle.send("next")
        assertEquals(listOf("auth", "next"), relay.sent.toList())
        routes.close()
    }

    @Test
    fun aClosedRouteDoesNotConnectAgain() = runBlocking {
        val made = mutableListOf<Fake>()
        val routes = RouteTransport(lanUrls = emptyList(), relays = listOf({ Fake("relay").also { made += it } }))
        routes.request("GET", "/rc/chats", null, "t")
        routes.close()
        try {
            routes.request("GET", "/rc/chats", null, "t")
            fail("closed route must not reconnect")
        } catch (_: IOException) {
        }
        assertEquals(1, made.size)
    }

    @Test
    fun usesTheNewLanAddressesTheComputerReported() {
        val probed = mutableListOf<String>()
        val routes = RouteTransport(
            lanUrls = listOf("http://192.168.1.5:17880"),
            relays = emptyList(),
            lanTransport = { Fake(it) },
            lanReachable = { url ->
                probed += url
                url.contains("192.168.1.9")
            },
        )
        routes.updateLan(listOf("http://192.168.1.9:17880"))
        assertEquals("""{"via":"http://192.168.1.9:17880"}""", via(routes))
        assertEquals(listOf("http://192.168.1.9:17880"), probed)
        routes.close()
    }
}
