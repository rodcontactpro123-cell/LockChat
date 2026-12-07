package app.lockchat.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lockchat.R
import androidx.activity.compose.BackHandler
import app.lockchat.data.SecureMessenger
import app.lockchat.ui.components.*
import app.lockchat.ui.theme.*

enum class Tab(val label: Int, val icon: ImageVector, val iconSelected: ImageVector) {
    CHATS(R.string.tab_chats, Icons.Outlined.ChatBubbleOutline, Icons.Rounded.ChatBubble),
    CALLS(R.string.tab_calls, Icons.Outlined.Call, Icons.Rounded.Call),
    SETTINGS(R.string.tab_settings, Icons.Outlined.Settings, Icons.Rounded.Settings),
    CREATOR(R.string.tab_creator, Icons.Outlined.WorkspacePremium, Icons.Rounded.WorkspacePremium),
}

/**
 * Four-tab shell. [isCreator] only controls whether the Creator tab is SHOWN; it grants nothing.
 * Every creator action is authorized server-side (see supabase/migrations/0003_functions.sql).
 */
@Composable
fun MainShell(store: AppearanceStore, isCreator: Boolean, messenger: SecureMessenger) {
    var tab by rememberSaveable { mutableStateOf(Tab.CHATS) }
    var inAppearance by rememberSaveable { mutableStateOf(false) }
    var openPeer by rememberSaveable { mutableStateOf<String?>(null) }
    var newChat by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = openPeer != null || newChat || inAppearance) { when { newChat -> newChat = false; openPeer != null -> openPeer = null; else -> inAppearance = false } }
    val tabs = remember(isCreator) { Tab.entries.filter { it != Tab.CREATOR || isCreator } }
    val reduced = rememberReducedMotion()

    Column(Modifier.fillMaxSize().background(LC.colors.bg)) {
        Box(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) {
            AnimatedContent(Triple(inAppearance, openPeer, newChat), label = "route", transitionSpec = {
                if (reduced) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                else (slideInHorizontally(tween(LCMotion.ENTER_MS, easing = LCMotion.Standard)) { if (targetState.first || targetState.second != null || targetState.third) it / 4 else -it / 4 } + fadeIn(tween(LCMotion.ENTER_MS)))
                    .togetherWith(fadeOut(tween(120)))   // outgoing fades out fast so both are never fully visible together
            }) { (appearance, peer, creating) ->
                if (creating) NewChatScreen(messenger, onBack = { newChat = false }, onPick = { newChat = false; openPeer = it })
                else if (peer != null) ConversationScreen(messenger, peer, onBack = { openPeer = null })
                else if (appearance) AppearanceScreen(store) { inAppearance = false }
                else AnimatedContent(tab, label = "tab", transitionSpec = { fadeIn(tween(if (reduced) 0 else LCMotion.ENTER_MS)) togetherWith fadeOut(tween(if (reduced) 0 else 120)) }) { t ->
                    when (t) {
                        Tab.CHATS -> ChatsList(messenger, onOpen = { openPeer = it }, onNew = { newChat = true })
                        Tab.CALLS -> Column { LargeTitle(stringResource(R.string.tab_calls)); EmptyState(stringResource(R.string.calls_empty_title), stringResource(R.string.calls_empty_body)) }
                        Tab.SETTINGS -> SettingsHome(onAppearance = { inAppearance = true })
                        Tab.CREATOR -> CreatorPlaceholder()
                    }
                }
            }
        }
        if (!inAppearance && openPeer == null && !newChat) TabBar(tabs, tab) { tab = it }
    }
}

@Composable
private fun SettingsHome(onAppearance: () -> Unit) {
    var q by remember { mutableStateOf("") }
    Column {
        LargeTitle(stringResource(R.string.tab_settings))
        LCSearchField(q, { q = it }, stringResource(R.string.search_settings))
        Spacer(Modifier.height(Spacing.lg))
        LCGroup {
            LCRow(stringResource(R.string.appearance), stringResource(R.string.appearance_sub), Icons.Outlined.WbSunny, onAppearance, divider = false)
        }
    }
}

@Composable
private fun CreatorPlaceholder() = Column {
    Text(stringResource(R.string.creator_label), Modifier.padding(start = Spacing.lg, top = Spacing.md), color = LC.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
    LargeTitle(stringResource(R.string.creator_title))
    EmptyState(stringResource(R.string.creator_title), stringResource(R.string.coming_soon))
}

@Composable
private fun TabBar(tabs: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit) {
    Column(Modifier.background(LC.colors.bg)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(LC.colors.separator))
        Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).height(56.dp)) {
            tabs.forEach { t ->
                val sel = t == selected
                val color = if (sel) LC.accent else LC.colors.textSecondary
                Column(Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { onSelect(t) },
                    Arrangement.Center, Alignment.CenterHorizontally) {
                    Icon(if (sel) t.iconSelected else t.icon, stringResource(t.label), tint = color, modifier = Modifier.size(24.dp))
                    Text(stringResource(t.label), color = color, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
