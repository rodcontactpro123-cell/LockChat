package app.lockchat.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lockchat.LockChatApp
import app.lockchat.BuildConfig
import app.lockchat.R
import app.lockchat.data.InviteStatus
import app.lockchat.data.RegisterResult
import app.lockchat.ui.components.*
import app.lockchat.ui.theme.*
import kotlinx.coroutines.launch

private enum class Step { INVITE, CREATE, LOGIN }

private val USERNAME = Regex("^[a-z0-9_.]{3,24}$")

/**
 * Invite code -> create account -> (gate decides: pending / active). All checks here are UX only; the server re-validates everything
 * (edge function `register`, rate limited), so bypassing this UI gains nothing.
 */
@Composable
fun OnboardingFlow(app: LockChatApp, onSignedIn: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(Step.INVITE) }
    var code by rememberSaveable { mutableStateOf("") }          // only populated after the server said "valid"
    var notice by remember { mutableStateOf<Int?>(null) }
    val reduced = rememberReducedMotion()

    AnimatedContent(step, label = "onboarding", transitionSpec = {
        if (reduced) fadeIn(tween(0)) togetherWith fadeOut(tween(0)) else {
            val fwd = targetState.ordinal > initialState.ordinal
            (slideInHorizontally(tween(LCMotion.MULTI_MS, easing = LCMotion.MultiStep)) { if (fwd) it / 3 else -it / 3 } + fadeIn(tween(LCMotion.MULTI_MS, easing = LCMotion.MultiStep)))
                .togetherWith(fadeOut(tween(150)))
        }
    }) { s ->
        when (s) {
            Step.INVITE -> InviteScreen(app, onValid = { code = it; step = Step.CREATE }, onHaveAccount = { step = Step.LOGIN })
            Step.CREATE -> CreateAccountScreen(app, code, onBack = { step = Step.INVITE },
                onDone = onSignedIn, onAccountCreatedButLoginFailed = { notice = R.string.account_created_login; step = Step.LOGIN },
                onHaveAccount = { step = Step.LOGIN })
            Step.LOGIN -> LoginScreen(app, notice, onSignedIn, onNeedInvite = { notice = null; step = Step.INVITE })
        }
    }
}

@Composable
private fun AuthColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(LC.colors.bg).windowInsetsPadding(WindowInsets.systemBars).imePadding()
        .verticalScroll(rememberScrollState()).padding(horizontal = Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(Spacing.xxl)); content(); Spacer(Modifier.height(Spacing.xl))
    }
}

@Composable
private fun Hero(title: String, subtitle: String, big: Boolean = true) {
    ScaleFadeIn { Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (LC.colors.isDark) LockChatLogo(if (big) 112.dp else 88.dp) else LogoTile(if (big) 112.dp else 88.dp)
        Spacer(Modifier.height(Spacing.lg))
        Text(title, color = LC.colors.textPrimary, style = androidx.compose.material3.MaterialTheme.typography.displayLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(Spacing.xs))
        Text(subtitle, color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    } }
}

@Composable
private fun InviteScreen(app: LockChatApp, onValid: (String) -> Unit, onHaveAccount: () -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val unavailable = stringResource(R.string.contact_unavailable)

    fun submit() {
        if (busy || input.isBlank()) return
        busy = true; error = null
        scope.launch {
            val clean = input.trim().uppercase()
            when (app.auth.verifyInvite(clean)) {
                InviteStatus.VALID -> onValid(clean)
                InviteStatus.INVALID -> error = R.string.err_invite_invalid
                InviteStatus.EXPIRED -> error = R.string.err_invite_expired
                InviteStatus.REVOKED -> error = R.string.err_invite_revoked
                InviteStatus.USED -> error = R.string.err_invite_used
                InviteStatus.RATE_LIMITED -> error = R.string.err_rate
                InviteStatus.ERROR -> error = R.string.err_network
            }
            busy = false
        }
    }

    Box {
        AuthColumn {
            Hero(stringResource(R.string.app_name), stringResource(R.string.tagline))
            Spacer(Modifier.height(Spacing.xxl))
            Column(Modifier.fillMaxWidth().background(LC.colors.surface, RoundedCornerShape(Radius.card)).padding(Spacing.lg)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Shield, null, tint = LC.accent, modifier = Modifier.size(32.dp)); Spacer(Modifier.width(Spacing.md))
                    Column {
                        Text(stringResource(R.string.invite_required_title), color = LC.colors.textPrimary, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.invite_required_body), color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(Spacing.lg))
                LCTextField(input, { input = it; error = null }, stringResource(R.string.invite_hint), Icons.Outlined.VpnKey,
                    error = error != null, capitalize = true, imeAction = ImeAction.Go, onDone = ::submit)
                FieldError(error?.let { stringResource(it) })
            }
            Spacer(Modifier.height(Spacing.lg))
            Box(Modifier.fillMaxWidth()) {
                LCPrimaryButton(stringResource(R.string.action_continue), ::submit, enabled = input.isNotBlank() && !busy)
                if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterEnd).padding(end = Spacing.lg).size(22.dp), color = Color.White, strokeWidth = 2.dp)
            }
            Spacer(Modifier.height(Spacing.lg))
            Text(stringResource(R.string.have_account), color = LC.accent, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                modifier = Modifier.clickable(onClick = onHaveAccount).padding(Spacing.md))
            Spacer(Modifier.height(Spacing.md))
            Text(stringResource(R.string.no_code), color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.contact_creator), color = LC.accent, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                modifier = Modifier.clickable {
                    if (BuildConfig.CREATOR_CONTACT_URL.isBlank()) toast = unavailable
                    else runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.CREATOR_CONTACT_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { toast = unavailable }
                }.padding(Spacing.md))
        }
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = Spacing.xl))
        LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(2500); toast = null } }
    }
}

@Composable
private fun CreateAccountScreen(app: LockChatApp, code: String, onBack: () -> Unit, onDone: () -> Unit,
                                onAccountCreatedButLoginFailed: () -> Unit, onHaveAccount: () -> Unit) {
    var user by rememberSaveable { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }          // never saved to instance state
    var pw2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var errorField by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (busy) return
        val u = user.trim().lowercase()
        when {
            !USERNAME.matches(u) -> { error = R.string.err_username; errorField = 1; return }
            pw.length < 10 -> { error = R.string.err_password_short; errorField = 2; return }
            pw != pw2 -> { error = R.string.err_password_match; errorField = 3; return }
        }
        busy = true; error = null
        scope.launch {
            when (val r = app.auth.register(code, u, pw)) {
                is RegisterResult.Ok -> {
                    val signedIn = runCatching { app.auth.signIn(u, pw) }.isSuccess
                    if (signedIn) onDone() else onAccountCreatedButLoginFailed()
                }
                is RegisterResult.Failed -> { errorField = if (r.reason.startsWith("bad_password")) 2 else 1; error = when (r.reason) {
                    "username_unavailable" -> R.string.err_username_taken; "bad_username" -> R.string.err_username
                    "bad_password" -> R.string.err_password_short; "rate_limited" -> R.string.err_rate
                    "invite_invalid" -> R.string.err_invite_invalid; "invite_expired" -> R.string.err_invite_expired
                    "invite_revoked" -> R.string.err_invite_revoked; "invite_used" -> R.string.err_invite_used
                    "network" -> R.string.err_network; else -> R.string.err_generic } }
            }
            busy = false
        }
    }

    Box {
        AuthColumn {
            NavBar("", onBack)
            Hero(stringResource(R.string.welcome_title), stringResource(R.string.welcome_sub), big = false)
            Spacer(Modifier.height(Spacing.xl))
            LCTextField(user, { user = it; error = null }, stringResource(R.string.username), Icons.Outlined.Person, error = errorField == 1 && error != null)
            if (errorField == 1) FieldError(error?.let { stringResource(it) })
            Spacer(Modifier.height(Spacing.md))
            LCTextField(pw, { pw = it; error = null }, stringResource(R.string.password), Icons.Outlined.Lock, password = true, error = errorField == 2 && error != null)
            if (errorField == 2) FieldError(error?.let { stringResource(it) })
            Spacer(Modifier.height(Spacing.md))
            LCTextField(pw2, { pw2 = it; error = null }, stringResource(R.string.confirm_password), Icons.Outlined.Lock, password = true,
                error = errorField == 3 && error != null, imeAction = ImeAction.Done, onDone = ::submit)
            if (errorField == 3) FieldError(error?.let { stringResource(it) })
            Spacer(Modifier.height(Spacing.xl))
            Box(Modifier.fillMaxWidth()) {
                LCPrimaryButton(stringResource(R.string.create_account), ::submit, enabled = !busy)
                if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterEnd).padding(end = Spacing.lg).size(22.dp), color = Color.White, strokeWidth = 2.dp)
            }
            Spacer(Modifier.height(Spacing.lg))
            Text(stringResource(R.string.have_account), color = LC.accent, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                modifier = Modifier.clickable(onClick = onHaveAccount).padding(Spacing.md))
        }
    }
}

@Composable
private fun LoginScreen(app: LockChatApp, notice: Int?, onSignedIn: () -> Unit, onNeedInvite: () -> Unit) {
    var user by rememberSaveable { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (busy || user.isBlank() || pw.isEmpty()) return
        busy = true; error = null
        scope.launch {
            runCatching { app.auth.signIn(user.trim(), pw) }
                .onSuccess { onSignedIn() }
                .onFailure { e -> error = when {
                    e.message?.contains("banned", true) == true -> R.string.err_suspended   // GoTrue: user_banned
                    e.message?.contains("rate", true) == true || e.message?.contains("429") == true -> R.string.err_rate
                    e.message?.contains("Unable to resolve", true) == true || e is java.io.IOException -> R.string.err_network
                    else -> R.string.err_login   // never say which of username/password was wrong
                } }
            busy = false
        }
    }

    AuthColumn {
        Hero(stringResource(R.string.login_title), stringResource(notice ?: R.string.login_sub), big = false)
        Spacer(Modifier.height(Spacing.xl))
        LCTextField(user, { user = it; error = null }, stringResource(R.string.username), Icons.Outlined.Person, error = error != null)
        Spacer(Modifier.height(Spacing.md))
        LCTextField(pw, { pw = it; error = null }, stringResource(R.string.password), Icons.Outlined.Lock, password = true, error = error != null,
            imeAction = ImeAction.Done, onDone = ::submit)
        FieldError(error?.let { stringResource(it) })
        Spacer(Modifier.height(Spacing.xl))
        Box(Modifier.fillMaxWidth()) {
            LCPrimaryButton(stringResource(R.string.log_in), ::submit, enabled = !busy)
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterEnd).padding(end = Spacing.lg).size(22.dp), color = Color.White, strokeWidth = 2.dp)
        }
        Spacer(Modifier.height(Spacing.lg))
        Text(stringResource(R.string.use_invite_code), color = LC.accent, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
            modifier = Modifier.clickable(onClick = onNeedInvite).padding(Spacing.md))
    }
}
