package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.R
import ai.uebox.rebox.ReboxApp
import ai.uebox.rebox.data.DiffLine
import ai.uebox.rebox.data.FileChangeRef
import ai.uebox.rebox.data.FileDiff
import ai.uebox.rebox.data.GoalState
import ai.uebox.rebox.ui.components.BrandMark
import ai.uebox.rebox.ui.components.IconAction
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.theme.Rb
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 对话顶上那一条：在追的目标，进行中还是已达成。点一下展开全文 */
@Composable
fun GoalStrip(goal: GoalState, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    var expanded by remember(goal.objective) { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.raised)
            .pressable { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = if (expanded) Alignment.Top else Alignment.CenterVertically,
    ) {
        Icon(RbIcons.Target, null, Modifier.size(18.dp), tint = if (goal.settled) colors.success else colors.textSecondary)
        Spacer(Modifier.width(10.dp))
        Text(
            goal.objective,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.text,
            maxLines = if (expanded) 8 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            stringResource(if (goal.settled) R.string.goal_settled else R.string.goal_active),
            style = MaterialTheme.typography.labelMedium,
            color = if (goal.settled) colors.success else colors.textSecondary,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (goal.settled) colors.successTint else colors.surface)
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** 回复下面那一行：改了几个文件、一共加减多少行。点开看列表 */
@Composable
fun ChangesRow(changes: List<FileChangeRef>, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    val added = changes.filter { it.added >= 0 }.sumOf { it.added }
    val removed = changes.filter { it.removed >= 0 }.sumOf { it.removed }
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(colors.raised)
            .pressable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RbIcons.File, null, Modifier.size(15.dp), tint = colors.textSecondary)
        Spacer(Modifier.width(7.dp))
        Text(pluralStringResource(R.plurals.changes_count, changes.size, changes.size), style = MaterialTheme.typography.labelLarge, color = colors.text)
        LineCounts(added, removed, Modifier.padding(start = 8.dp))
        Spacer(Modifier.width(4.dp))
        Icon(RbIcons.Chevron, null, Modifier.size(14.dp), tint = colors.textMuted)
    }
}

@Composable
private fun LineCounts(added: Int, removed: Int, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (added > 0) Text("+$added", style = MaterialTheme.typography.labelLarge, color = colors.success)
        if (removed > 0) Text("−$removed", style = MaterialTheme.typography.labelLarge, color = colors.danger)
    }
}

/** 改了的文件列表；点一个看差异 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangesSheet(chatId: String, changes: List<FileChangeRef>, onDismiss: () -> Unit) {
    val colors = Rb.colors
    var viewing by remember { mutableStateOf<FileChangeRef?>(null) }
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
        Column(
            Modifier
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
        ) {
            Text(
                pluralStringResource(R.plurals.changes_count, changes.size, changes.size),
                style = MaterialTheme.typography.titleLarge,
                color = colors.text,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp),
            )
            changes.forEach { change ->
                val name = change.path.substringAfterLast('/').substringAfterLast('\\')
                val folder = change.path.dropLast(name.length).trimEnd('/', '\\')
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pressable { viewing = change }
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(RbIcons.File, null, Modifier.size(20.dp), tint = colors.textSecondary)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (folder.isNotEmpty()) {
                            Text(
                                folder,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.StartEllipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    if (change.created) {
                        Text(
                            stringResource(R.string.change_created),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.success,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(colors.successTint)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    } else {
                        LineCounts(change.added, change.removed)
                    }
                }
            }
        }
    }
    viewing?.let { change -> DiffViewer(chatId, change) { viewing = null } }
}

/** 一个文件的差异：加的行绿底，删的行红底，没动的一段折成一行 */
@Composable
private fun DiffViewer(chatId: String, change: FileChangeRef, onClose: () -> Unit) {
    val colors = Rb.colors
    val diff by produceState<Result<FileDiff>?>(null, change.id) {
        value = runCatching { ReboxApp.instance.remote.diff(chatId, change.id) }
    }
    val name = change.path.substringAfterLast('/').substringAfterLast('\\')
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(colors.page),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(RbIcons.Back, stringResource(R.string.back), onClose)
                Spacer(Modifier.width(4.dp))
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!change.created) LineCounts(change.added, change.removed, Modifier.padding(end = 14.dp))
            }
            val result = diff
            when {
                result == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { BrandMark(28.dp, breathe = true) }
                result.isFailure -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text(stringResource(R.string.err_generic), color = colors.textMuted)
                }
                else -> {
                    val loaded = result.getOrThrow()
                    val gutter = (loaded.lines.maxOfOrNull { maxOf(it.oldLine ?: 0, it.newLine ?: 0) } ?: 0).toString().length
                    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding()) {
                        itemsIndexed(loaded.lines) { _, line -> DiffRow(line, gutter) }
                        if (loaded.truncated) {
                            item {
                                Text(
                                    stringResource(R.string.diff_truncated),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffRow(line: DiffLine, gutter: Int) {
    val colors = Rb.colors
    if (line.kind == "gap") {
        Text(
            pluralStringResource(R.plurals.diff_gap, line.count, line.count),
            style = MaterialTheme.typography.labelMedium,
            color = colors.textMuted,
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.raised)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        )
        return
    }
    val (background, mark, tint) = when (line.kind) {
        "add" -> Triple(colors.successTint, "+", colors.success)
        "remove" -> Triple(colors.dangerTint, "−", colors.danger)
        else -> Triple(androidx.compose.ui.graphics.Color.Transparent, " ", colors.textMuted)
    }
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 18.sp)
    Row(
        Modifier
            .fillMaxWidth()
            .background(background)
            .padding(start = 8.dp, end = 12.dp, top = 1.dp, bottom = 1.dp),
    ) {
        Text(
            // 删掉的行标原文件的行号，其余按改后的文件
            (if (line.kind == "remove") line.oldLine else line.newLine)?.toString()?.padStart(gutter) ?: " ".repeat(gutter),
            style = mono,
            color = colors.textMuted,
            modifier = Modifier.widthIn(min = (gutter * 8 + 4).dp),
        )
        Text(mark, style = mono.copy(fontWeight = FontWeight.Bold), color = tint, modifier = Modifier.padding(horizontal = 6.dp))
        Text(line.text.orEmpty(), style = mono, color = colors.text, modifier = Modifier.weight(1f))
    }
}
