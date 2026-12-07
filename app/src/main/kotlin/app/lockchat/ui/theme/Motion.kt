package app.lockchat.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext

/** Motion language: one curve for most things, a snappier in/out curve for multi-step content. */
object LCMotion {
    val Standard = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
    val MultiStep = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)
    const val ENTER_MS = 250
    const val TOAST_MS = 300
    const val MULTI_MS = 350
}

/** True when the user turned animations off (Developer options / "Remove animations"). */
@Composable
fun rememberReducedMotion(): Boolean {
    val ctx = LocalContext.current
    return remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

@Composable
fun <T> lcSpec(ms: Int = LCMotion.ENTER_MS, multiStep: Boolean = false): FiniteAnimationSpec<T> =
    if (rememberReducedMotion()) snap() else tween(ms, easing = if (multiStep) LCMotion.MultiStep else LCMotion.Standard)

/** Entrance: fade + scale 0.97 -> 1.0 (250 ms, Standard curve). Only the layer is animated, so no recomposition per frame. */
@Composable
fun ScaleFadeIn(modifier: Modifier = Modifier, ms: Int = LCMotion.ENTER_MS, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val t by animateFloatAsState(if (shown) 1f else 0f, lcSpec(ms), label = "scaleFadeIn")
    Box(modifier.graphicsLayer { alpha = t; val s = 0.97f + 0.03f * t; scaleX = s; scaleY = s }) { content() }
}
