package app.lockchat.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.lockchat.R
import app.lockchat.ui.theme.*

/** 52 dp field with leading icon; password variant gets a show/hide toggle. Error state = destructive border (alpha, since it sits on a surface). */
@Composable
fun LCTextField(
    value: String, onChange: (String) -> Unit, placeholder: String, icon: ImageVector,
    modifier: Modifier = Modifier, password: Boolean = false, error: Boolean = false,
    capitalize: Boolean = false, imeAction: ImeAction = ImeAction.Next, onDone: (() -> Unit)? = null,
) {
    var visible by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(Radius.field)
    val c = LC.colors
    Row(modifier.fillMaxWidth().height(52.dp).background(c.surface, shape)
        .border(if (error) 1.dp else 0.5.dp, if (error) c.destructive.copy(alpha = 0.8f) else c.border, shape)
        .padding(horizontal = Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(Spacing.md))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, color = c.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
            BasicTextField(value, onChange, singleLine = true, cursorBrush = SolidColor(LC.accent),
                textStyle = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(color = c.textPrimary),
                visualTransformation = if (password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (password) KeyboardType.Password else KeyboardType.Ascii,
                    imeAction = imeAction, autoCorrectEnabled = false,
                    capitalization = if (capitalize) androidx.compose.ui.text.input.KeyboardCapitalization.Characters else androidx.compose.ui.text.input.KeyboardCapitalization.None),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { onDone?.invoke() }, onGo = { onDone?.invoke() }),
                modifier = Modifier.fillMaxWidth())
        }
        if (password) Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
            stringResource(if (visible) R.string.hide_password else R.string.show_password), tint = c.textSecondary,
            modifier = Modifier.size(24.dp).clickable { visible = !visible })
    }
}

@Composable
fun FieldError(text: String?) {
    if (text != null) Text(text, Modifier.fillMaxWidth().padding(start = Spacing.xs, top = Spacing.xs),
        color = LC.colors.destructive, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
}
