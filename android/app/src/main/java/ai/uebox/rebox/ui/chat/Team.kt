package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.R
import ai.uebox.rebox.ReboxApp
import ai.uebox.rebox.data.RemoteTeam
import ai.uebox.rebox.data.TeamJobView
import ai.uebox.rebox.data.TeamLine
import ai.uebox.rebox.data.TeamMemberView
import ai.uebox.rebox.data.TeamTask
import ai.uebox.rebox.ui.components.BrandMark
import ai.uebox.rebox.ui.components.IconAction
import ai.uebox.rebox.ui.components.Markdown
import ai.uebox.rebox.ui.components.Pill
import ai.uebox.rebox.ui.components.PulseDot
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.components.relativeTime
import ai.uebox.rebox.ui.theme.Rb
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ── 队员动态的说法 ───────────────────────────────────────────────────────

/** 电脑给的 `调用 <工具> <目标>` 换成一句人话；不是工具调用的（它说的话）取第一行 */
@Composable
fun activityText(raw: String): String {
    if (!raw.startsWith("调用 ")) return raw.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(80).orEmpty()
    val call = raw.removePrefix("调用 ").trim()
    val tool = call.substringBefore(' ')
    val target = call.substringAfter(' ', "").trim()
    val file = target.substringAfterLast('/').substringAfterLast('\\').takeIf { it.isNotBlank() && !it.contains(' ') }
    return when {
        (tool.startsWith("write_") || tool.startsWith("edit_")) && file != null -> stringResource(R.string.act_edit, file)
        (tool.startsWith("read_") || tool.startsWith("list_") || tool.startsWith("find_") || tool.startsWith("grep_")) && file != null ->
            stringResource(R.string.act_read, file)
        tool.contains("screenshot") -> stringResource(R.string.act_shot)
        tool.endsWith("_run") || tool.contains("playtest") -> stringResource(R.string.act_run)
        tool.endsWith("_check") -> stringResource(R.string.act_check)
        tool == "team_message" || tool == "team_send" -> stringResource(R.string.act_message)
        tool == "team_board" || tool == "team_status" -> stringResource(R.string.act_board)
        tool.startsWith("generate_") -> stringResource(R.string.act_generate)
        else -> stringResource(R.string.act_tool, tool)
    }
}

@Composable
private fun memberLine(member: TeamMemberView): String = when (member.status) {
    "working" -> member.activity?.let { activityText(it) } ?: stringResource(R.string.member_working)
    "waiting" -> stringResource(R.string.member_waiting)
    "assigned" -> member.assignment?.let { stringResource(R.string.member_assigned, it) } ?: stringResource(R.string.member_working)
    "delivered" -> stringResource(R.string.member_delivered)
    "stopped" -> member.reason?.let { stringResource(R.string.member_stopped, it) } ?: stringResource(R.string.member_stopped_plain)
    else -> stringResource(R.string.member_idle)
}

/** 团队此刻在干嘛，一句话 */
@Composable
private fun teamPhase(team: RemoteTeam): String {
    val working = team.members.count { it.status == "working" }
    return when {
        team.awaiting.isNotEmpty() -> stringResource(R.string.team_waiting_for, team.awaiting.joinToString("、"))
        working > 0 -> stringResource(R.string.team_working_count, working)
        team.producer == "working" -> stringResource(R.string.team_planning)
        team.verdict == "pass" -> stringResource(if (team.verdictStale) R.string.team_verdict_stale else R.string.team_verdict_pass)
        team.verdict == "fail" -> stringResource(R.string.team_verdict_fail)
        team.verdict == "blocked" -> stringResource(R.string.team_verdict_blocked)
        else -> stringResource(R.string.team_idle)
    }
}

// ── 头像 ─────────────────────────────────────────────────────────────────

@Composable
private fun statusColor(status: String): Color? {
    val colors = Rb.colors
    return when (status) {
        "working" -> colors.success
        "waiting", "assigned" -> colors.warning
        "stopped" -> colors.danger
        else -> null
    }
}

@Composable
fun MemberAvatar(name: String, status: String, size: Dp = 32.dp, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    Box(modifier.size(size)) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(colors.raised)
                .border(1.5.dp, colors.surface, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                name.take(1).uppercase(),
                style = if (size >= 32.dp) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
        }
        statusColor(status)?.let { color ->
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 1.dp, y = 1.dp)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .padding(2.dp),
            ) { PulseDot(color, pulsing = status == "working", size = if (size >= 32.dp) 8.dp else 6.dp) }
        }
    }
}

// ── 对话顶上那一条 ───────────────────────────────────────────────────────

/** 顶栏下面一条：几个人、在干嘛、任务板进度。点开看详情 */
@Composable
fun TeamStrip(team: RemoteTeam, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    val done = team.board.count { it.status == "done" }
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.raised)
            .pressable(onClick = onOpen)
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 头像叠一排，最多四个
        Box(Modifier.width((24 + 18 * (minOf(team.members.size, 4) - 1).coerceAtLeast(0)).dp).height(26.dp)) {
            team.members.take(4).forEachIndexed { index, member ->
                MemberAvatar(member.name, member.status, 26.dp, Modifier.offset(x = (18 * index).dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.team_people, team.members.size) + " · " + teamPhase(team),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (team.objective.isNotBlank()) {
                Text(
                    team.objective,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (team.board.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text("$done/${team.board.size}", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
        }
        Spacer(Modifier.width(4.dp))
        Icon(RbIcons.Chevron, null, Modifier.size(16.dp), tint = colors.textMuted)
    }
}

// ── 跑着的时候：队员在干什么 ─────────────────────────────────────────────

/** 一轮在跑、团队有动静时，替掉「正在思考」：每个在干活的人一行 */
@Composable
fun TeamLiveFeed(team: RemoteTeam?, feed: List<TeamLine>, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    // 每人只留最新的一步，最近动过的在下面
    val latest = remember(feed) { feed.reversed().distinctBy { it.member.lowercase() }.take(4).reversed() }
    val working = team?.members?.filter { it.status == "working" }.orEmpty()
    val rows: List<Pair<String, String?>> = if (latest.isNotEmpty()) {
        latest.map { it.member to it.text }
    } else {
        working.map { it.name to it.activity }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (name, text) ->
            val member = team?.members?.firstOrNull { it.name.equals(name, ignoreCase = true) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                MemberAvatar(member?.name ?: name, member?.status ?: "working", 22.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    (member?.name ?: name) + " · " + (text?.let { activityText(it) } ?: stringResource(R.string.member_working)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (team != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandMark(16.dp, breathe = true)
                Spacer(Modifier.width(10.dp))
                Text(teamPhase(team), style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
            }
        }
    }
}

// ── 详情面板 ─────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeamSheet(chatId: String, team: RemoteTeam, onDismiss: () -> Unit) {
    val colors = Rb.colors
    var reading by remember { mutableStateOf<TeamJobView?>(null) }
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
        AnimatedContent(
            targetState = reading,
            transitionSpec = {
                val forward = targetState != null
                (slideInHorizontally { if (forward) it / 3 else -it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally { if (forward) -it / 3 else it / 3 } + fadeOut())
            },
            label = "teamPage",
        ) { job ->
            if (job == null) TeamOverview(team) { reading = it } else ReportPage(chatId, job) { reading = null }
        }
    }
}

@Composable
private fun SectionTitle(text: String, trailing: String? = null) {
    val colors = Rb.colors
    Row(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = colors.textMuted, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelLarge, color = colors.textMuted)
    }
}

@Composable
private fun TeamOverview(team: RemoteTeam, onRead: (TeamJobView) -> Unit) {
    val colors = Rb.colors
    Column(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.92f)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
    ) {
        Text(
            team.objective,
            style = MaterialTheme.typography.titleLarge,
            color = colors.text,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Row(
            Modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill(teamPhase(team))
            if (team.deliveries > 0) Pill(stringResource(R.string.team_delivery_count, team.deliveries))
        }

        SectionTitle(stringResource(R.string.team_members))
        team.members.forEach { member -> MemberRow(member) }

        if (team.board.isNotEmpty()) {
            val done = team.board.count { it.status == "done" }
            SectionTitle(stringResource(R.string.team_board), "$done/${team.board.size}")
            LinearProgressIndicator(
                progress = { done.toFloat() / team.board.size },
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 4.dp)
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = colors.success,
                trackColor = colors.border,
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
            // 在做的、卡住的在前，没开始的其次，做完的最后
            val order = listOf("blocked", "doing", "todo", "done")
            team.board.sortedBy { order.indexOf(it.status) }.forEach { task -> TaskRow(task) }
        }

        if (team.jobs.isNotEmpty()) {
            SectionTitle(stringResource(R.string.team_deliveries))
            team.jobs.forEach { job ->
                val working = job.outcome == null &&
                    team.members.any { it.name.equals(job.member, ignoreCase = true) && it.status == "working" }
                JobRow(job, working, onRead)
            }
        }
    }
}

@Composable
private fun MemberRow(member: TeamMemberView) {
    val colors = Rb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MemberAvatar(member.name, member.status, 36.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(member.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.text)
                if (member.role.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        member.role,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
            Text(
                memberLine(member),
                style = MaterialTheme.typography.bodyMedium,
                color = when (member.status) {
                    "stopped" -> colors.danger
                    "working" -> colors.text
                    else -> colors.textSecondary
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        member.model?.let {
            Spacer(Modifier.width(10.dp))
            Text(it, style = MaterialTheme.typography.labelSmall, color = colors.textMuted, maxLines = 1)
        }
    }
}

@Composable
private fun TaskRow(task: TeamTask) {
    val colors = Rb.colors
    val (icon, tint) = when (task.status) {
        "done" -> RbIcons.Check to colors.success
        "doing" -> RbIcons.Tool to colors.text
        "blocked" -> RbIcons.Close to colors.danger
        else -> null to colors.textMuted
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(16.dp), tint = tint)
            } else {
                Box(Modifier.size(12.dp).border(1.5.dp, colors.borderStrong, CircleShape))
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            task.title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (task.status == "done") colors.textMuted else colors.text,
            modifier = Modifier.weight(1f),
        )
        task.owner?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = MaterialTheme.typography.labelMedium, color = colors.textMuted)
        }
    }
}

@Composable
private fun JobRow(job: TeamJobView, working: Boolean, onRead: (TeamJobView) -> Unit) {
    val colors = Rb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(enabled = job.hasReport) { onRead(job) }
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MemberAvatar(job.member, if (job.outcome == null && working) "working" else "idle", 28.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(job.title, style = MaterialTheme.typography.bodyMedium, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    job.member,
                    when (job.outcome) {
                        "done" -> stringResource(R.string.member_delivered)
                        "stopped" -> job.reason?.let { stringResource(R.string.member_stopped, it) } ?: stringResource(R.string.member_stopped_plain)
                        else -> stringResource(if (working) R.string.member_working else R.string.job_open)
                    },
                    relativeTime(job.endedAt ?: job.startedAt),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (job.outcome == "stopped") colors.danger else colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (job.hasReport) Icon(RbIcons.Chevron, null, Modifier.size(16.dp), tint = colors.textMuted)
    }
}

@Composable
private fun ReportPage(chatId: String, job: TeamJobView, onBack: () -> Unit) {
    val colors = Rb.colors
    val report by produceState<String?>(null, job.id) { value = ReboxApp.instance.remote.teamReport(chatId, job.id) ?: "" }
    Column(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.92f)
            .navigationBarsPadding(),
    ) {
        Row(Modifier.padding(start = 8.dp, end = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(RbIcons.Back, stringResource(R.string.back), onBack)
            Column(Modifier.weight(1f)) {
                Text(job.title, style = MaterialTheme.typography.titleMedium, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(job.member, style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            val text = report
            if (text == null) BrandMark(24.dp, breathe = true) else Markdown(text)
        }
    }
}
