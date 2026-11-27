package dev.cm4ker.meshnet.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Exact Ommesh palette tokens from `apps/web/src/theme/themes.ts` (One Dark & One Light).
 */
@Immutable
data class OmmeshColors(
    val isDark: Boolean,
    val bg: Color,
    val panel: Color,
    val chrome: Color,
    val elevated: Color,
    val hover: Color,
    val selected: Color,
    val border: Color,
    val borderStrong: Color,
    val text: Color,
    val textMuted: Color,
    val textFaint: Color,
    val accent: Color,
    val accentContrast: Color,
    val danger: Color,
    val warning: Color,
    val success: Color,
    val bubbleOut: Color,
    val bubbleIn: Color
)

val OneDarkColors = OmmeshColors(
    isDark = true,
    bg = Color(0xFF282C33),
    panel = Color(0xFF2F343E),
    chrome = Color(0xFF3B414D),
    elevated = Color(0xFF2F343E),
    hover = Color(0xFF363C46),
    selected = Color(0xFF454A56),
    border = Color(0xFF363C46),
    borderStrong = Color(0xFF464B57),
    text = Color(0xFFDCE0E5),
    textMuted = Color(0xFFA9AFBC),
    textFaint = Color(0xFF878A98),
    accent = Color(0xFF74ADE8),
    accentContrast = Color(0xFF282C33),
    danger = Color(0xFFD07277),
    warning = Color(0xFFDEC184),
    success = Color(0xFFA1C181),
    bubbleOut = Color(0xFF3A4A63),
    bubbleIn = Color(0xFF353A44)
)

val OneLightColors = OmmeshColors(
    isDark = false,
    bg = Color(0xFFFAFAFA),
    panel = Color(0xFFEBEBEC),
    chrome = Color(0xFFDCDCDD),
    elevated = Color(0xFFFAFAFA),
    hover = Color(0xFFDFDFE0),
    selected = Color(0xFFCACACA),
    border = Color(0xFFDFDFE0),
    borderStrong = Color(0xFFC9C9CA),
    text = Color(0xFF242529),
    textMuted = Color(0xFF5C5E63),
    textFaint = Color(0xFF8A8C91),
    accent = Color(0xFF5C78E2),
    accentContrast = Color(0xFFFAFAFA),
    danger = Color(0xFFD36151),
    warning = Color(0xFFB48F2C),
    success = Color(0xFF659F58),
    bubbleOut = Color(0xFFDFE6F7),
    bubbleIn = Color(0xFFECECED)
)

val LocalOmmeshColors = staticCompositionLocalOf { OneDarkColors }

@Composable
fun OmmeshTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) OneDarkColors else OneLightColors
    val m3 = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.accentContrast,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.panel,
            onSurface = palette.text,
            surfaceVariant = palette.chrome,
            onSurfaceVariant = palette.textMuted,
            outline = palette.borderStrong,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.accentContrast,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.panel,
            onSurface = palette.text,
            surfaceVariant = palette.chrome,
            onSurfaceVariant = palette.textMuted,
            outline = palette.borderStrong,
            error = palette.danger
        )
    }

    CompositionLocalProvider(LocalOmmeshColors provides palette) {
        MaterialTheme(
            colorScheme = m3,
            content = content
        )
    }
}
