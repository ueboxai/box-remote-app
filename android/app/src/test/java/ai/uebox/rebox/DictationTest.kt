package ai.uebox.rebox

import ai.uebox.rebox.ui.chat.Dictation
import org.junit.Assert.assertEquals
import org.junit.Test

class DictationTest {
    @Test
    fun appendsWhatIsHeardToWhatWasThere() {
        val dictation = Dictation("先看日志")
        assertEquals("先看日志再", dictation.heard("先看日志", "再"))
        assertEquals("先看日志再重启", dictation.heard("先看日志再", "再重启"))
    }

    @Test
    fun keepsWhatTheUserTypedWhileSpeaking() {
        val dictation = Dictation("")
        assertEquals("打开关卡", dictation.heard("", "打开关卡"))
        // 说到一半手改了一个字，又在后面打了几个字
        val edited = "打开主关卡，"
        assertEquals("打开主关卡，再跑一遍", dictation.heard(edited, "打开关卡再跑一遍"))
    }

    @Test
    fun doesNotRepeatTheSentenceWhenTheEngineRewritesItsStart() {
        val dictation = Dictation("")
        assertEquals("打开主观卡", dictation.heard("", "打开主观卡"))
        // 手改了错字；引擎自己也把前面那几个字改了，新结果不再以原来那截开头
        assertEquals("打开主关卡再跑", dictation.heard("打开主关卡", "打开主关卡再跑"))
    }

    @Test
    fun aResultBeforeTheScreenCaughtUpIsNotAnEdit() {
        val dictation = Dictation("a")
        assertEquals("a one", dictation.heard("a", "one"))
        // 界面还没把上一次填的字传回来，下一个结果就到了
        assertEquals("a one two", dictation.heard("a", "one two"))
    }

    @Test
    fun clearingTheBoxWhileSpeakingStaysCleared() {
        val dictation = Dictation("旧的")
        dictation.heard("旧的", "第一句")
        assertEquals("第二句", dictation.heard("", "第一句第二句"))
    }
}
