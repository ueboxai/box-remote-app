package ai.uebox.rebox.ui.chats

import ai.uebox.rebox.ReboxApp
import ai.uebox.rebox.R
import ai.uebox.rebox.core.LinkState
import ai.uebox.rebox.data.ChatSummary
import ai.uebox.rebox.ui.components.BrandMark
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.IconAction
import ai.uebox.rebox.ui.components.LinkBadge
import ai.uebox.rebox.ui.components.LinkDot
import ai.uebox.rebox.ui.components.PulseDot
import ai.uebox.rebox.ui.components.UpdateBanner
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.components.relativeTime
import ai.uebox.rebox.ui.components.settledLink
import ai.uebox.rebox.ui.theme.Rb
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(
    onOpenChat: (String) -> Unit,
    onNewChat: () -> Unit,
    onSettings: () -> Unit,
    onRepair: () -> Unit,
) {
    val remote = ReboxApp.instance.remote
    val colors = Rb.colors
    val host by remote.host.collectAsStateWithLifecycle()
    val link = settledLink(remote.link.collectAsStateWithLifecycle().value)
    val chats by remote.chats.collectAsStateWithLifecycle()
    val loading by remote.chatsLoading.collectAsStateWithLifecycle()
    val features by remote.features.collectAsStateWithLifecycle()
    val canManage = host?.canOperate == true && "manage" in features
    var firstLoad by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var acting by remember { mutableStateOf<ChatSummary?>(null) }
    var renaming by remember { mutableStateOf<ChatSummary?>(null) }
    var deleting by remember { mutableStateOf<ChatSummary?>(null) }
    var archived by remember { mutableStateOf<ChatSummary?>(null) }
    val visible = remember(chats, query) {
        val q = query.trim()
        if (q.isEmpty()) {
            chats
        } else {
            chats.filter { chat ->
                listOfNotNull(chat.title, chat.preview, chat.project).any { it.contains(q, ignoreCase = true) }
            }
        }
    }

    // 返回键先收起搜索
    BackHandler(enabled = searching) {
        searching = false
        query = ""
    }

    fun archive(chat: ChatSummary) {
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        archived = chat
        remote.archive(chat.id)
    }
    LaunchedEffect(archived) {
        if (archived != null) {
            delay(4000)
            archived = null
        }
    }
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var allProjects by rememberSaveable { mutableStateOf(false) }

    fun LazyListScope.chatItems(list: List<ChatSummary>, showProject: Boolean, indent: Boolean = false) {
        items(list, key = { it.id }, contentType = { "chat" }) { chat ->
            val row = @Composable {
                ChatRow(
                    chat,
                    showProject = showProject,
                    indent = indent,
                    onClick = { onOpenChat(chat.id) },
                    onLongClick = if (canManage) {
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            acting = chat
                        }
                    } else {
                        null
                    },
                )
            }
            if (canManage) {
                SwipeToArchive(onArchive = { archive(chat) }, modifier = Modifier.animateItem()) { row() }
            } else {
                Box(Modifier.animateItem()) { row() }
            }
        }
    }

    val listState = rememberLazyListState()
    val collapsed by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 40 } }

    LaunchedEffect(Unit) { remote.refreshChats() }
    LaunchedEffect(loading) { if (!loading) firstLoad = false }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.page),
    ) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏：滚动后标题收进来
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (searching) {
                    SearchField(
                        query,
                        onChange = { query = it },
                        modifier = Modifier.weight(1f),
                    )
                    IconAction(RbIcons.Close, stringResource(R.string.close), {
                        searching = false
                        query = ""
                    })
                } else {
                    BrandMark(20.dp)
                    Spacer(Modifier.width(10.dp))
                    // 在绘制阶段读透明度：渐变的每一帧不用重组整个页面
                    val alpha = animateFloatAsState(if (collapsed) 1f else 0f, label = "title")
                    Text(
                        stringResource(R.string.chats_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.text,
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer { this.alpha = alpha.value },
                    )
                    IconAction(RbIcons.Search, stringResource(R.string.search_hint), { searching = true })
                    IconAction(RbIcons.Sliders, stringResource(R.string.settings), onSettings)
                }
            }

            PullToRefreshBox(
                isRefreshing = loading && !firstLoad,
                onRefresh = { remote.refreshChats() },
                modifier = Modifier.weight(1f),
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = 120.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (!searching) item {
                        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp)) {
                            Text(
                                stringResource(R.string.chats_title),
                                style = MaterialTheme.typography.displaySmall,
                                color = colors.text,
                            )
                            Spacer(Modifier.height(8.dp))
                            HostSwitcher(link)
                        }
                    }
                    if (link == LinkState.Unauthorized) {
                        item { RepairBanner(onRepair) }
                    }
                    if (!searching) item(key = "update", contentType = "update") { UpdateBanner() }
                    if (visible.isEmpty() && !loading) {
                        item {
                            Text(
                                stringResource(if (query.isBlank()) R.string.chats_empty else R.string.search_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textMuted,
                                modifier = Modifier.padding(20.dp),
                            )
                        }
                    }
                    val groups = if (query.isBlank()) groupChats(visible) else null
                    if (groups == null || groups.projects.isEmpty()) {
                        chatItems(visible, showProject = true)
                    } else {
                        chatItems(groups.pinned, showProject = true)
                        item(key = "section:projects", contentType = "section") {
                            SectionLabel(stringResource(R.string.sheet_project), Modifier.animateItem())
                        }
                        val shown = if (allProjects) groups.projects else groups.projects.take(PROJECTS_SHOWN)
                        shown.forEach { group ->
                            val open = group.name in expanded
                            item(key = "project:${group.name}", contentType = "project") {
                                ProjectHeader(
                                    group,
                                    open,
                                    onClick = { expanded = if (open) expanded - group.name else expanded + group.name },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                            if (open) chatItems(group.chats, showProject = false, indent = true)
                        }
                        if (shown.size < groups.projects.size) {
                            item(key = "projects:more", contentType = "more") {
                                ShowMore(onClick = { allProjects = true }, modifier = Modifier.animateItem())
                            }
                        }
                        if (groups.rest.isNotEmpty()) {
                            item(key = "section:chats", contentType = "section") {
                                SectionLabel(stringResource(R.string.chats_title), Modifier.animateItem())
                            }
                            chatItems(groups.rest, showProject = true)
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = host?.canOperate == true && link != LinkState.Unauthorized,
            enter = scaleIn() + fadeIn(),
            exit = scaleOut() + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(20.dp),
        ) {
            Row(
                Modifier
                    .shadow(16.dp, RoundedCornerShape(20.dp), ambientColor = colors.text.copy(alpha = 0.2f))
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.inverse)
                    .pressable(onClick = onNewChat)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(RbIcons.Plus, null, Modifier.size(20.dp), tint = colors.onInverse)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.chat_new), style = MaterialTheme.typography.labelLarge, color = colors.onInverse)
            }
        }

        AnimatedVisibility(
            visible = archived != null,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 16.dp, bottom = 24.dp),
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.inverse)
                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.chat_archived), style = MaterialTheme.typography.bodyMedium, color = colors.onInverse)
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    val chat = archived ?: return@TextButton
                    archived = null
                    scope.launch { remote.unarchive(chat) }
                }) { Text(stringResource(R.string.undo), color = colors.onInverse, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }

    acting?.let { chat ->
        ChatActions(
            chat,
            onDismiss = { acting = null },
            onRename = {
                acting = null
                renaming = chat
            },
            onPin = {
                acting = null
                scope.launch { remote.pin(chat.id, !chat.pinned) }
            },
            onArchive = {
                acting = null
                archive(chat)
            },
            onDelete = {
                acting = null
                deleting = chat
            },
        )
    }

    renaming?.let { chat ->
        RenameDialog(chat.title, onDismiss = { renaming = null }) { title ->
            renaming = null
            scope.launch { remote.rename(chat.id, title) }
        }
    }

    deleting?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = colors.surface,
            title = { Text(stringResource(R.string.delete_title), color = colors.text) },
            text = { Text(chat.title, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch { remote.delete(chat.id) }
                }) { Text(stringResource(R.string.chat_delete), color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel), color = colors.textSecondary) }
            },
        )
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(colors.raised)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RbIcons.Search, null, Modifier.size(18.dp), tint = colors.textMuted)
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.text),
            cursorBrush = SolidColor(colors.text),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(stringResource(R.string.search_hint), style = MaterialTheme.typography.bodyLarge, color = colors.textMuted)
                    }
                    inner()
                }
            },
        )
    }
}

/** 左滑归档 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToArchive(onArchive: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = Rb.colors
    val state = rememberSwipeToDismissBoxState()
    // 列表按 id 存着滑动状态：撤销归档后这一行回来时还是滑走的样子，先拉回原位
    LaunchedEffect(state) {
        if (state.currentValue != SwipeToDismissBoxValue.Settled) state.snapTo(SwipeToDismissBoxValue.Settled)
    }
    // 没在滑的行不排背景里的图标和字
    val swiping by remember(state) { derivedStateOf { state.dismissDirection != SwipeToDismissBoxValue.Settled } }
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) onArchive() },
        backgroundContent = {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.raised)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                if (swiping) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(RbIcons.Archive, null, Modifier.size(20.dp), tint = colors.textSecondary)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.chat_archive), style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
                    }
                }
            }
        },
    ) {
        Box(Modifier.background(colors.page)) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatActions(
    chat: ChatSummary,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onPin: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = Rb.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.borderStrong),
            )
        },
    ) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(
                chat.title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 8.dp),
            )
            ActionRow(RbIcons.Pencil, stringResource(R.string.chat_rename), onClick = onRename)
            ActionRow(RbIcons.Pin, stringResource(if (chat.pinned) R.string.chat_unpin else R.string.chat_pin), onClick = onPin)
            ActionRow(RbIcons.Archive, stringResource(R.string.chat_archive), onClick = onArchive)
            ActionRow(RbIcons.Trash, stringResource(R.string.chat_delete), danger = true, onClick = onDelete)
        }
    }
}

@Composable
private fun ActionRow(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val colors = Rb.colors
    val tint = if (danger) colors.danger else colors.text
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = tint)
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val colors = Rb.colors
    var text by remember { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text(stringResource(R.string.chat_rename), color = colors.text) },
        text = {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.text),
                cursorBrush = SolidColor(colors.text),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.raised)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(text.text.trim()) },
                enabled = text.text.isNotBlank(),
            ) { Text(stringResource(R.string.save), color = colors.text) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = colors.textSecondary) }
        },
    )
}

@Composable
private fun RepairBanner(onRepair: () -> Unit) {
    val colors = Rb.colors
    Row(
        Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.dangerTint)
            .pressable(onClick = onRepair)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.link_unauthorized_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.danger,
            modifier = Modifier.weight(1f),
        )
        Icon(RbIcons.Chevron, null, Modifier.size(18.dp), tint = colors.danger)
    }
}

private const val PREVIEW_CHARS = 160

/** 项目多时先列这么多个，其余点「显示更多」 */
private const val PROJECTS_SHOWN = 5

/** 项目里的对话缩进到和项目名对齐：20 边距 + 18 图标 + 10 间距 */
private val INDENT = 48.dp

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = Rb.colors.textMuted,
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun ProjectHeader(group: ProjectGroup, open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    val turn by animateFloatAsState(if (open) 0f else -90f, label = "chevron")
    Row(
        modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RbIcons.Folder, null, Modifier.size(18.dp), tint = colors.textSecondary)
        Spacer(Modifier.width(10.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                group.name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (group.running && !open) {
                Spacer(Modifier.width(8.dp))
                PulseDot(colors.success, pulsing = true)
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(RbIcons.ChevronDown, null, Modifier.size(18.dp).rotate(turn), tint = colors.textMuted)
    }
}

@Composable
private fun ShowMore(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.show_more),
        style = MaterialTheme.typography.labelLarge,
        color = Rb.colors.textSecondary,
        modifier = modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .padding(start = INDENT, end = 20.dp, top = 12.dp, bottom = 12.dp),
    )
}

@Composable
private fun ChatRow(
    chat: ChatSummary,
    showProject: Boolean,
    indent: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = Rb.colors
    Row(
        modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = if (indent) INDENT else 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (chat.running) {
                    PulseDot(colors.success, pulsing = true)
                    Spacer(Modifier.width(8.dp))
                } else if (chat.pinned) {
                    Icon(RbIcons.Pin, null, Modifier.size(14.dp), tint = colors.textMuted)
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    chat.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (!chat.preview.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    // 只显示两行，长预览不整段拿去排版
                    remember(chat.preview) { chat.preview.take(PREVIEW_CHARS) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showProject && !chat.project.isNullOrBlank()) {
                    Text(chat.project, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, maxLines = 1)
                }
                Text(
                    if (chat.running) stringResource(R.string.running) else relativeTime(chat.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (chat.running) colors.success else colors.textMuted,
                )
            }
        }
    }
}

/** 当前电脑：状态点 + 名字；配了不止一台时点开能切换 */
@Composable
private fun HostSwitcher(link: LinkState) {
    val app = ReboxApp.instance
    val colors = Rb.colors
    val host by app.remote.host.collectAsStateWithLifecycle()
    val hosts by app.store.hosts.collectAsStateWithLifecycle(emptyList())
    var open by remember { mutableStateOf(false) }
    val many = hosts.size > 1
    Box {
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .pressable(enabled = many) { open = true }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LinkDot(link)
            Spacer(Modifier.width(8.dp))
            Text(
                listOfNotNull(host?.product, host?.name).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
            )
            if (many) {
                Spacer(Modifier.width(2.dp))
                Icon(RbIcons.ChevronDown, null, Modifier.size(16.dp), tint = colors.textMuted)
            }
            if (link != LinkState.Online) {
                Spacer(Modifier.width(10.dp))
                LinkBadge(link, showDot = false)
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = colors.surface,
            border = BorderStroke(1.dp, colors.border),
            shadowElevation = 12.dp,
        ) {
            hosts.forEach { item ->
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(if (item.viaRelay) RbIcons.Cloud else RbIcons.Desktop, null, Modifier.size(20.dp), tint = colors.textSecondary)
                    },
                    text = {
                        Column {
                            Text(item.name, style = MaterialTheme.typography.titleMedium, color = colors.text)
                            Text(
                                listOfNotNull(
                                    item.product,
                                    stringResource(if (item.viaRelay) R.string.host_relay else R.string.host_lan),
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                    },
                    trailingIcon = {
                        if (item.id == host?.id) Icon(RbIcons.Check, null, Modifier.size(18.dp), tint = colors.success)
                    },
                    onClick = {
                        open = false
                        if (item.id != host?.id) app.remote.switchHost(item.id)
                    },
                )
            }
        }
    }
}
