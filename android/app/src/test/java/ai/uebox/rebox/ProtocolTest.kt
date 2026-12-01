package ai.uebox.rebox

import ai.uebox.rebox.core.PROTOCOL
import ai.uebox.rebox.data.PairResponse
import ai.uebox.rebox.data.RunEvent
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 按 docs/PROTOCOL.md 的报文解析：新字段、老主机少字段、不认识的字段都不能出错 */
class ProtocolTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun pairResponseCarriesProductAndProtocol() {
        val body = """{"token":"t","scope":"operate","protocol":1,"host":"DESK","product":{"id":"uebox","name":"UEBox","version":"1.0.13"},"features":["newChat"]}"""
        val result = json.decodeFromString<PairResponse>(body)
        assertEquals("UEBox", result.product?.name)
        assertEquals("DESK", result.host)
        assertEquals(1, result.protocol)
    }

    @Test
    fun olderHostWithoutProductStillPairs() {
        val result = json.decodeFromString<PairResponse>("""{"token":"t","scope":"read"}""")
        assertNull(result.product)
        assertEquals(PROTOCOL, result.protocol)
    }

    @Test
    fun unknownEventFieldsAreIgnored() {
        val event = json.decodeFromString<RunEvent>("""{"type":"report","chatId":"c1","sessionId":"s","status":"running","message":"hi","future":42}""")
        assertEquals("report", event.type)
        assertEquals("hi", event.message)
    }
}
