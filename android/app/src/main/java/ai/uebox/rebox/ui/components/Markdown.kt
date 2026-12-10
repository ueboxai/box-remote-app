package ai.uebox.rebox.ui.components

import ai.uebox.rebox.R
import ai.uebox.rebox.ui.theme.CodeStyle
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.delay
import ai.uebox.rebox.ui.theme.Rb
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private sealed interface Block {
    data class Paragraph(val text: String) : Block
    data class Heading(val level: Int, val text: String) : Block
    data class Code(val lang: String, val text: String) : Block
    data class Bullet(val marker: String, val text: String, val indent: Int) : Block
    data class Quote(val text: String) : Block
    data object Rule : Block
}

private val BULLET = Regex("""^(\s*)([-*+]|\d+[.)])\s+(.*)$""")
private val HEADING = Regex("""^(#{1,4})\s+(.*)$""")

private fun parse(source: String): List<Block> {
    val blocks = mutableListOf<Block>()
    val lines = source.replace("\r\n", "\n").split('\n')
    var i = 0
    val paragraph = StringBuilder()
    fun flush() {
        if (paragraph.isNotBlank()) blocks += Block.Paragraph(paragraph.toString().trim())
        paragraph.clear()
    }
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        when {
            trimmed.startsWith("```") -> {
                flush()
                val lang = trimmed.removePrefix("```").trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    code.append(lines[i]).append('\n')
                    i++
                }
                blocks += Block.Code(lang, code.toString().trimEnd())
            }
            trimmed.isEmpty() -> flush()
            HEADING.matches(trimmed) -> {
                flush()
                val m = HEADING.find(trimmed)!!
                blocks += Block.Heading(m.groupValues[1].length, m.groupValues[2])
            }
            trimmed == "---" || trimmed == "***" -> {
                flush()
                blocks += Block.Rule
            }
            trimmed.startsWith(">") -> {
                flush()
                blocks += Block.Quote(trimmed.removePrefix(">").trim())
            }
            BULLET.matches(line) -> {
                flush()
                val m = BULLET.find(line)!!
                val marker = m.groupValues[2].let { if (it[0].isDigit()) it else "•" }
                blocks += Block.Bullet(marker, m.groupValues[3], m.groupValues[1].length / 2)
            }
            else -> {
                if (paragraph.isNotEmpty()) paragraph.append('\n')
                paragraph.append(line)
            }
        }
        i++
    }
    flush()
    return blocks
}

private val IMAGE = Regex("""!\[([^\]]*)]\((<[^>]*>|[^)\s]+)\)""")

/**
 * `![说明](地址)`：电脑上的图由盒子放进消息的图片栏，正文里去掉；网络图片留成一条链接
 */
private fun stripImages(source: String): String = IMAGE.replace(source) { m ->
    val url = m.groupValues[2].removeSurrounding("<", ">")
    if (url.startsWith("http://") || url.startsWith("https://")) {
        "[${m.groupValues[1].ifBlank { url }}]($url)"
    } else {
        ""
    }
}

private val INLINE =
    Regex("""(`[^`]+`)|(\*\*[^*]+\*\*)|(\*[^*\s][^*]*\*)|(\[[^\]]+]\([^)\s]+\))|(https?://[^\s<>()\[\]（）「」，。；：！？、"'`]+)""")

/** 直接写出来的网址末尾常跟着英文标点，不算网址的一部分 */
private const val URL_TAIL = ".,;:!?"


private fun inline(text: String, codeBg: Color, linkColor: Color, onLink: ((String) -> Unit)?): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (m in INLINE.findAll(text)) {
        append(text.substring(last, m.range.first))
        val token = m.value
        when {
            token.startsWith("`") -> withStyle(
                SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 13.5.sp, background = codeBg),
            ) { append(" ${token.trim('`')} ") }
            token.startsWith("**") -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(token.removeSurrounding("**")) }
            token.startsWith("*") -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(token.removeSurrounding("*")) }
            token.startsWith("http") -> {
                val url = token.trimEnd { it in URL_TAIL }
                val styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                if (onLink != null) {
                    withLink(LinkAnnotation.Clickable(url, styles) { onLink(url) }) { append(url) }
                } else {
                    withLink(LinkAnnotation.Url(url, styles)) { append(url) }
                }
                append(token.substring(url.length))
            }
            else -> {
                val label = token.substringAfter('[').substringBefore("](")
                val url = token.substringAfter("](").removeSuffix(")")
                val styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                when {
                    onLink != null -> withLink(LinkAnnotation.Clickable(url, styles) { onLink(url) }) { append(label) }
                    url.startsWith("http://") || url.startsWith("https://") ->
                        withLink(LinkAnnotation.Url(url, styles)) { append(label) }
                    else -> withStyle(styles.style ?: SpanStyle()) { append(label) }
                }
            }
        }
        last = m.range.last + 1
    }
    append(text.substring(last))
}

/** 助手回复的 Markdown：标题、列表、引用、代码块、行内代码、粗斜体、链接 */
@Composable
fun Markdown(text: String, modifier: Modifier = Modifier, caretAlpha: Float? = null, onLink: ((String) -> Unit)? = null) {
    val colors = Rb.colors
    val blocks = remember(text) { parse(stripImages(text)) }
    val body = MaterialTheme.typography.bodyLarge.copy(color = colors.text)
    // 流式输出时在最后一段文字末尾跟一个闪烁的光标；最后一块是代码块就放在它下面
    val caretBlock = if (caretAlpha == null) null else blocks.lastOrNull()?.takeIf { it !is Block.Code && it != Block.Rule }
    fun styled(block: Block, source: String): AnnotatedString {
        val base = inline(source, colors.raised, colors.text, onLink)
        if (block !== caretBlock || caretAlpha == null) return base
        return buildAnnotatedString {
            append(base)
            withStyle(SpanStyle(color = colors.text.copy(alpha = caretAlpha))) { append(" ▍") }
        }
    }
    SelectionContainer(modifier) {
        Column {
            blocks.forEachIndexed { index, block ->
                // 连着的列表项挨紧一点，其余块之间留 10dp
                val gap = when {
                    index == 0 -> 0.dp
                    block is Block.Bullet && blocks[index - 1] is Block.Bullet -> 4.dp
                    else -> 10.dp
                }
                if (gap > 0.dp) Spacer(Modifier.height(gap))
                when (block) {
                    is Block.Paragraph -> Text(styled(block, block.text), style = body)
                    is Block.Heading -> Text(
                        styled(block, block.text),
                        style = when (block.level) {
                            1 -> MaterialTheme.typography.headlineSmall
                            2 -> MaterialTheme.typography.titleLarge
                            else -> MaterialTheme.typography.titleMedium
                        }.copy(color = colors.text),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    is Block.Bullet -> Row(Modifier.padding(start = (block.indent * 16).dp)) {
                        Box(Modifier.width(22.dp)) {
                            if (block.marker == "•") {
                                // 圆点对齐第一行文字的中线
                                Box(
                                    Modifier
                                        .padding(start = 4.dp, top = 10.dp)
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(colors.textMuted),
                                )
                            } else {
                                Text(block.marker, style = body.copy(color = colors.textMuted))
                            }
                        }
                        Text(styled(block, block.text), style = body)
                    }
                    is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(colors.borderStrong, RoundedCornerShape(2.dp)),
                        )
                        Text(
                            styled(block, block.text),
                            style = body.copy(color = colors.textSecondary),
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                    is Block.Code -> Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.raised),
                    ) {
                        Row(
                            Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                block.lang,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted,
                                modifier = Modifier.weight(1f),
                            )
                            CopyButton(block.text)
                        }
                        Text(
                            block.text,
                            style = CodeStyle.copy(color = colors.text),
                            softWrap = false,
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        )
                    }
                    Block.Rule -> Hairline(Modifier.fillMaxWidth().padding(vertical = 6.dp))
                }
            }
            if (caretAlpha != null && caretBlock == null) {
                Text("▍", style = body.copy(color = colors.text.copy(alpha = caretAlpha)))
            }
        }
    }
}

/** 复制代码块；复制后图标换成对勾一会儿 */
@Composable
private fun CopyButton(text: String) {
    val context = LocalContext.current
    val colors = Rb.colors
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .pressable {
                val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                manager.setPrimaryClip(ClipData.newPlainText("code", text))
                copied = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (copied) RbIcons.Check else RbIcons.Copy,
            stringResource(R.string.copy),
            Modifier.size(16.dp),
            tint = if (copied) colors.success else colors.textMuted,
        )
    }
}
