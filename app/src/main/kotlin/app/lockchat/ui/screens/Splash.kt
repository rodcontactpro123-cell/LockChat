package app.lockchat.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lockchat.R
import app.lockchat.ui.components.LockChatLogo
import app.lockchat.ui.theme.*
import kotlinx.coroutines.delay

/** Pure black, official logo scale-fades in (350 ms multi-step curve), tagline follows, then hands off. Always black: not theme dependent. */
@Composable
fun SplashScreen(onFinished: () -> Unit, ready: Boolean = true) {
    var phase by remember { mutableIntStateOf(0) }
    val reduced = rememberReducedMotion()
    LaunchedEffect(Unit) { phase = 1; delay(if (reduced) 0 else 450); phase = 2 }
    LaunchedEffect(phase, ready) { if (phase == 2 && ready) { delay(if (reduced) 0 else 500); onFinished() } }
    val logoT by animateFloatAsState(if (phase >= 1) 1f else 0f, lcSpec(LCMotion.MULTI_MS, multiStep = true), label = "logo")
    val textT by animateFloatAsState(if (phase >= 2) 1f else 0f, lcSpec(LCMotion.ENTER_MS), label = "tag")
    Box(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.systemBars), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LockChatLogo(132.dp, Modifier.graphicsLayer { alpha = logoT; val s = 0.97f + 0.03f * logoT; scaleX = s; scaleY = s })
            Spacer(Modifier.height(20.dp))
            Text(stringResource(R.string.app_name), color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.displayLarge,
                modifier = Modifier.graphicsLayer { alpha = textT })
            Text(stringResource(R.string.tagline), color = Color(0xFF8E8E93), style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                modifier = Modifier.graphicsLayer { alpha = textT })
        }
        if (phase >= 2 && !ready) CircularProgressIndicator(Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp).size(22.dp), color = Color(0xFF8E8E93), strokeWidth = 2.dp)
    }
}
