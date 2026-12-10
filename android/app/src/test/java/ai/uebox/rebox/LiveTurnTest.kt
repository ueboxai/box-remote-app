package ai.uebox.rebox

import ai.uebox.rebox.core.ChatState
import ai.uebox.rebox.core.applyLive
import ai.uebox.rebox.core.onLocalClock
import ai.uebox.rebox.data.RunEvent
import ai.uebox.rebox.net.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveTurnTest {
    private fun event(text: String) = json.decodeFromString<RunEvent>(text)

    @Test
    fun toolsCarryTargetsAndFinish() {
        val started = ChatState(toolsRunning = 0)
            .applyLive(event("""{"type":"tool","toolName":"edit_local_file","target":"scripts/player.gd","seq":1}"""))
        assertEquals("scripts/player.gd", started.liveParts.single().target)
        assertEquals(1, started.toolsRunning)
        val done = started.applyLive(
            event("""{"type":"tool-done","toolName":"update_plan","seq":2,"plan":[{"content":"搭场景","status":"in_progress"}]}"""),
        )
        assertEquals(0, done.toolsRunning)
        assertEquals("搭场景", done.plan.single().content)
        // 之后别的工具跑完不带清单：清单留着
        assertEquals(1, done.applyLive(event("""{"type":"tool-done","toolName":"x","seq":3}""")).plan.size)
    }

    /** 老版本电脑不报工具结束：一直不知道，不能当成没在跑 */
    @Test
    fun olderHostNeverLooksIdle() {
        val running = ChatState().applyLive(RunEvent("tool", toolName = "x", seq = 1))
        assertNull(running.toolsRunning)
        assertNull(running.applyLive(RunEvent("tool-done", toolName = "x", seq = 2)).toolsRunning)
    }

    /** 一轮开头并行调两个工具：跑完一个，另一个还在跑 */
    @Test
    fun parallelToolsAreCounted() {
        val both = ChatState(toolsRunning = 0)
            .applyLive(RunEvent("tool", toolName = "project_list", seq = 1))
            .applyLive(RunEvent("tool", toolName = "box_status", seq = 2))
        val one = both.applyLive(RunEvent("tool-done", toolName = "project_list", seq = 3))
        assertEquals(1, one.toolsRunning)
        assertEquals(0, one.applyLive(RunEvent("tool-done", toolName = "box_status", seq = 4)).toolsRunning)
    }

    /** 手机的钟比电脑快 4 分钟：还是剩 3 分钟 */
    @Test
    fun deadlineIsMovedOntoThePhoneClock() {
        val host = 1_000_000L
        val asked = RunEvent("question", toolCallId = "q", autoAnswerAt = host + 180_000, now = host)
        assertEquals(host + 240_000 + 180_000, asked.onLocalClock(localNow = host + 240_000).autoAnswerAt)
        // 电脑没给它的时间：原样用
        assertEquals(5L, RunEvent("question", autoAnswerAt = 5).onLocalClock(localNow = 99).autoAnswerAt)
    }

    @Test
    fun settledQuestionStaysOnTheTimeline() {
        val state = ChatState().applyLive(
            event(
                """{"type":"question-settled","toolCallId":"q1","action":"accept","auto":true,"seq":5,"answered":[{"header":"题材","text":"修仙"},{"header":"画风","text":""}]}""",
            ),
        )
        val answer = state.liveParts.single()
        assertEquals("answer", answer.kind)
        assertEquals(true, answer.auto)
        assertEquals(listOf("修仙", ""), answer.answers.map { it.text })
        // 取消的、老版本电脑发的不带结果：不画
        assertEquals(0, ChatState().applyLive(event("""{"type":"question-settled","toolCallId":"q1","seq":1}""")).liveParts.size)
    }

    @Test
    fun questionCarriesItsDeadline() {
        assertEquals(1796866580851L, event("""{"type":"question","toolCallId":"q","autoAnswerAt":1796866580851}""").autoAnswerAt)
    }
}
