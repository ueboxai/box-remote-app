package ai.uebox.rebox

import ai.uebox.rebox.ui.play.Playtest
import org.junit.Assert.*
import org.junit.Test

class PlaytestLinkTest {
    private val game = "https://l77enijlyh47j6jcob3i33y6by.gdbox.app/"

    @Test fun onlyPublishedPlaytestsOpenInsideTheApp() {
        assertTrue(Playtest.isPlaytestUrl(game))
        assertTrue(Playtest.isPlaytestUrl("${game}index.html"))
        assertTrue(Playtest.isPlaytestUrl("https://play-c1ca284c-9b6b-48ca-8cbb-671d8ed1cd42.uebox.ai/v/x/index.html"))
        assertFalse(Playtest.isPlaytestUrl("http://l77enijlyh47j6jcob3i33y6by.gdbox.app/"))
        assertFalse(Playtest.isPlaytestUrl("https://gdbox.app/"))
        assertFalse(Playtest.isPlaytestUrl("https://evil.com/l77enijlyh47j6jcob3i33y6by.gdbox.app/"))
        assertFalse(Playtest.isPlaytestUrl("https://l77enijlyh47j6jcob3i33y6by.gdbox.app.evil.com/"))
        assertFalse(Playtest.isPlaytestUrl("not a url"))
    }

    @Test fun findsTheOneLinkInAReply() {
        assertEquals(game, Playtest.linkIn("试玩已发布，链接是公开的，谁都能打开玩：\n\n${game}\n\n验证情况"))
        assertEquals(game, Playtest.linkIn("打开 ${game.removeSuffix("/")}。"))
        assertEquals(game, Playtest.linkIn("$game 和 $game 是同一个"))
        assertNull(Playtest.linkIn("$game 和 https://abcdefghijklmnopqrstuvwxyz.gdbox.app/"))
        assertNull(Playtest.linkIn("还没有发布"))
    }
}
