package ai.uebox.rebox

import ai.uebox.rebox.net.EventsHandle
import ai.uebox.rebox.net.EventsListener
import ai.uebox.rebox.net.HttpResult
import ai.uebox.rebox.net.Route
import ai.uebox.rebox.net.RouteTransport
import ai.uebox.rebox.net.Transport
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RouteTransportTest {
    /** 假中转：过 [delayMs] 毫秒才答，[fails] 时连不上 */
    private class FakeRelay(val name: String, val delayMs: Long, val fails: Boolean = false) : Transport {
        var closed = false

        override suspend fun request(method: String, path: String, body: String?, token: String?): HttpResult {
            delay(delayMs)
            if (fails) throw IOException("down")
            return HttpResult(200, """{"via":"$name"}""")
        }

        override fun openEvents(listener: EventsListener): EventsHandle = object : EventsHandle {
            override fun send(text: String) = Unit
            override fun close() = Unit
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun picksTheRelayThatAnswersFirst() = runBlocking {
        val made = mutableListOf<FakeRelay>()
        val routes = RouteTransport(
            lanUrls = emptyList(),
            relays = listOf(
                { FakeRelay("us", 300).also { made += it } },
                { FakeRelay("cn", 20).also { made += it } },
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
            relays = listOf({ FakeRelay("cn", 10, fails = true) }, { FakeRelay("us", 50) }),
        )
        assertEquals("""{"via":"us"}""", routes.request("GET", "/rc/chats", null, "t").body)
        routes.close()
    }
}
