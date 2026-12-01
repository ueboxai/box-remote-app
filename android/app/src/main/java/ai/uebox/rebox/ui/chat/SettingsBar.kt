package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.data.ContextUsage
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.CircularProgressIndicator
import kotlin.math.roundToInt
import ai.uebox.rebox.R
import ai.uebox.rebox.data.ModelRef
import ai.uebox.rebox.data.ProjectRef
import ai.uebox.rebox.data.RemoteOptions
import ai.uebox.rebox.ui.components.PulseDot
import ai.uebox.rebox.ui.components.IconAction
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.theme.Rb
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private enum class Sheet { Model, Thinking, Approval, Project }

/**
 * 对话页顶栏右边的设置按钮：模型、思考强度、审批档位，新对话还有项目。平时只占一个小图标，
 * 点开从底部拉出面板，先列出各项当前值，点一项再选。开着完全访问时按钮是琥珀色，风险一直看得见。
 *
 * `thinking` 为 null 时不列思考那一项（新对话还没有设置可查）。项目只在 [showProject] 时列。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatSettingsButton(
    options: RemoteOptions,
    model: ModelRef?,
    approvalMode: String,
    thinking: String?,
    thinkingLevels: List<String>,
    showProject: Boolean,
    project: ProjectRef?,
    onModel: (ModelRef) -> Unit,
    onThinking: (String) -> Unit,
    onApproval: (String) -> Unit,
    onProject: (ProjectRef?) -> Unit,
    modifier: Modifier = Modifier,
    context: ContextUsage? = null,
    compacting: Boolean = false,
    onCompact: (() -> Unit)? = null,
) {
    val colors = Rb.colors
    var open by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf<Sheet?>(null) }
    var confirmYolo by remember { mutableStateOf(false) }
    val modelName = options.models.firstOrNull { it.ref == model }?.name ?: model?.modelId ?: ""
    val yolo = approvalMode == "yolo"

    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(if (yolo) colors.warningTint else androidx.compose.ui.graphics.Color.Transparent)
            .pressable {
                page = null
                open = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            RbIcons.Sliders,
            stringResource(R.string.chat_settings),
            Modifier.size(20.dp),
            tint = if (yolo) colors.warning else colors.text,
        )
    }

    // 确认框放在面板前面：面板关掉时下面会提前返回
    if (confirmYolo) {
        AlertDialog(
            onDismissRequest = { confirmYolo = false },
            containerColor = colors.surface,
            title = { Text(stringResource(R.string.yolo_title), color = colors.text) },
            text = { Text(stringResource(R.string.yolo_text), color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmYolo = false
                    onApproval("yolo")
                }) { Text(stringResource(R.string.yolo_confirm), color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmYolo = false }) {
                    Text(stringResource(R.string.cancel), color = colors.textSecondary)
                }
            },
        )
    }

    if (!open) return
    val close = {
        open = false
        page = null
    }
    ModalBottomSheet(
        onDismissRequest = close,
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
            targetState = page,
            transitionSpec = {
                val forward = targetState != null
                (slideInHorizontally { if (forward) it / 3 else -it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally { if (forward) -it / 3 else it / 3 } + fadeOut())
            },
            label = "settingsPage",
        ) { current ->
            when (current) {
                null -> Overview(
                    rows = buildList {
                        if (showProject) {
                            add(SettingRow(Sheet.Project, RbIcons.Folder, stringResource(R.string.sheet_project), project?.name ?: stringResource(R.string.project_none)))
                        }
                        if (modelName.isNotEmpty()) add(SettingRow(Sheet.Model, RbIcons.Chip, stringResource(R.string.sheet_model), modelName))
                        if (thinking != null) add(SettingRow(Sheet.Thinking, RbIcons.Bulb, stringResource(R.string.sheet_thinking), thinkingLabel(thinking)))
                        add(SettingRow(Sheet.Approval, RbIcons.Shield, stringResource(R.string.sheet_approval), approvalLabel(approvalMode), accent = yolo))
                    },
                    onOpen = { page = it },
                    footer = context?.let { usage ->
                        { ContextRow(usage, compacting, onCompact) }
                    },
                )
                Sheet.Model -> ModelSheet(options, model, onBack = { page = null }) {
                    onModel(it)
                    close()
                }
                Sheet.Thinking -> ChoiceSheet(
                    title = stringResource(R.string.sheet_thinking),
                    items = thinkingLevels.map { Choice(it, thinkingLabel(it)) },
                    selected = thinking,
                    onBack = { page = null },
                ) {
                    onThinking(it)
                    close()
                }
                Sheet.Approval -> ChoiceSheet(
                    title = stringResource(R.string.sheet_approval),
                    items = options.approvalModes.map { Choice(it, approvalLabel(it), approvalDesc(it)) },
                    selected = approvalMode,
                    onBack = { page = null },
                ) {
                    close()
                    if (it == "yolo" && !yolo) confirmYolo = true else onApproval(it)
                }
                Sheet.Project -> ChoiceSheet(
                    title = stringResource(R.string.sheet_project),
                    items = listOf(Choice("", stringResource(R.string.project_none))) +
                        options.projects.map { Choice(it.path ?: it.name, it.name, it.path, live = it.connected) },
                    selected = project?.let { it.path ?: it.name } ?: "",
                    onBack = { page = null },
                ) { key ->
                    onProject(options.projects.firstOrNull { (it.path ?: it.name) == key }?.ref)
                    close()
                }
            }
        }
    }
}

private class SettingRow(val sheet: Sheet, val icon: ImageVector, val label: String, val value: String, val accent: Boolean = false)

/** 面板第一页：每项一行，右边是当前值 */
@Composable
private fun Overview(rows: List<SettingRow>, onOpen: (Sheet) -> Unit, footer: (@Composable () -> Unit)? = null) {
    val colors = Rb.colors
    Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
        SheetTitle(stringResource(R.string.chat_settings))
        rows.forEach { row ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressable { onOpen(row.sheet) }
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(row.icon, null, Modifier.size(20.dp), tint = if (row.accent) colors.warning else colors.textSecondary)
                Spacer(Modifier.width(16.dp))
                Text(row.label, style = MaterialTheme.typography.bodyLarge, color = colors.text, modifier = Modifier.weight(1f))
                Text(
                    row.value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (row.accent) colors.warning else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 180.dp),
                )
                Spacer(Modifier.width(6.dp))
                Icon(RbIcons.Chevron, null, Modifier.size(16.dp), tint = colors.textMuted)
            }
        }
        footer?.invoke()
    }
}

/** 上下文用了多少，旁边一个压缩按钮 */
@Composable
private fun ContextRow(usage: ContextUsage, compacting: Boolean, onCompact: (() -> Unit)?) {
    val colors = Rb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RbIcons.Gauge, null, Modifier.size(20.dp), tint = colors.textSecondary)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.context_label), style = MaterialTheme.typography.bodyLarge, color = colors.text, modifier = Modifier.weight(1f))
                Text(
                    "${(usage.fraction * 100).roundToInt()}% · ${shortTokens(usage.tokens)} / ${shortTokens(usage.contextWindow)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                )
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { usage.fraction },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = if (usage.fraction >= 0.8f) colors.warning else colors.text,
                trackColor = colors.border,
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
        if (onCompact != null) {
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(colors.raised)
                    .pressable(enabled = !compacting, onClick = onCompact)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (compacting) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = colors.text, strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.compact), style = MaterialTheme.typography.labelLarge, color = colors.text)
                }
            }
        }
    }
}

/** 123456 → 123K，1234567 → 1.2M */
private fun shortTokens(value: Long): String = when {
    value >= 1_000_000 -> String.format(java.util.Locale.ROOT, "%.1fM", value / 1_000_000.0).replace(".0M", "M")
    value >= 1_000 -> "${(value / 1000.0).roundToInt()}K"
    else -> value.toString()
}

private data class Choice(val key: String, val label: String, val detail: String? = null, val live: Boolean = false)

@Composable
private fun SheetTitle(text: String, onBack: (() -> Unit)? = null) {
    Row(
        Modifier.padding(start = if (onBack != null) 8.dp else 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconAction(RbIcons.Back, stringResource(R.string.back), onBack)
        Text(text, style = MaterialTheme.typography.titleLarge, color = Rb.colors.text)
    }
}

@Composable
private fun ChoiceSheet(
    title: String,
    items: List<Choice>,
    selected: String?,
    onBack: () -> Unit,
    onPick: (String) -> Unit,
) {
    LazyColumn(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
        item { SheetTitle(title, onBack) }
        items(items, key = { it.key }) { choice ->
            ChoiceRow(choice.label, choice.detail, choice.key == selected, live = choice.live) { onPick(choice.key) }
        }
    }
}

@Composable
private fun ModelSheet(options: RemoteOptions, selected: ModelRef?, onBack: () -> Unit, onPick: (ModelRef) -> Unit) {
    val groups = options.models.groupBy { it.providerName.ifBlank { it.providerId } }
    LazyColumn(Modifier.navigationBarsPadding().padding(bottom = 12.dp).heightIn(max = 560.dp)) {
        item { SheetTitle(stringResource(R.string.sheet_model), onBack) }
        groups.forEach { (provider, models) ->
            item(key = "h-$provider") {
                Text(
                    provider.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Rb.colors.textMuted,
                    modifier = Modifier.padding(start = 24.dp, top = 14.dp, bottom = 4.dp),
                )
            }
            items(models, key = { "${it.providerId}/${it.modelId}" }) { model ->
                ChoiceRow(model.name, null, model.ref == selected, badge = model.badge) { onPick(model.ref) }
            }
        }
    }
}

@Composable
private fun ChoiceRow(
    label: String,
    detail: String?,
    selected: Boolean,
    badge: String? = null,
    live: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = Rb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (live) {
                    PulseDot(colors.success, pulsing = false)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!badge.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.raised)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (selected) Icon(RbIcons.Check, null, Modifier.size(20.dp), tint = colors.text)
        }
    }
}

@Composable
fun thinkingLabel(level: String): String = stringResource(
    when (level) {
        "off" -> R.string.thinking_off
        "minimal" -> R.string.thinking_minimal
        "low" -> R.string.thinking_low
        "medium" -> R.string.thinking_medium
        "high" -> R.string.thinking_high
        "xhigh" -> R.string.thinking_xhigh
        "max" -> R.string.thinking_max
        else -> R.string.thinking_auto
    },
)

@Composable
fun approvalLabel(mode: String): String = stringResource(
    when (mode) {
        "read-only" -> R.string.approval_read_only
        "ask" -> R.string.approval_ask
        "yolo" -> R.string.approval_yolo
        else -> R.string.approval_auto_edit
    },
)

@Composable
private fun approvalDesc(mode: String): String = stringResource(
    when (mode) {
        "read-only" -> R.string.approval_read_only_desc
        "ask" -> R.string.approval_ask_desc
        "yolo" -> R.string.approval_yolo_desc
        else -> R.string.approval_auto_edit_desc
    },
)
