package app.lockchat.ui.theme

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

val LocalLC = compositionLocalOf { LCPalette.PureBlack }
val LocalAccent = compositionLocalOf { AccentOption.BLUE.color }

/** Alpha-based border for colored (accent) surfaces: avoids a pasted-on look. */
val androidx.compose.ui.graphics.Color.accentBorder get() = this.copy(alpha = 0.35f)

object LC { val colors @Composable get() = LocalLC.current; val accent @Composable get() = LocalAccent.current }

/** Persists the three appearance choices (Pure Black / Soft Black / Light) plus accent + text size. */
class AppearanceStore(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var state by mutableStateOf(load()); private set
    private fun load() = AppearanceState(
        mode = runCatching { AppMode.valueOf(prefs.getString("mode", null)!!) }.getOrDefault(AppMode.DARK),
        darkBackground = runCatching { DarkBackground.valueOf(prefs.getString("bg", null)!!) }.getOrDefault(DarkBackground.PURE),
        accent = runCatching { AccentOption.valueOf(prefs.getString("accent", null)!!) }.getOrDefault(AccentOption.BLUE),
        textSize = runCatching { TextSizeOption.valueOf(prefs.getString("size", null)!!) }.getOrDefault(TextSizeOption.MEDIUM))
    fun update(transform: (AppearanceState) -> AppearanceState) {
        state = transform(state)
        prefs.edit().putString("mode", state.mode.name).putString("bg", state.darkBackground.name)
            .putString("accent", state.accent.name).putString("size", state.textSize.name).apply()
    }
}

private val Sans = FontFamily.SansSerif   // Roboto/system. SF Pro is not redistributable; swap in a licensed UI font via res/font later.
private val LCType = Typography(
    displayLarge = TextStyle(FontFamily.SansSerif, FontWeight.Bold, 34.sp, 41.sp, (-0.4).sp),   // large title
    titleLarge = TextStyle(Sans, FontWeight.SemiBold, 20.sp, 25.sp),
    titleMedium = TextStyle(Sans, FontWeight.SemiBold, 17.sp, 22.sp),                          // nav title / row title
    bodyLarge = TextStyle(Sans, FontWeight.Normal, 17.sp, 22.sp),
    bodyMedium = TextStyle(Sans, FontWeight.Normal, 15.sp, 20.sp),
    labelMedium = TextStyle(Sans, FontWeight.Medium, 13.sp, 18.sp, 0.2.sp),                    // section captions
    labelSmall = TextStyle(Sans, FontWeight.Medium, 11.sp, 13.sp),                             // tab labels
)

@Composable
fun LockChatTheme(appearance: AppearanceState, content: @Composable () -> Unit) {
    val c = appearance.colors
    val accent = appearance.accent.color
    val scheme = if (c.isDark) darkColorScheme(primary = accent, background = c.bg, surface = c.surface,
        onSurface = c.textPrimary, onBackground = c.textPrimary, onPrimary = Color.White, surfaceVariant = c.surfaceRaised)
    else lightColorScheme(primary = accent, background = c.bg, surface = c.surface,
        onSurface = c.textPrimary, onBackground = c.textPrimary, onPrimary = Color.White, surfaceVariant = c.surfaceRaised)

    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        val w = (view.context as Activity).window
        WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = !c.isDark; isAppearanceLightNavigationBars = !c.isDark }
    }
    val base = LocalDensity.current
    CompositionLocalProvider(
        LocalLC provides c, LocalAccent provides accent,
        LocalDensity provides Density(base.density, base.fontScale * appearance.textSize.scale),
    ) { MaterialTheme(colorScheme = scheme, typography = LCType, content = content) }
}
