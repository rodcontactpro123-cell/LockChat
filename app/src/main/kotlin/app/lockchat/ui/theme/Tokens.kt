package app.lockchat.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Surface tones are layered: bg < surface < surfaceRaised (menus, sheets). Sampled from the supplied mockups. */
@Immutable
data class LCColors(
    val bg: Color, val surface: Color, val surfaceRaised: Color,
    val textPrimary: Color, val textSecondary: Color, val textTertiary: Color,
    val bubbleIncoming: Color,
    /** Solid hex border for neutral surfaces. For borders on COLORED surfaces use [accentBorder] (alpha-based). */
    val border: Color, val separator: Color,
    val destructive: Color, val success: Color, val isDark: Boolean,
)

object LCPalette {
    private val destructive = Color(0xFFFF453A)
    private val success = Color(0xFF30D158)
    val PureBlack = LCColors(
        bg = Color(0xFF000000), surface = Color(0xFF121314), surfaceRaised = Color(0xFF1C1C1F),
        textPrimary = Color(0xFFFFFFFF), textSecondary = Color(0xFF8E8E93), textTertiary = Color(0xFF5C5C61),
        bubbleIncoming = Color(0xFF1C1C1F), border = Color(0xFF26262A), separator = Color(0x1AFFFFFF),
        destructive = destructive, success = success, isDark = true)
    val SoftBlack = PureBlack.copy(
        bg = Color(0xFF050506), surface = Color(0xFF131316), surfaceRaised = Color(0xFF1D1D21),
        bubbleIncoming = Color(0xFF1D1D21), border = Color(0xFF28282D))
    val Light = LCColors(
        bg = Color(0xFFF2F2F7), surface = Color(0xFFFFFFFF), surfaceRaised = Color(0xFFFFFFFF),
        textPrimary = Color(0xFF000000), textSecondary = Color(0xFF6C6C70), textTertiary = Color(0xFFAEAEB2),
        bubbleIncoming = Color(0xFFE9E9EB), border = Color(0xFFD9D9DE), separator = Color(0x1F000000),
        destructive = Color(0xFFFF3B30), success = Color(0xFF34C759), isDark = false)
}

enum class AppMode { DARK, LIGHT }
enum class DarkBackground(val hex: String) { PURE("#000000"), SOFT("#050506") }
enum class TextSizeOption(val scale: Float) { SMALL(0.92f), MEDIUM(1f), LARGE(1.12f) }

/** Accent options from the Appearance mockup. */
enum class AccentOption(val color: Color) {
    BLUE(Color(0xFF0A7AFF)), PURPLE(Color(0xFF7B2FF7)), PINK(Color(0xFFF0338D)),
    RED(Color(0xFFFF3B30)), ORANGE(Color(0xFFFF9500)), GREEN(Color(0xFF30D158)),
}

@Immutable
data class AppearanceState(
    val mode: AppMode = AppMode.DARK, val darkBackground: DarkBackground = DarkBackground.PURE,
    val accent: AccentOption = AccentOption.BLUE, val textSize: TextSizeOption = TextSizeOption.MEDIUM,
) {
    val colors: LCColors get() = when {
        mode == AppMode.LIGHT -> LCPalette.Light
        darkBackground == DarkBackground.SOFT -> LCPalette.SoftBlack
        else -> LCPalette.PureBlack
    }
}

object Spacing { val xs = 4.dp; val sm = 8.dp; val md = 12.dp; val lg = 16.dp; val xl = 24.dp; val xxl = 32.dp }
object Radius { val field = 12.dp; val card = 14.dp; val button = 14.dp; val sheet = 20.dp; val bubble = 18.dp }
