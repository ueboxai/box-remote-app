package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.R
import ai.uebox.rebox.data.ModelRef
import ai.uebox.rebox.data.ProjectRef
import ai.uebox.rebox.data.RemoteOptions
import ai.uebox.rebox.ui.components.PulseDot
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
 * 输入框上面那排设置：模型、思考强度、审批档位，新对话还有项目。点一下从底部拉出选择面板。
 *
 * `thinking` 为 null 时不显示思考那一个（新对话还没有设置可查）。`project` 只在 [showProject] 时显示。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBar(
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
) {
    var open by remember { mutableStateOf<Sheet?>(null) }
    var confirmYolo by remember { mutableStateOf(false) }
    val modelName = options.models.firstOrNull { it.ref == model }?.name ?: model?.modelId ?: ""

    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showProject) {
            SettingChip(RbIcons.Folder, project?.name ?: stringResource(R.string.project_none)) { open = Sheet.Project }
        }
        if (modelName.isNotEmpty()) SettingChip(RbIcons.Chip, modelName) { open = Sheet.Model }
        if (thinking != null) SettingChip(RbIcons.Bulb, thinkingLabel(thinking)) { open = Sheet.Thinking }
        SettingChip(
            RbIcons.Shield,
            approvalLabel(approvalMode),
            accent = approvalMode == "yolo",
        ) { open = Sheet.Approval }
    }

    // 确认框放在面板前面：面板关掉时下面会提前返回
    if (confirmYolo) {
        AlertDialog(
            onDismissRequest = { confirmYolo = false },
            containerColor = Rb.colors.surface,
            title = { Text(stringResource(R.string.yolo_title), color = Rb.colors.text) },
            text = { Text(stringResource(R.string.yolo_text), color = Rb.colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmYolo = false
                    onApproval("yolo")
                }) { Text(stringResource(R.string.yolo_confirm), color = Rb.colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmYolo = false }) {
                    Text(stringResource(R.string.cancel), color = Rb.colors.textSecondary)
                }
            },
        )
    }

    val sheet = open ?: return
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { open = null },
        sheetState = state,
        containerColor = Rb.colors.surface,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Rb.colors.borderStrong),
            )
        },
    ) {
        when (sheet) {
            Sheet.Model -> ModelSheet(options, model) {
                onModel(it)
                open = null
            }
            Sheet.Thinking -> ChoiceSheet(
                title = stringResource(R.string.sheet_thinking),
                items = thinkingLevels.map { Choice(it, thinkingLabel(it)) },
                selected = thinking,
            ) {
                onThinking(it)
                open = null
            }
            Sheet.Approval -> ChoiceSheet(
                title = stringResource(R.string.sheet_approval),
                items = options.approvalModes.map { Choice(it, approvalLabel(it), approvalDesc(it)) },
                selected = approvalMode,
            ) {
                open = null
                if (it == "yolo" && approvalMode != "yolo") confirmYolo = true else onApproval(it)
            }
            Sheet.Project -> ChoiceSheet(
                title = stringResource(R.string.sheet_project),
                items = listOf(Choice("", stringResource(R.string.project_none))) +
                    options.projects.map { Choice(it.path ?: it.name, it.name, it.path, live = it.connected) },
                selected = project?.let { it.path ?: it.name } ?: "",
            ) { key ->
                onProject(options.projects.firstOrNull { (it.path ?: it.name) == key }?.ref)
                open = null
            }
        }
    }
}

@Composable
private fun SettingChip(icon: ImageVector, label: String, accent: Boolean = false, onClick: () -> Unit) {
    val colors = Rb.colors
    val tint = if (accent) colors.warning else colors.textSecondary
    Row(
        Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (accent) colors.warningTint else colors.surface)
            .border(1.dp, if (accent) colors.warning.copy(alpha = 0.35f) else colors.border, RoundedCornerShape(16.dp))
            .pressable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(15.dp), tint = tint)
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (accent) colors.warning else colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 180.dp),
        )
    }
}

private data class Choice(val key: String, val label: String, val detail: String? = null, val live: Boolean = false)

@Composable
private fun SheetTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        color = Rb.colors.text,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp),
    )
}

@Composable
private fun ChoiceSheet(title: String, items: List<Choice>, selected: String?, onPick: (String) -> Unit) {
    LazyColumn(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
        item { SheetTitle(title) }
        items(items, key = { it.key }) { choice ->
            ChoiceRow(choice.label, choice.detail, choice.key == selected, live = choice.live) { onPick(choice.key) }
        }
    }
}

@Composable
private fun ModelSheet(options: RemoteOptions, selected: ModelRef?, onPick: (ModelRef) -> Unit) {
    val groups = options.models.groupBy { it.providerName.ifBlank { it.providerId } }
    LazyColumn(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
        item { SheetTitle(stringResource(R.string.sheet_model)) }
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
