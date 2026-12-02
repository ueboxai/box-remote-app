package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.data.SkillRef
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontFamily
import ai.uebox.rebox.R
import ai.uebox.rebox.core.Attachment
import ai.uebox.rebox.data.ChatMessage
import ai.uebox.rebox.ui.components.Pill
import ai.uebox.rebox.ui.components.RbIcons
import ai.uebox.rebox.ui.components.pressable
import ai.uebox.rebox.ui.theme.Rb
import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 「+」弹出来的：拍照、照片、文件，下面是目标 / 团队模式和技能（点了插进输入框开头） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachSheet(
    onDismiss: () -> Unit,
    canAttach: Boolean,
    onCamera: () -> Unit,
    onPhotos: () -> Unit,
    onFiles: () -> Unit,
    skills: List<SkillRef>,
    onInsert: (String) -> Unit,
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
        val screenHeight = LocalConfiguration.current.screenHeightDp
        val density = LocalDensity.current
        val ime = WindowInsets.ime
        // 横屏、分屏时屏幕矮，键盘弹出来时剩下的也矮：上面几行就把高度占完了，
        // 单独滚的技能列表一行都露不出来。这时整块一起滚
        val short by remember(screenHeight, density, ime) {
            derivedStateOf { screenHeight - ime.getBottom(density) / density.density < SHORT_SCREEN_DP }
        }
        var query by rememberSaveable { mutableStateOf("") }
        val shown = remember(skills, query) {
            val q = query.trim()
            if (q.isEmpty()) {
                skills
            } else {
                // 列表上显示的是 label，搜的时候也要认它
                skills.filter { skill ->
                    listOf(skill.label.orEmpty(), skill.name, skill.description).any { it.contains(q, ignoreCase = true) }
                }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .then(
                    if (short) Modifier.verticalScroll(rememberScrollState()) else Modifier.heightIn(max = screenHeight.dp * 0.75f),
                )
                .navigationBarsPadding(),
        ) {
            if (canAttach) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AttachTile(RbIcons.Camera, stringResource(R.string.attach_camera), onCamera, Modifier.weight(1f))
                    AttachTile(RbIcons.Photo, stringResource(R.string.attach_photos), onPhotos, Modifier.weight(1f))
                    AttachTile(RbIcons.File, stringResource(R.string.attach_files), onFiles, Modifier.weight(1f))
                }
            }
            InsertRow(RbIcons.Target, stringResource(R.string.mode_goal), code = "/goal") { onInsert("/goal") }
            InsertRow(RbIcons.Team, stringResource(R.string.mode_team), code = "/team") { onInsert("/team") }
            if (skills.isNotEmpty()) {
                Text(
                    stringResource(R.string.skills_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textMuted,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
                )
                if (skills.size > SKILL_SEARCH_MIN) {
                    SkillSearch(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                }
                if (short) {
                    shown.forEach { SkillRow(it, onInsert) }
                    if (shown.isEmpty()) SkillsEmpty()
                    Spacer(Modifier.height(16.dp))
                } else {
                    LazyColumn(
                        Modifier.weight(1f, fill = false),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        items(shown) { SkillRow(it, onInsert) }
                        if (shown.isEmpty()) item { SkillsEmpty() }
                    }
                }
            } else {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** 技能多于这个数才出搜索框 */
private const val SKILL_SEARCH_MIN = 6

/** 屏幕（扣掉键盘）矮于这个高度（dp）时面板整块滚动 */
private const val SHORT_SCREEN_DP = 600

@Composable
private fun SkillRow(skill: SkillRef, onInsert: (String) -> Unit) {
    InsertRow(RbIcons.Spark, skill.label ?: skill.name, detail = skill.description.takeIf { it.isNotBlank() }) {
        onInsert("\$${skill.name}")
    }
}

@Composable
private fun SkillsEmpty() {
    Text(
        stringResource(R.string.skills_search_empty),
        style = MaterialTheme.typography.bodyMedium,
        color = Rb.colors.textMuted,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
    )
}

@Composable
private fun SkillSearch(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = Rb.colors
    Row(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(colors.raised)
            .padding(start = 14.dp, end = 6.dp),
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
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(stringResource(R.string.skills_search_hint), style = MaterialTheme.typography.bodyLarge, color = colors.textMuted)
                    }
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .pressable { onChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(RbIcons.Close, stringResource(R.string.remove), Modifier.size(14.dp), tint = colors.textMuted)
            }
        }
    }
}

@Composable
private fun InsertRow(icon: ImageVector, label: String, code: String? = null, detail: String? = null, onClick: () -> Unit) {
    val colors = Rb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = colors.textSecondary)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (code != null) {
            Spacer(Modifier.width(12.dp))
            Text(code, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), color = colors.textMuted)
        }
    }
}

@Composable
private fun AttachTile(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier) {
    val colors = Rb.colors
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.raised)
            .pressable(onClick = onClick)
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = colors.text)
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
    }
}

/** 输入框上方选好的模式和技能，发出去时拼在正文前面；点一下去掉 */
@Composable
fun ModeTray(tokens: List<String>, onRemove: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 6.dp),
    ) {
        items(tokens, key = { it }) { token -> ModeChip(token) { onRemove(token) } }
    }
}

@Composable
private fun ModeChip(token: String, onRemove: () -> Unit) {
    val colors = Rb.colors
    val (icon, label) = when (token) {
        "/goal" -> RbIcons.Target to stringResource(R.string.mode_goal)
        "/team" -> RbIcons.Team to stringResource(R.string.mode_team)
        else -> RbIcons.Spark to token.removePrefix("$")
    }
    Row(
        Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(colors.raised)
            .pressable(onClick = onRemove)
            .padding(start = 12.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = colors.text)
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp),
        )
        Spacer(Modifier.width(8.dp))
        Icon(RbIcons.Close, stringResource(R.string.remove), Modifier.size(12.dp), tint = colors.textMuted)
    }
}

/** 输入框上方那一排待发的附件 */
@Composable
fun AttachmentTray(
    items: List<Attachment>,
    onRemove: (Attachment) -> Unit,
    onRetry: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 6.dp),
    ) {
        items(items, key = { it.key }) { item ->
            if (item.isImage) ImageChip(item, onRemove, onRetry) else FileChip(item, onRemove, onRetry)
        }
    }
}

@Composable
private fun ImageChip(item: Attachment, onRemove: (Attachment) -> Unit, onRetry: (Attachment) -> Unit) {
    val colors = Rb.colors
    val thumb = rememberUriThumb(item.uri.toString())
    Box(Modifier.size(64.dp)) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.raised)
                .pressable(enabled = item.failed) { onRetry(item) },
            contentAlignment = Alignment.Center,
        ) {
            thumb?.let { Image(it, stringResource(R.string.image), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            UploadOverlay(item)
        }
        RemoveDot(Modifier.align(Alignment.TopEnd)) { onRemove(item) }
    }
}

@Composable
private fun FileChip(item: Attachment, onRemove: (Attachment) -> Unit, onRetry: (Attachment) -> Unit) {
    val colors = Rb.colors
    val context = LocalContext.current
    Box(Modifier.height(64.dp)) {
        Row(
            Modifier
                .height(64.dp)
                .widthIn(max = 220.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.raised)
                .pressable(enabled = item.failed) { onRetry(item) }
                .padding(start = 10.dp, end = 30.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surface),
                contentAlignment = Alignment.Center,
            ) {
                if (!item.ready && !item.failed) {
                    CircularProgressIndicator(
                        progress = { item.progress },
                        modifier = Modifier.size(22.dp),
                        color = colors.text,
                        trackColor = colors.border,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(if (item.failed) RbIcons.Retry else RbIcons.File, null, Modifier.size(20.dp), tint = if (item.failed) colors.danger else colors.textSecondary)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                Text(
                    when {
                        item.failed -> stringResource(R.string.upload_failed)
                        !item.ready -> "${(item.progress * 100).toInt()}%"
                        item.size > 0 -> Formatter.formatShortFileSize(context, item.size)
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.failed) colors.danger else colors.textMuted,
                    maxLines = 1,
                )
            }
        }
        RemoveDot(Modifier.align(Alignment.TopEnd)) { onRemove(item) }
    }
}

@Composable
private fun UploadOverlay(item: Attachment) {
    val colors = Rb.colors
    if (item.ready) return
    Box(Modifier.fillMaxSize().background(colors.page.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
        if (item.failed) {
            Icon(RbIcons.Retry, stringResource(R.string.upload_failed), Modifier.size(22.dp), tint = colors.danger)
        } else {
            CircularProgressIndicator(
                progress = { item.progress },
                modifier = Modifier.size(24.dp),
                color = colors.text,
                trackColor = colors.border,
                strokeWidth = 2.dp,
            )
        }
    }
}

@Composable
private fun RemoveDot(modifier: Modifier, onClick: () -> Unit) {
    val colors = Rb.colors
    Box(
        modifier
            .padding(2.dp)
            .size(22.dp)
            .clip(CircleShape)
            .background(colors.inverse)
            .pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(RbIcons.Close, stringResource(R.string.remove), Modifier.size(12.dp), tint = colors.onInverse)
    }
}

/** 用户消息带的图和文件，靠右排在气泡上面 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UserAttachments(message: ChatMessage, chatId: String?) {
    if (message.localImages.isEmpty() && message.media.isEmpty() && message.files.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalAlignment = Alignment.End) {
        if (message.localImages.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(message.localImages) { uri ->
                    val thumb = rememberUriThumb(uri)
                    Box(Modifier.size(132.dp).clip(RoundedCornerShape(14.dp)).background(Rb.colors.raised)) {
                        thumb?.let { Image(it, stringResource(R.string.image), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                }
            }
        } else if (chatId != null && message.media.isNotEmpty()) {
            MediaStrip(chatId, message.media)
        }
        if (message.files.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = if (message.localImages.isEmpty() && message.media.isEmpty()) 0.dp else 6.dp),
            ) {
                message.files.forEach { Pill(it.name, RbIcons.File) }
            }
        }
    }
}

/** 本机图片的缩略图（照片的旋转方向按 EXIF 摆正） */
@Composable
fun rememberUriThumb(uri: String, edge: Int = 320): ImageBitmap? {
    val resolver = LocalContext.current.contentResolver
    val image by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { decodeThumb(resolver, Uri.parse(uri), edge) }.getOrNull() }
    }
    return image
}

private fun decodeThumb(resolver: ContentResolver, uri: Uri, edge: Int): ImageBitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(resolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val scale = minOf(1f, edge.toFloat() / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        }.asImageBitmap()
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= edge) sample *= 2
    return resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    }?.asImageBitmap()
}
