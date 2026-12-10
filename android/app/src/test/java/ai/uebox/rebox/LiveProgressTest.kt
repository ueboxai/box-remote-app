package ai.uebox.rebox

import ai.uebox.rebox.core.ChatState
import ai.uebox.rebox.core.applyLive
import ai.uebox.rebox.core.progressNote
import ai.uebox.rebox.data.RunEvent
import ai.uebox.rebox.net.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveProgressTest {
    @Test
    fun noteIsTheLastLineWithoutTheToolPrefix() {
        assertEquals("hud shock ok", progressNote("run_shell_command", "run_shell_command：SHOCK REFRESH NOT FOUND\nhud shock ok\n"))
        assertEquals("Publishing", progressNote("publish_playtest", "Publishing"))
        assertNull(progressNote("x", " \n"))
    }

    @Test
    fun noteFollowsTheRunningTool() {
        val tool = ChatState().applyLive(RunEvent("tool", toolName = "godot_run", seq = 1))
        val noted = tool.applyLive(RunEvent("progress", toolName = "godot_run", text = "frame 120", seq = 2))
        assertEquals("frame 120", noted.liveNote)
        // 重发的旧事件不算
        assertEquals("frame 120", noted.applyLive(RunEvent("progress", toolName = "godot_run", text = "frame 60", seq = 2)).liveNote)
        assertNull(noted.applyLive(RunEvent("tool", toolName = "godot_check", seq = 3)).liveNote)
        assertNull(noted.applyLive(RunEvent("text", text = "好了", seq = 3)).liveNote)
    }

    /** GDBox 实际推的提问：模型没给 multiSelect */
    @Test
    fun questionWithoutMultiSelectDecodes() {
        val event = json.decodeFromString<RunEvent>(
            """{"type":"question","sessionId":"s","chatId":"c","seq":40,"toolCallId":"call_1","questions":[{"header":"题材","options":[{"description":"剑修自动打怪","label":"修仙渡劫（推荐）"},{"description":"守城","label":"末日避难所"}],"question":"先定一个题材"}]}""",
        )
        assertEquals(2, event.questions.single().options.size)
        assertEquals(false, event.questions.single().multiSelect)
    }
}
