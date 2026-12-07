package app.lockchat.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import app.lockchat.R
import app.lockchat.ui.theme.*

@Composable
fun LargeTitle(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = androidx.compose.material3.MaterialTheme.typography.displayLarge, color = LC.colors.textPrimary, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
fun NavBar(title: String, onBack: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(48.dp)) {
        Row(Modifier.align(Alignment.CenterStart).clickable(onClick = onBack).padding(horizontal = Spacing.lg).height(48.dp)
            .semantics { contentDescription = "Back" }, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, null, tint = LC.accent, modifier = Modifier.size(20.dp))
        }
        Text(title, Modifier.align(Alignment.Center), style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = LC.colors.textPrimary)
    }
}

@Composable
fun SectionCaption(text: String) =
    Text(text, Modifier.padding(start = Spacing.lg + 4.dp, top = Spacing.xl, bottom = Spacing.sm),
        style = androidx.compose.material3.MaterialTheme.typography.labelMedium, color = LC.colors.textSecondary)

@Composable
fun LCSearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    Row(modifier.padding(horizontal = Spacing.lg).fillMaxWidth().height(40.dp)
        .background(LC.colors.surface, RoundedCornerShape(Radius.field)).padding(horizontal = Spacing.md),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, tint = LC.colors.textSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Spacing.sm))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
            BasicTextField(value, onChange, singleLine = true, cursorBrush = SolidColor(LC.accent),
                textStyle = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(color = LC.colors.textPrimary),
                keyboardOptions = KeyboardOptions.Default, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** Grouped list container: layered surface + hairline solid border (neutral surface => solid hex border). */
@Composable
fun LCGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.padding(horizontal = Spacing.lg).fillMaxWidth()
        .clip(RoundedCornerShape(Radius.card)).background(LC.colors.surface)
        .border(BorderStroke(0.5.dp, LC.colors.border), RoundedCornerShape(Radius.card)), content = content)
}

@Composable
fun LCRow(title: String, subtitle: String? = null, icon: ImageVector? = null, onClick: (() -> Unit)? = null,
          divider: Boolean = true, trailing: @Composable (() -> Unit)? = null) {
    Column {
        Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Spacing.lg, vertical = Spacing.md).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = LC.accent, modifier = Modifier.size(26.dp)); Spacer(Modifier.width(Spacing.md + 2.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, color = LC.colors.textPrimary, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
                if (subtitle != null) Text(subtitle, color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
            }
            if (trailing != null) trailing() else if (onClick != null)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = LC.colors.textTertiary)
        }
        if (divider) Box(Modifier.padding(start = if (icon != null) 54.dp else Spacing.lg).fillMaxWidth().height(0.5.dp).background(LC.colors.separator))
    }
}

@Composable
fun LCSwitch(checked: Boolean, onChange: (Boolean) -> Unit) = Switch(checked, onChange, colors = SwitchDefaults.colors(
    checkedTrackColor = LC.colors.success, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent,
    uncheckedTrackColor = LC.colors.surfaceRaised, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent))

@Composable
private fun pressScale(src: MutableInteractionSource): Float {
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.98f else 1f, lcSpec(120), label = "press")
    return s
}

@Composable
fun LCPrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val src = remember { MutableInteractionSource() }
    Box(modifier.fillMaxWidth().height(50.dp).scale(pressScale(src)).clip(RoundedCornerShape(Radius.button))
        .background(if (enabled) LC.accent else LC.accent.copy(alpha = 0.4f))
        .clickable(src, null, enabled, role = Role.Button, onClick = onClick), Alignment.Center) {
        Text(text, color = Color.White, fontWeight = FontWeight.SemiBold, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun LCSecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val src = remember { MutableInteractionSource() }
    Box(modifier.fillMaxWidth().height(50.dp).scale(pressScale(src)).clip(RoundedCornerShape(Radius.button))
        .background(LC.colors.surfaceRaised).clickable(src, null, role = Role.Button, onClick = onClick), Alignment.Center) {
        Text(text, color = LC.colors.textPrimary, fontWeight = FontWeight.SemiBold, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
    }
}

/** Selectable card for theme choices. Selected = accent border (solid) + check badge. */
@Composable
fun LCChoiceCard(label: String, sublabel: String? = null, selected: Boolean, onClick: () -> Unit,
                 modifier: Modifier = Modifier, preview: @Composable () -> Unit) {
    val shape = RoundedCornerShape(Radius.card)
    Box(modifier.clip(shape).background(if (selected) LC.accent.copy(alpha = 0.12f) else LC.colors.surface)
        .border(if (selected) 2.dp else 0.5.dp, if (selected) LC.accent else LC.colors.border, shape)
        .clickable(role = Role.RadioButton, onClick = onClick)
        .semantics { contentDescription = label + if (selected) ", selected" else "" }) {
        Column(Modifier.fillMaxWidth().padding(vertical = Spacing.lg), horizontalAlignment = Alignment.CenterHorizontally) {
            preview(); Spacer(Modifier.height(Spacing.sm))
            Text(label, color = LC.colors.textPrimary, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
            if (sublabel != null) Text(sublabel, color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
        }
        if (selected) Box(Modifier.align(Alignment.TopEnd).padding(Spacing.sm).size(24.dp).background(LC.accent, CircleShape), Alignment.Center) {
            Icon(Icons.Rounded.Check, stringResource(R.string.selected), tint = Color.White, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(Spacing.xxl), Arrangement.Center, Alignment.CenterHorizontally) {
        LogoTile(72.dp); Spacer(Modifier.height(Spacing.lg))
        Text(title, color = LC.colors.textPrimary, style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(Spacing.xs))
        Text(body, color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Toast: slide + fade, 300 ms. Sits above the tab bar; respects reduced motion. */
@Composable
fun ToastHost(message: String?, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    AnimatedVisibility(message != null, modifier,
        enter = if (reduced) fadeIn(tween(0)) else fadeIn(tween(LCMotion.TOAST_MS, easing = LCMotion.Standard)) + slideInVertically(tween(LCMotion.TOAST_MS, easing = LCMotion.Standard)) { it / 2 },
        exit = if (reduced) fadeOut(tween(0)) else fadeOut(tween(LCMotion.TOAST_MS, easing = LCMotion.Standard)) + slideOutVertically(tween(LCMotion.TOAST_MS, easing = LCMotion.Standard)) { it / 2 }) {
        Box(Modifier.background(LC.colors.surfaceRaised, RoundedCornerShape(Radius.card))
            .border(0.5.dp, LC.colors.border, RoundedCornerShape(Radius.card)).padding(horizontal = Spacing.lg, vertical = Spacing.md)) {
            Text(message ?: "", color = LC.colors.textPrimary, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
        }
    }
}
