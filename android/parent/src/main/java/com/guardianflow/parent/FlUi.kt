package com.guardianflow.parent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guardianflow.core.theme.GfColors

/** Shared pieces for the Family Link-style screens: dark cards, pill buttons, switches, bottom sheets. */

internal val DayKeys = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
internal val DayShort = listOf("Mon", "Tue", "Wed", "Thur", "Fri", "Sat", "Sun")
internal val DayLong = listOf("Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays", "Sundays")

internal fun durText(m: Int): String {
    val h = m / 60; val r = m % 60
    return when { h == 0 -> "$r min"; r == 0 -> "$h hr"; else -> "$h hr $r min" }
}

internal fun durShort(m: Int): String {
    val h = m / 60; val r = m % 60
    return when { h == 0 -> "$r m"; r == 0 -> "$h h"; else -> "$h h $r m" }
}

/** Full screen with a centred title and a Back arrow. Everything scrolls. */
@Composable
internal fun FlScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(GfColors.Bg).statusBarsPadding()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = GfColors.Ink)
            }
            Text(title, Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleLarge, color = GfColors.Ink)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), content = content,
        )
    }
}

/** A rounded dark block. Several of these stacked make the "list of cards" look. */
@Composable
internal fun FlBlock(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(GfColors.Surface)
    Column((if (onClick != null) m.clickable(onClick = onClick) else m).padding(horizontal = 20.dp, vertical = 16.dp), content = content)
}

/** Title with a small grey line under it, and a chevron or a value on the right. */
@Composable
internal fun FlItem(title: String, subtitle: String? = null, value: String? = null, chevron: Boolean = true, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: (() -> Unit)? = null) {
    FlBlock(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = GfColors.Ink, modifier = Modifier.size(26.dp)); Spacer(Modifier.width(20.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal, fontSize = 17.sp), color = GfColors.Ink)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            }
            if (value != null) { Spacer(Modifier.width(8.dp)); Text(value, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal)) }
            if (chevron && onClick != null) { Spacer(Modifier.width(4.dp)); Icon(Icons.Filled.KeyboardArrowRight, null, tint = GfColors.Muted) }
        }
    }
}

@Composable
internal fun FlSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = checked, onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = GfColors.OnPrimary, checkedTrackColor = GfColors.Primary,
            uncheckedThumbColor = Color(0xFFC5C6D8), uncheckedTrackColor = GfColors.Bg, uncheckedBorderColor = Color(0xFF8E90A5),
        ),
    )
}

/** A block with a title, a description and a switch on the right. */
@Composable
internal fun FlSwitchBlock(title: String, body: String?, checked: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onChange: (Boolean) -> Unit) {
    FlBlock {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(GfColors.Panel), contentAlignment = Alignment.Center) { Icon(icon, null, tint = GfColors.Ink, modifier = Modifier.size(26.dp)) }
                Spacer(Modifier.width(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal, fontSize = 17.sp), color = GfColors.Ink)
                if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            }
            Spacer(Modifier.width(12.dp))
            FlSwitch(checked, onChange)
        }
    }
}

@Composable
internal fun FlRadioBlock(title: String, body: String?, selected: Boolean, onClick: () -> Unit) {
    FlBlock(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onClick, colors = RadioButtonDefaults.colors(selectedColor = GfColors.Primary, unselectedColor = GfColors.Muted))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal, fontSize = 17.sp), color = GfColors.Ink)
                if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            }
        }
    }
}

/** Wide pill button. [tone] decides the colour. */
@Composable
internal fun FlPill(text: String, modifier: Modifier = Modifier, filled: Boolean = false, danger: Boolean = false, light: Boolean = false, onClick: () -> Unit) {
    val bg = when { filled -> GfColors.Primary; danger -> GfColors.BadSoft; light -> GfColors.SoftBlue; else -> GfColors.Panel }
    val fg = when { filled -> GfColors.OnPrimary; danger -> GfColors.Bad; else -> GfColors.Ink }
    Box(
        modifier.height(52.dp).clip(RoundedCornerShape(50)).background(bg).clickable(onClick = onClick).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }
}

/** A quiet reminder at the bottom of the settings screens. It is not an error. */
@Composable
internal fun SavedOnlyNote() {
    Text(
        "Saved. The child's phone follows this within a few seconds while the Kids app is running.",
        color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

/** True when the Kids app on the phone is older than the version these screens need. */
internal fun kidsAppIsOld(v: String?): Boolean {
    if (v.isNullOrBlank()) return false
    val have = v.split(".").mapNotNull { it.toIntOrNull() }
    val need = listOf(0, 7, 0)
    for (i in 0 until 3) { val h = have.getOrElse(i) { 0 }; if (h != need[i]) return h < need[i] }
    return false
}

/** The − 2 h 10 m + control. */
@Composable
internal fun Stepper(minutes: Int, step: Int = 5, min: Int = 0, max: Int = 1440, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        RoundBtn("−") { onChange((minutes - step).coerceAtLeast(min)) }
        Text(durShort(minutes), fontSize = 40.sp, fontWeight = FontWeight.Medium, color = GfColors.Ink)
        RoundBtn("+") { onChange((minutes + step).coerceAtMost(max)) }
    }
}

@Composable
private fun RoundBtn(label: String, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(CircleShape).background(GfColors.SoftBlue).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 28.sp, color = GfColors.Ink)
    }
}

/** Bottom sheet with a title and Cancel / Done. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FlSheet(title: String, subtitle: String? = null, onCancel: () -> Unit, onDone: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onCancel, containerColor = GfColors.Sheet,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = GfColors.Ink)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            content()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) { Text("Cancel", color = GfColors.Primary) }
                if (onDone != null) TextButton(onClick = onDone) { Text("Done", color = GfColors.Primary) }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun FlCheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange, colors = CheckboxDefaults.colors(checkedColor = GfColors.Primary, checkmarkColor = GfColors.OnPrimary))
        Spacer(Modifier.width(6.dp))
        Text(text, color = GfColors.Ink, style = MaterialTheme.typography.bodyLarge)
    }
}
