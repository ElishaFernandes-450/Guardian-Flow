package com.guardianflow.core.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colours taken from the Guardian Flow logo: royal blue shield, aqua ring, navy lettering. */
object GfColors {
    /** Set once at app start. The parent app is dark (Family Link style); the kids app stays light. */
    @Volatile var dark: Boolean = false
    private fun c(light: Long, dk: Long): Color = Color(if (dark) dk else light)

    val Primary get() = c(0xFF1764E8, 0xFFA9C1FF)
    val PrimaryDark get() = c(0xFF0B3FA8, 0xFF1E3A8A)
    val OnPrimary get() = c(0xFFFFFFFF, 0xFF00296B)
    val Teal get() = c(0xFF0FB5C8, 0xFF3B8FA8)
    val Navy get() = c(0xFF0B1F4B, 0xFFE3E4F0)
    val Ink get() = c(0xFF16254A, 0xFFE3E4F0)
    val Muted get() = c(0xFF5B6B8A, 0xFFB4B7CB)
    val Bg get() = c(0xFFD9E7FF, 0xFF111320)
    val BgTop get() = c(0xFF9CC2FF, 0xFF111320)
    val BgBottom get() = c(0xFFE9F1FF, 0xFF111320)
    val Violet get() = c(0xFF7A5AF8, 0xFFB7A6FF)
    val VioletSoft get() = c(0xFFECE6FF, 0xFF2E2850)
    val Coral get() = c(0xFFFF7A59, 0xFFFFB4A2)
    val CoralSoft get() = c(0xFFFFE9E2, 0xFF4A2A22)
    val Surface get() = c(0xFFFFFFFF, 0xFF1E202D)
    val Border get() = c(0xFFE6ECF7, 0xFF1E202D)
    val SoftBlue get() = c(0xFFE1EAFD, 0xFF3F425F)
    val SoftTeal get() = c(0xFFDFF6FA, 0xFF223340)
    val Good get() = c(0xFF12A36B, 0xFF5ED6A0)
    val GoodSoft get() = c(0xFFE2F7EE, 0xFF123A2C)
    val Warn get() = c(0xFFD9820A, 0xFFF5B54A)
    val WarnSoft get() = c(0xFFFFF2D9, 0xFF40320F)
    val Bad get() = c(0xFFDC3B45, 0xFFFF8A8F)
    val BadSoft get() = c(0xFFFDE8EA, 0xFF45202A)
    /** Darker panel used for buttons that sit on a card (e.g. "Edit device name"). */
    val Panel get() = c(0xFFEEF3FD, 0xFF111320)
    val Sheet get() = c(0xFFFFFFFF, 0xFF1B1D2B)
}

private val GfTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
)

private val GfShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

/** Small label shown on the logo inside the app: "KIDS" in the child app, "PARENT" in the parent app. */
data class AppBadge(val text: String, val color: Color)

val LocalAppBadge = androidx.compose.runtime.staticCompositionLocalOf<AppBadge?> { null }

@Composable
fun GfTheme(badge: AppBadge? = null, dark: Boolean = false, content: @Composable () -> Unit) {
    GfColors.dark = dark
    androidx.compose.runtime.CompositionLocalProvider(LocalAppBadge provides badge) { GfThemeInner(content) }
}

@Composable
private fun GfThemeInner(content: @Composable () -> Unit) {
    val dk = GfColors.dark
    MaterialTheme(
        colorScheme = (if (dk) darkColorScheme(
            primary = GfColors.Primary, onPrimary = GfColors.OnPrimary, secondary = GfColors.Teal,
            background = GfColors.Bg, onBackground = GfColors.Ink, surface = GfColors.Surface, onSurface = GfColors.Ink,
            surfaceVariant = GfColors.SoftBlue, onSurfaceVariant = GfColors.Muted, outline = GfColors.Border, error = GfColors.Bad,
        ) else lightColorScheme(
            primary = GfColors.Primary,
            onPrimary = Color.White,
            secondary = GfColors.Teal,
            background = GfColors.Bg,
            onBackground = GfColors.Ink,
            surface = GfColors.Surface,
            onSurface = GfColors.Ink,
            surfaceVariant = GfColors.SoftBlue,
            onSurfaceVariant = GfColors.Muted,
            outline = GfColors.Border,
            error = GfColors.Bad,
        )),
        typography = GfTypography,
        shapes = GfShapes,
        content = content,
    )
}
