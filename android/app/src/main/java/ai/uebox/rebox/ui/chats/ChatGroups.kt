package ai.uebox.rebox.ui.chats

import ai.uebox.rebox.data.ChatSummary

data class ProjectGroup(val name: String, val chats: List<ChatSummary>) {
    val running: Boolean get() = chats.any { it.running }
}

/** 和桌面侧边栏一样分：置顶的、按项目的、没项目的。项目按里面最新一条对话排 */
data class ChatGroups(
    val pinned: List<ChatSummary>,
    val projects: List<ProjectGroup>,
    val rest: List<ChatSummary>,
)

fun groupChats(chats: List<ChatSummary>): ChatGroups {
    val pinned = chats.filter { it.pinned }
    val unpinned = chats.filterNot { it.pinned }
    val projects = unpinned
        .filter { !it.project.isNullOrBlank() }
        .groupBy { it.project!!.trim() }
        .map { (name, items) -> ProjectGroup(name, items.sortedByDescending { it.updatedAt }) }
        .sortedByDescending { group -> group.chats.maxOf { it.updatedAt } }
    val rest = unpinned.filter { it.project.isNullOrBlank() }
    return ChatGroups(pinned, projects, rest)
}
