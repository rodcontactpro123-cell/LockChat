package app.lockchat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lockchat.ui.screens.AuthGate
import app.lockchat.ui.screens.SplashScreen
import app.lockchat.ui.theme.LockChatTheme

class MainActivity : ComponentActivity() {
    override fun onStart() { super.onStart(); (application as LockChatApp).syncTriggers.tryEmit(Unit) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = (application as LockChatApp).appearance
        setContent {
            LockChatTheme(store.state) {
                var splashDone by rememberSaveable { mutableStateOf(false) }
                if (!splashDone) SplashScreen(onFinished = { splashDone = true })
                else AuthGate(application as LockChatApp, store)   // session -> invite/signup/login -> pending/blocked/active shell
            }
        }
    }
}
