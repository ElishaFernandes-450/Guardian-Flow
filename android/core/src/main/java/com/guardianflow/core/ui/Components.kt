package com.guardianflow.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import com.guardianflow.core.R
import com.guardianflow.core.theme.GfColors

/** Whole-screen background with the soft light-blue wash. */
@Composable
fun GfScreen(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFFEAF5FF), GfColors.Bg, GfColors.Bg)))
    ) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding(), content = content)
    }
}

@Composable
fun GfLogo(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val badge = com.guardianflow.core.theme.LocalAppBadge.current
    if (badge == null) {
        Image(
            painter = painterResource(R.drawable.gf_logo),
            contentDescription = "Guardian Flow logo",
            contentScale = ContentScale.Fit,
            modifier = modifier.size(size),
        )
    } else {
        // Logo a little smaller, with a pill underneath: same look as the launcher icon.
        val logo = size * 0.80f
        Column(modifier.size(size), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(R.drawable.gf_logo),
                contentDescription = "Guardian Flow " + badge.text.lowercase() + " logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(logo),
            )
            Spacer(Modifier.height(size * 0.01f))
            Box(
                Modifier.height(size * 0.19f).width(size * (if (badge.text.length > 4) 0.78f else 0.56f))
                    .clip(RoundedCornerShape(50)).background(badge.color).border(BorderStroke(size.value.coerceAtLeast(24f).times(0.02f).dp, Color.White), RoundedCornerShape(50)),
                contentAlignment = Alignment.Center,
            ) {
                Text(badge.text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.105f).coerceAtLeast(8f).sp)
            }
        }
    }
}

@Composable
fun GfCard(
    modifier: Modifier = Modifier,
    tint: Color = GfColors.Surface,
    borderColor: Color = GfColors.Border,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = tint,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(18.dp), content = content)
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = GfColors.Primary,
            contentColor = Color.White,
            disabledContainerColor = GfColors.Border,
            disabledContentColor = GfColors.Muted,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.5.dp, GfColors.Primary.copy(alpha = if (enabled) 0.45f else 0.15f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = GfColors.Primary),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun GfTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) {
        Text(text, color = GfColors.Primary, style = MaterialTheme.typography.labelLarge)
    }
}

enum class Tone { Good, Warn, Bad, Info }

@Composable
fun StatusPill(text: String, tone: Tone, modifier: Modifier = Modifier) {
    val (bg, fg) = when (tone) {
        Tone.Good -> GfColors.GoodSoft to GfColors.Good
        Tone.Warn -> GfColors.WarnSoft to GfColors.Warn
        Tone.Bad -> GfColors.BadSoft to GfColors.Bad
        Tone.Info -> GfColors.SoftBlue to GfColors.Primary
    }
    Box(
        modifier = modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 12.dp, vertical = 5.dp)
    ) { Text(text, color = fg, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun IconBadge(icon: ImageVector, tone: Tone = Tone.Info, size: androidx.compose.ui.unit.Dp = 44.dp) {
    val (bg, fg) = when (tone) {
        Tone.Good -> GfColors.GoodSoft to GfColors.Good
        Tone.Warn -> GfColors.WarnSoft to GfColors.Warn
        Tone.Bad -> GfColors.BadSoft to GfColors.Bad
        Tone.Info -> GfColors.SoftBlue to GfColors.Primary
    }
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(bg),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(size * 0.55f)) }
}

/** Always-visible strip that tells people this build uses pretend data. */


@Composable
fun ScreenTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(title, style = MaterialTheme.typography.headlineMedium, color = GfColors.Navy)
        if (subtitle != null) {
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = GfColors.Muted)
        }
    }
}

@Composable
fun StepDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (i in 0 until count) {
            Box(
                modifier = Modifier
                    .height(8.dp)
                    .width(if (i == current) 26.dp else 8.dp)
                    .clip(CircleShape)
                    .background(if (i == current) GfColors.Primary else GfColors.Border)
            )
        }
    }
}

/** A row used in lists: icon, title, description and something on the right. */
@Composable
fun InfoRow(
    icon: ImageVector,
    title: String,
    body: String,
    tone: Tone = Tone.Info,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, tone)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}
