package ai.uebox.rebox

import ai.uebox.rebox.data.ChatSummary
import ai.uebox.rebox.ui.chats.groupChats
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatGroupsTest {
    private fun chat(id: String, at: Long, project: String? = null, pinned: Boolean = false) =
        ChatSummary(id = id, title = id, updatedAt = at, project = project, pinned = pinned)

    @Test
    fun splitsPinnedProjectsAndRest() {
        val groups = groupChats(
            listOf(
                chat("p", 50, project = "A", pinned = true),
                chat("a1", 10, project = "A"),
                chat("b1", 40, project = "B"),
                chat("a2", 30, project = "A"),
                chat("x", 20),
                chat("blank", 5, project = " "),
            ),
        )
        assertEquals(listOf("p"), groups.pinned.map { it.id })
        assertEquals(listOf("B", "A"), groups.projects.map { it.name })
        assertEquals(listOf("a2", "a1"), groups.projects[1].chats.map { it.id })
        assertEquals(listOf("x", "blank"), groups.rest.map { it.id })
    }
}
