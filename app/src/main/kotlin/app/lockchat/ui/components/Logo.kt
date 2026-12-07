package app.lockchat.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lockchat.R

/** The OFFICIAL LockChat mark, unmodified (derived from tools/lockchat_logo_source.png). It is white, so on light surfaces use [LogoTile]. */
@Composable
fun LockChatLogo(size: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.lockchat_mark), stringResource(R.string.app_name), modifier.size(size))
}

/** Mark on its black rounded tile (same treatment as the app icon). Use wherever the surface is light or busy. */
@Composable
fun LogoTile(size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(Color.Black, RoundedCornerShape(size * 0.225f)), Alignment.Center) {
        LockChatLogo(size * 0.72f, Modifier.padding(0.dp))
    }
}
