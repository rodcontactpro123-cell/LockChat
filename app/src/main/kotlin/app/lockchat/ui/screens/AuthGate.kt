package app.lockchat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lockchat.LockChatApp
import app.lockchat.R
import app.lockchat.data.CryptoBootstrap
import app.lockchat.ui.components.*
import app.lockchat.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the SERVER says about this device's account. The UI only reflects it; RLS enforces it. */
sealed interface Gate {
    data object Loading : Gate
    data object SignedOut : Gate
    data object Pending : Gate
    data object Offline : Gate
    data class Blocked(val permanent: Boolean, val declined: Boolean, val until: String?) : Gate
    data class Active(val userId: String, val isCreator: Boolean) : Gate
}

private suspend fun resolve(app: LockChatApp): Gate {
    if (!app.auth.hasSession()) return Gate.SignedOut
    val uid = app.auth.currentUserId() ?: return Gate.SignedOut
    val st = app.auth.myStatus() ?: return Gate.Offline
    return when {
        st.banned -> Gate.Blocked(st.permanent, false, st.bannedUntil)
        st.status == "declined" -> Gate.Blocked(false, true, null)
        st.status == "pending" -> Gate.Pending
        st.status == "active" -> Gate.Active(uid, st.role == "creator")
        else -> Gate.Offline
    }
}

@Composable
fun AuthGate(app: LockChatApp, store: AppearanceStore) {
    val scope = rememberCoroutineScope()
    var gate by remember { mutableStateOf<Gate>(Gate.Loading) }
    val refresh: () -> Unit = { scope.launch { gate = resolve(app) } }
    val signOut: () -> Unit = { scope.launch { app.auth.signOut(); gate = Gate.SignedOut } }
    LaunchedEffect(Unit) { refresh() }

    when (val g = gate) {
        Gate.Loading -> Box(Modifier.fillMaxSize().background(LC.colors.bg), Alignment.Center) { CircularProgressIndicator(color = LC.colors.textSecondary, strokeWidth = 2.dp, modifier = Modifier.size(24.dp)) }
        Gate.SignedOut -> OnboardingFlow(app, onSignedIn = refresh)
        Gate.Pending -> {
            LaunchedEffect(Unit) { while (true) { delay(5000); val n = resolve(app); if (n != Gate.Pending) { gate = n; break } } }   // polls; realtime push can replace this
            StatusScreen(R.string.pending_title, stringResource(R.string.pending_body), spinner = true, secondary = R.string.sign_out, onSecondary = signOut)
        }
        Gate.Offline -> StatusScreen(R.string.offline_title, stringResource(R.string.offline_body), primary = R.string.retry, onPrimary = refresh,
            secondary = R.string.sign_out, onSecondary = signOut)
        is Gate.Blocked -> StatusScreen(R.string.blocked_title, when {
            g.declined -> stringResource(R.string.blocked_declined)
            g.permanent -> stringResource(R.string.blocked_permanent)
            else -> stringResource(R.string.blocked_until, g.until?.take(16)?.replace('T', ' ') ?: "")
        }, secondary = R.string.sign_out, onSecondary = signOut)
        is Gate.Active -> SecuredShell(app, store, g, onSignOut = signOut)
    }
}

@Composable
private fun StatusScreen(title: Int, body: String, spinner: Boolean = false, primary: Int? = null, onPrimary: () -> Unit = {},
                         secondary: Int? = null, onSecondary: () -> Unit = {}) {
    Column(Modifier.fillMaxSize().background(LC.colors.bg).windowInsetsPadding(WindowInsets.systemBars).padding(Spacing.xl),
        Arrangement.Center, Alignment.CenterHorizontally) {
        ScaleFadeIn { Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (LC.colors.isDark) LockChatLogo(96.dp) else LogoTile(96.dp)
            Spacer(Modifier.height(Spacing.xl))
            Text(stringResource(title), color = LC.colors.textPrimary, style = androidx.compose.material3.MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(Spacing.sm))
            Text(body, color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        } }
        if (spinner) { Spacer(Modifier.height(Spacing.xl)); CircularProgressIndicator(color = LC.colors.textSecondary, strokeWidth = 2.dp, modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.height(Spacing.xxl))
        if (primary != null) { LCPrimaryButton(stringResource(primary), onPrimary); Spacer(Modifier.height(Spacing.md)) }
        if (secondary != null) LCSecondaryButton(stringResource(secondary), onSecondary)
    }
}

private sealed interface Init {
    data object Running : Init
    data object Ready : Init
    data class Failed(val stage: CryptoBootstrap.Stage, val detail: String, val canReset: Boolean) : Init
}

/**
 * Messaging is impossible until encryption initialisation has fully succeeded (see CryptoBootstrap): the messenger object
 * does not even exist before then, so no code path can send early. Failures are explained and can be retried.
 */
@Composable
private fun SecuredShell(app: LockChatApp, store: AppearanceStore, g: Gate.Active, onSignOut: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var init by remember { mutableStateOf<Init>(Init.Running) }
    var confirmReset by remember { mutableStateOf(false) }
    LaunchedEffect(g.userId, attempt) {
        init = Init.Running
        init = when (val r = app.bootstrap.run(g.userId)) {
            CryptoBootstrap.Result.Ready -> Init.Ready
            is CryptoBootstrap.Result.Failed -> Init.Failed(r.stage, r.detail, r.canResetLocalKeys)
        }
    }
    when (val i = init) {
        Init.Running -> StatusScreen(R.string.securing_title, stringResource(R.string.securing_body), spinner = true)
        is Init.Failed -> {
            if (confirmReset) StatusScreen(R.string.reset_keys, stringResource(R.string.reset_keys_warning),
                primary = R.string.reset_keys, onPrimary = { app.bootstrap.resetLocalKeys(); confirmReset = false; attempt++ },
                secondary = R.string.back, onSecondary = { confirmReset = false })
            else StatusScreen(R.string.crypto_failed_title, stringResource(R.string.crypto_failed_body) + "\n\n[" + i.stage.name + "] " + i.detail.take(160),
                primary = R.string.retry, onPrimary = { attempt++ },
                secondary = if (i.canReset) R.string.reset_keys else R.string.sign_out, onSecondary = { if (i.canReset) confirmReset = true else onSignOut() })
        }
        Init.Ready -> {
            val messenger = remember(g.userId) { app.createMessenger(g.userId) }
            LaunchedEffect(messenger) { messenger.run(app.syncTriggers) }       // realtime + catch-up; cancelled when this screen leaves
            MainShell(store, isCreator = g.isCreator, messenger = messenger)
        }
    }
}
