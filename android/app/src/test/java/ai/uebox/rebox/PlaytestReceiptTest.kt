package ai.uebox.rebox

import ai.uebox.rebox.data.ChatMessage
import ai.uebox.rebox.ui.chat.PlaytestReceipt
import org.junit.Assert.*
import org.junit.Test

class PlaytestReceiptTest {
    private val bot = "c1ca284c-9b6b-48ca-8cbb-671d8ed1cd42"
    private val build = "91aa4569-2bda-4723-9fdb-c913d8a2e203"
    private val url = "https://play-$bot.uebox.ai/v/$build/index.html"
    private val title = "公网试玩已就绪。"
    private val reply = "$title\n源码 2b5ec3b0cf91\n$url"
    private fun parse(text: String, role: String = "assistant", chat: String = "workstation-$bot") =
        PlaytestReceipt.from(chat, ChatMessage("release", role, text))

    @Test fun opensExactPublishedVersionIncludingHistoricalReceipts() {
        assertEquals(url, parse(reply)?.url)
        assertEquals("2b5ec3b0cf91", parse(reply)?.revision)
        assertEquals(url, parse("$title\n$url")?.url)
    }

    @Test fun onlyOffersPublishedBuildsFromThisWorkspace() {
        assertNull(parse(reply, role = "user"))
        assertNull(parse(reply, chat = "other"))
        assertNull(parse(reply, chat = "workstation-$build"))
        assertNull(parse("本机试玩已就绪。公网托管尚未连接。\nhttp://127.0.0.1:18650/game"))
        assertNull(parse(reply.replace(title, "已排队")))
        for (invalid in listOf(url.replace("https:", "http:"), url.replace(".ai/", ".ai.fake/"),
            url.replace(".ai/", ".ai@other.example/"), "$url?redirect=elsewhere", url.replace("/v/", "/live/"))) {
            assertNull(parse(reply.replace(url, invalid)))
        }
    }
}
