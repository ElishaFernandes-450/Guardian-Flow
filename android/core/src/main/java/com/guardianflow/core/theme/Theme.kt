package com.guardianflow.core.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colours taken from the Guardian Flow logo: royal blue shield, aqua ring, navy lettering. */
object GfColors {
    val Primary = Color(0xFF1764E8)
    val PrimaryDark = Color(0xFF0B3FA8)
    val Teal = Color(0xFF0FB5C8)
    val Navy = Color(0xFF0B1F4B)
    val Ink = Color(0xFF16254A)
    val Muted = Color(0xFF5B6B8A)
    val Bg = Color(0xFFD9E7FF)
    val BgTop = Color(0xFF9CC2FF)
    val BgBottom = Color(0xFFE9F1FF)
    val Violet = Color(0xFF7A5AF8)
    val VioletSoft = Color(0xFFECE6FF)
    val Coral = Color(0xFFFF7A59)
    val CoralSoft = Color(0xFFFFE9E2)
    val Surface = Color(0xFFFFFFFF)
    val Border = Color(0xFFE6ECF7)
    val SoftBlue = Color(0xFFE1EAFD)
    val SoftTeal = Color(0xFFDFF6FA)
    val Good = Color(0xFF12A36B)
    val GoodSoft = Color(0xFFE2F7EE)
    val Warn = Color(0xFFD9820A)
    val WarnSoft = Color(0xFFFFF2D9)
    val Bad = Color(0xFFDC3B45)
    val BadSoft = Color(0xFFFDE8EA)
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
fun GfTheme(badge: AppBadge? = null, content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalAppBadge provides badge) { GfThemeInner(content) }
}

@Composable
private fun GfThemeInner(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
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
        ),
        typography = GfTypography,
        shapes = GfShapes,
        content = content,
    )
}
