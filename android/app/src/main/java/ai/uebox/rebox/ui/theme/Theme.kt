package ai.uebox.rebox.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * 与桌面端同一套中性灰（`palette.generated.css`）：没有品牌色，主按钮是反相的近白/近黑，
 * 只有成功、警告、危险三种语义色。
 */
@Immutable
data class RbColors(
    val page: Color,
    val surface: Color,
    val raised: Color,
    val elevated: Color,
    val separator: Color,
    val border: Color,
    val borderStrong: Color,
    val text: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val inverse: Color,
    val onInverse: Color,
    val success: Color,
    val successTint: Color,
    val warning: Color,
    val warningTint: Color,
    val danger: Color,
    val dangerTint: Color,
    val isDark: Boolean,
)

private val Dark = RbColors(
    page = Color(0xFF111111),
    surface = Color(0xFF1C1C1C),
    raised = Color(0xFF272727),
    elevated = Color(0xFF2F2F2F),
    separator = Color(0xFF2A2A2A),
    border = Color(0xFF343434),
    borderStrong = Color(0xFF505050),
    text = Color(0xFFFCFCFC),
    textSecondary = Color(0xFFBEBEBE),
    textMuted = Color(0xFF949494),
    inverse = Color(0xFFF2F2F2),
    onInverse = Color(0xFF111111),
    success = Color(0xFF27A854),
    successTint = Color(0xFF192A1D),
    warning = Color(0xFFF7AD30),
    warningTint = Color(0xFF2D2417),
    danger = Color(0xFFF8554C),
    dangerTint = Color(0xFF3A1B18),
    isDark = true,
)

private val Light = RbColors(
    page = Color(0xFFF7F7F7),
    surface = Color(0xFFFFFFFF),
    raised = Color(0xFFF2F2F2),
    elevated = Color(0xFFEDEDED),
    separator = Color(0xFFEDEDED),
    border = Color(0xFFDCDCDC),
    borderStrong = Color(0xFFBEBEBE),
    text = Color(0xFF111111),
    textSecondary = Color(0xFF505050),
    textMuted = Color(0xFF7A7A7A),
    inverse = Color(0xFF111111),
    onInverse = Color(0xFFFCFCFC),
    success = Color(0xFF1E8A45),
    successTint = Color(0xFFE6F4EA),
    warning = Color(0xFFB7791F),
    warningTint = Color(0xFFFBF1DE),
    danger = Color(0xFFD93A32),
    dangerTint = Color(0xFFFBE7E5),
    isDark = false,
)

val LocalRb = staticCompositionLocalOf { Dark }

object Rb {
    val colors: RbColors @Composable get() = LocalRb.current
}

private val Mono = FontFamily.Monospace

val RbType = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.02).em),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.04.em),
)

val CodeStyle = TextStyle(fontFamily = Mono, fontSize = 13.sp, lineHeight = 19.sp)

@Composable
fun ReboxTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) Dark else Light
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.inverse,
            onPrimary = colors.onInverse,
            background = colors.page,
            onBackground = colors.text,
            surface = colors.surface,
            onSurface = colors.text,
            surfaceVariant = colors.raised,
            onSurfaceVariant = colors.textSecondary,
            surfaceContainer = colors.surface,
            surfaceContainerHigh = colors.raised,
            surfaceContainerHighest = colors.elevated,
            surfaceContainerLow = colors.surface,
            outline = colors.border,
            outlineVariant = colors.separator,
            error = colors.danger,
            secondaryContainer = colors.raised,
            onSecondaryContainer = colors.text,
        )
    } else {
        lightColorScheme(
            primary = colors.inverse,
            onPrimary = colors.onInverse,
            background = colors.page,
            onBackground = colors.text,
            surface = colors.surface,
            onSurface = colors.text,
            surfaceVariant = colors.raised,
            onSurfaceVariant = colors.textSecondary,
            surfaceContainer = colors.surface,
            surfaceContainerHigh = colors.raised,
            surfaceContainerHighest = colors.elevated,
            surfaceContainerLow = colors.surface,
            outline = colors.border,
            outlineVariant = colors.separator,
            error = colors.danger,
            secondaryContainer = colors.raised,
            onSecondaryContainer = colors.text,
        )
    }
    CompositionLocalProvider(LocalRb provides colors) {
        MaterialTheme(colorScheme = scheme, typography = RbType, content = content)
    }
}
