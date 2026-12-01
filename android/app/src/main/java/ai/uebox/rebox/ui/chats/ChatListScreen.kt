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
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.components.relativeTime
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    val link by remote.link.collectAsStateWithLifecycle()
    val chats by remote.chats.collectAsStateWithLifecycle()
    val loading by remote.chatsLoading.collectAsStateWithLifecycle()
    var firstLoad by remember { mutableStateOf(true) }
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
                BrandMark(20.dp)
                Spacer(Modifier.width(10.dp))
                val alpha by animateFloatAsState(if (collapsed) 1f else 0f, label = "title")
                Text(
                    stringResource(R.string.chats_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.text,
                    modifier = Modifier
                        .weight(1f)
                        .alpha(alpha),
                )
                IconAction(RbIcons.Sliders, stringResource(R.string.settings), onSettings)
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
                    item {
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
                    if (chats.isEmpty() && !loading) {
                        item {
                            Text(
                                stringResource(R.string.chats_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textMuted,
                                modifier = Modifier.padding(20.dp),
                            )
                        }
                    }
                    items(chats, key = { it.id }) { chat ->
                        ChatRow(chat, onClick = { onOpenChat(chat.id) }, modifier = Modifier.animateItem())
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
    }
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

@Composable
private fun ChatRow(chat: ChatSummary, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    Row(
        modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (chat.running) {
                    PulseDot(colors.success, pulsing = true)
                    Spacer(Modifier.width(8.dp))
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
                    chat.preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!chat.project.isNullOrBlank()) {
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
