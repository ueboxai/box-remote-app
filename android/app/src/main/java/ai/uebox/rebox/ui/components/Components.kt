package ai.uebox.rebox.ui.components

import ai.uebox.rebox.R
import ai.uebox.rebox.core.LinkState
import ai.uebox.rebox.ui.theme.Rb
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Rebox 的标：一个方框里套一个实心小方块，和启动图标同一份几何（100 见方）。
 * `breathe` 时里面的小方块明暗起伏，表示在连、在等
 */
@Composable
fun BrandMark(size: Dp, modifier: Modifier = Modifier, breathe: Boolean = false) {
    val colors = Rb.colors
    val pulse = if (breathe) {
        val transition = rememberInfiniteTransition(label = "mark")
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse),
            label = "pulse",
        ).value
    } else {
        1f
    }
    Canvas(modifier.size(size)) {
        val u = this.size.width / 100f
        val stroke = 11f * u
        drawRoundRect(
            color = colors.text,
            topLeft = Offset(5.5f * u + 0f, 5.5f * u),
            size = Size(89f * u, 89f * u),
            cornerRadius = CornerRadius(22f * u),
            style = Stroke(width = stroke),
        )
        drawRoundRect(
            color = colors.text,
            topLeft = Offset(32f * u, 32f * u),
            size = Size(36f * u, 36f * u),
            cornerRadius = CornerRadius(8f * u),
            alpha = pulse,
        )
    }
}

/** 按下时轻微缩小，并给一下触感 */
@Composable
fun Modifier.pressable(
    enabled: Boolean = true,
    haptic: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(stiffness = 700f), label = "press")
    val feedback = LocalHapticFeedback.current
    return this
        .scale(scale)
        .clickable(interaction, indication = null, enabled = enabled, role = Role.Button) {
            if (haptic) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
}

enum class ButtonKind { Primary, Secondary, Danger, Ghost }

@Composable
fun RbButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
) {
    val colors = Rb.colors
    val (bg, fg, edge) = when {
        !enabled && kind == ButtonKind.Primary -> Triple(colors.raised, colors.textMuted, Color.Transparent)
        else -> when (kind) {
        ButtonKind.Primary -> Triple(colors.inverse, colors.onInverse, Color.Transparent)
        ButtonKind.Secondary -> Triple(colors.raised, colors.text, colors.border)
        ButtonKind.Danger -> Triple(colors.dangerTint, colors.danger, Color.Transparent)
        ButtonKind.Ghost -> Triple(Color.Transparent, colors.textSecondary, Color.Transparent)
        }
    }
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, edge, shape)
            .alpha(if (enabled || kind == ButtonKind.Primary) 1f else 0.4f)
            .pressable(enabled = enabled && !loading, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), color = fg, strokeWidth = 2.dp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                if (icon != null) {
                    Icon(icon, null, Modifier.size(18.dp), tint = fg)
                    Spacer(Modifier.width(8.dp))
                }
                Text(text, style = MaterialTheme.typography.labelLarge, color = fg)
            }
        }
    }
}

@Composable
fun IconAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Rb.colors.text,
) {
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(22.dp), tint = tint)
    }
}

/**
 * 给界面看的连接状态：在线时的「连接中」先压一会儿再显示。
 * 回到应用、手机换网时会重连一次，通常不到一秒，不该每次都闪一下。
 */
@Composable
fun settledLink(link: LinkState): LinkState {
    var shown by remember { mutableStateOf(link) }
    LaunchedEffect(link) {
        if (link == LinkState.Connecting && shown == LinkState.Online) delay(1_200)
        shown = link
    }
    return shown
}

/** 连接状态：绿点在线，黄点连接中，灰点断开，红点授权失效 */
@Composable
fun LinkBadge(state: LinkState, modifier: Modifier = Modifier, showDot: Boolean = true) {
    val colors = Rb.colors
    val label = when (state) {
        LinkState.Online -> stringResource(R.string.link_online)
        LinkState.Connecting -> stringResource(R.string.link_connecting)
        LinkState.Offline -> stringResource(R.string.link_offline)
        LinkState.NoNetwork -> stringResource(R.string.link_no_network)
        LinkState.HostOffline -> stringResource(R.string.link_host_offline)
        LinkState.Quota -> stringResource(R.string.link_quota)
        LinkState.Full -> stringResource(R.string.link_full)
        LinkState.Unauthorized -> stringResource(R.string.link_unauthorized)
        LinkState.Idle -> ""
    }
    if (label.isEmpty()) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (showDot) {
            LinkDot(state)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textMuted)
    }
}

@Composable
fun LinkDot(state: LinkState) {
    val colors = Rb.colors
    val color = when (state) {
        LinkState.Online -> colors.success
        LinkState.Connecting -> colors.warning
        LinkState.Unauthorized -> colors.danger
        LinkState.Offline, LinkState.NoNetwork, LinkState.HostOffline, LinkState.Quota, LinkState.Full,
        LinkState.Idle -> colors.textMuted
    }
    PulseDot(color, pulsing = state == LinkState.Connecting)
}

@Composable
fun PulseDot(color: Color, pulsing: Boolean, size: Dp = 7.dp) {
    // 在绘制阶段读透明度：闪的时候不用每帧重组
    val alpha = if (pulsing) {
        rememberInfiniteTransition(label = "dot").animateFloat(
            initialValue = 0.3f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
            label = "dotAlpha",
        )
    } else {
        null
    }
    Box(
        Modifier
            .size(size)
            .graphicsLayer { this.alpha = alpha?.value ?: 1f }
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
fun Pill(text: String, icon: ImageVector? = null, tint: Color = Rb.colors.textSecondary, background: Color = Rb.colors.raised) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(background)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(12.dp), tint = tint)
            Spacer(Modifier.width(5.dp))
        }
        Text(text, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(1.dp)
            .background(Rb.colors.separator),
    )
}

/** 「3 分钟前」「昨天 14:20」这种 */
@Composable
fun relativeTime(ms: Long, now: Long = System.currentTimeMillis()): String {
    if (ms <= 0) return ""
    val diff = (now - ms).coerceAtLeast(0) / 1000
    return when {
        diff < 60 -> stringResource(R.string.time_now)
        diff < 3600 -> stringResource(R.string.time_minutes, diff / 60)
        diff < 86400 -> stringResource(R.string.time_hours, diff / 3600)
        diff < 86400 * 7 -> stringResource(R.string.time_days, diff / 86400)
        else -> mediumDate(ms)
    }
}

/** 日期格式器建一次要查一遍区域数据，列表每行都建会拖慢滑动。只在主线程用 */
private var dateFormat: Pair<Locale, DateFormat>? = null

private fun mediumDate(ms: Long): String {
    val locale = Locale.getDefault()
    val format = dateFormat?.takeIf { it.first == locale }?.second
        ?: DateFormat.getDateInstance(DateFormat.MEDIUM, locale).also { dateFormat = locale to it }
    return format.format(Date(ms))
}
