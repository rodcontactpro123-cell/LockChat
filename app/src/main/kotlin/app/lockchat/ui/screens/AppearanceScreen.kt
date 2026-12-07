package app.lockchat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lockchat.R
import app.lockchat.ui.components.*
import app.lockchat.ui.theme.*

@Composable
fun AppearanceScreen(store: AppearanceStore, onBack: () -> Unit) {
    val s = store.state
    Column(Modifier.fillMaxSize().background(LC.colors.bg)) {
        NavBar(stringResource(R.string.appearance), onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = Spacing.xl)) {
            SectionCaption(stringResource(R.string.app_theme))
            Row(Modifier.padding(horizontal = Spacing.lg), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                LCChoiceCard(stringResource(R.string.theme_dark), selected = s.mode == AppMode.DARK, modifier = Modifier.weight(1f),
                    onClick = { store.update { it.copy(mode = AppMode.DARK) } }) { Icon(Icons.Rounded.DarkMode, null, tint = LC.colors.textPrimary, modifier = Modifier.size(40.dp)) }
                LCChoiceCard(stringResource(R.string.theme_light), selected = s.mode == AppMode.LIGHT, modifier = Modifier.weight(1f),
                    onClick = { store.update { it.copy(mode = AppMode.LIGHT) } }) { Icon(Icons.Rounded.LightMode, null, tint = LC.colors.textPrimary, modifier = Modifier.size(40.dp)) }
            }
            SectionCaption(stringResource(R.string.dark_background))
            Row(Modifier.padding(horizontal = Spacing.lg), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                listOf(DarkBackground.PURE to R.string.pure_black, DarkBackground.SOFT to R.string.soft_black).forEach { (bg, label) ->
                    LCChoiceCard(stringResource(label), bg.hex, selected = s.mode == AppMode.DARK && s.darkBackground == bg, modifier = Modifier.weight(1f),
                        onClick = { store.update { it.copy(mode = AppMode.DARK, darkBackground = bg) } }) {
                        Box(Modifier.size(44.dp).background(Color(android.graphics.Color.parseColor(bg.hex)), RoundedCornerShape(10.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp)))   // alpha border on a dark swatch
                    }
                }
            }
            SectionCaption(stringResource(R.string.accent_color))
            Row(Modifier.padding(horizontal = Spacing.lg + 4.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                AccentOption.entries.forEach { a ->
                    val sel = s.accent == a
                    Box(Modifier.size(44.dp).border(if (sel) 2.dp else 0.dp, if (sel) a.color.copy(alpha = 0.55f) else Color.Transparent, CircleShape).padding(4.dp)
                        .background(a.color, CircleShape).clickable { store.update { it.copy(accent = a) } }
                        .semantics { contentDescription = a.name.lowercase() + if (sel) ", selected" else "" })
                }
            }
            SectionCaption(stringResource(R.string.text_size))
            Row(Modifier.padding(horizontal = Spacing.lg), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                listOf(TextSizeOption.SMALL to R.string.size_small, TextSizeOption.MEDIUM to R.string.size_medium, TextSizeOption.LARGE to R.string.size_large).forEach { (o, l) ->
                    val sel = s.textSize == o
                    Box(Modifier.weight(1f).height(44.dp).background(if (sel) LC.accent else LC.colors.surface, RoundedCornerShape(Radius.field))
                        .clickable { store.update { it.copy(textSize = o) } }, Alignment.Center) {
                        Text(stringResource(l), color = if (sel) Color.White else LC.colors.textPrimary, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Spacer(Modifier.height(Spacing.xl))
            Row(Modifier.padding(horizontal = Spacing.lg).fillMaxWidth().background(LC.colors.surface, RoundedCornerShape(Radius.card)).padding(Spacing.lg),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Info, null, tint = LC.accent); Spacer(Modifier.width(Spacing.md))
                Text(stringResource(R.string.appearance_note), color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
