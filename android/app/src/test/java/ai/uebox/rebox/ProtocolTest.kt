package ai.uebox.rebox

import ai.uebox.rebox.core.PROTOCOL
import ai.uebox.rebox.data.ChatDetailResponse
import ai.uebox.rebox.data.ChatSettings
import ai.uebox.rebox.data.ChatsResponse
import ai.uebox.rebox.data.PairResponse
import ai.uebox.rebox.data.RemoteOptions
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

    @Test
    fun parsesMediaPinnedAndSettings() {
        val detail = json.decodeFromString<ChatDetailResponse>(
            """{"messages":[{"id":"a","role":"assistant","text":"x","media":[{"id":"1.0","kind":"image"}]}]}""",
        )
        assertEquals("1.0", detail.messages.first().media.first().id)

        val chats = json.decodeFromString<ChatsResponse>("""{"chats":[{"id":"c","title":"t","pinned":true}]}""")
        assertEquals(true, chats.chats.first().pinned)

        val options = json.decodeFromString<RemoteOptions>(
            """{"models":[{"providerId":"p","modelId":"m","name":"M"}],"defaultModel":{"providerId":"p","modelId":"m"},"projects":[{"name":"A","connected":true}]}""",
        )
        assertEquals(options.defaultModel, options.models.first().ref)
        assertEquals(listOf("read-only", "ask", "auto-edit", "yolo"), options.approvalModes)

        val settings = json.decodeFromString<ChatSettings>("""{"approvalMode":"yolo","thinkingLevels":["auto","high"]}""")
        assertNull(settings.model)
        assertEquals("yolo", settings.approvalMode)
    }
}
