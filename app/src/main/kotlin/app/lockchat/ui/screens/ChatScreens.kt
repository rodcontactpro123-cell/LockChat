package app.lockchat.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lockchat.R
import app.lockchat.data.*
import app.lockchat.ui.components.*
import app.lockchat.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private val T @Composable get() = androidx.compose.material3.MaterialTheme.typography

@Composable
private fun Avatar(name: String, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).background(LC.accent.copy(alpha = 0.22f), CircleShape), Alignment.Center) {
        Text(name.firstOrNull()?.uppercase() ?: "?", color = LC.accent, fontWeight = FontWeight.SemiBold, style = T.titleMedium)
    }
}

@Composable
private fun listTime(ts: Long): String {
    val now = System.currentTimeMillis()
    return when {
        DateUtils.isToday(ts) -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ts))
        DateUtils.isToday(ts + DateUtils.DAY_IN_MILLIS) -> stringResource(R.string.yesterday)
        else -> DateUtils.formatDateTime(androidx.compose.ui.platform.LocalContext.current, ts, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    }
}

@Composable
fun ChatsList(m: SecureMessenger, onOpen: (String) -> Unit, onNew: () -> Unit) {
    val version by m.store.version.collectAsState()
    val convos = remember(version) { m.store.conversations() }
    var q by remember { mutableStateOf("") }
    LaunchedEffect(convos.map { it.peerId }) { runCatching { m.resolvePeers(convos.map { it.peerId }) } }
    val unknown = stringResource(R.string.unknown_member)
    val shown = convos.filter { q.isBlank() || (m.store.peerName(it.peerId) ?: "").contains(q, ignoreCase = true) }
    Column {
        LargeTitle(stringResource(R.string.tab_chats)) {
            Icon(Icons.Outlined.EditNote, stringResource(R.string.new_chat), tint = LC.accent, modifier = Modifier.size(28.dp).clickable(onClick = onNew))
        }
        LCSearchField(q, { q = it }, stringResource(R.string.search_chats))
        Spacer(Modifier.height(Spacing.sm))
        if (convos.isEmpty()) EmptyState(stringResource(R.string.chats_empty_title), stringResource(R.string.chats_empty_body))
        else LazyColumn(Modifier.fillMaxSize()) {
            items(shown, key = { it.peerId }) { c ->
                val name = m.store.peerName(c.peerId) ?: unknown
                Row(Modifier.fillMaxWidth().clickable { onOpen(c.peerId) }.padding(horizontal = Spacing.lg, vertical = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(name, 52.dp); Spacer(Modifier.width(Spacing.md))
                    Column(Modifier.weight(1f)) {
                        Row { Text(name, Modifier.weight(1f), color = LC.colors.textPrimary, style = T.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listTime(c.lastTs), color = LC.colors.textSecondary, style = T.bodyMedium) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.lastBody.ifBlank { stringResource(R.string.undecryptable) }, Modifier.weight(1f), color = LC.colors.textSecondary, style = T.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (c.unread > 0) Box(Modifier.padding(start = Spacing.sm).defaultMinSize(22.dp, 22.dp).background(LC.accent, CircleShape).padding(horizontal = 6.dp), Alignment.Center) {
                                Text(c.unread.toString(), color = Color.White, style = T.labelSmall) }
                        }
                    }
                }
                Box(Modifier.padding(start = 52.dp + Spacing.lg + Spacing.md).fillMaxWidth().height(0.5.dp).background(LC.colors.separator))
            }
        }
    }
}

@Composable
fun NewChatScreen(m: SecureMessenger, onBack: () -> Unit, onPick: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Member>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    LaunchedEffect(q) {
        searched = false
        if (q.trim().length < 3) { results = emptyList(); return@LaunchedEffect }
        delay(300)                                            // debounce: the server rate-limits searches
        results = runCatching { m.searchMembers(q.trim()) }.getOrDefault(emptyList()); searched = true
    }
    Column(Modifier.fillMaxSize().background(LC.colors.bg)) {
        NavBar(stringResource(R.string.new_chat), onBack)
        LCSearchField(q, { q = it.lowercase() }, stringResource(R.string.search_people))
        Spacer(Modifier.height(Spacing.md))
        when {
            q.trim().length < 3 -> Text(stringResource(R.string.search_min), Modifier.padding(Spacing.lg), color = LC.colors.textSecondary, style = T.bodyMedium)
            searched && results.isEmpty() -> Text(stringResource(R.string.no_results), Modifier.padding(Spacing.lg), color = LC.colors.textSecondary, style = T.bodyMedium)
            else -> LazyColumn { items(results, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().clickable { m.store.putPeerName(r.id, r.name); onPick(r.id) }.padding(horizontal = Spacing.lg, vertical = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(r.name, 44.dp); Spacer(Modifier.width(Spacing.md)); Text(r.name, color = LC.colors.textPrimary, style = T.bodyLarge)
                } } }
        }
    }
}

@Composable
fun ConversationScreen(m: SecureMessenger, peer: String, onBack: () -> Unit) {
    val version by m.store.version.collectAsState()
    val msgs = remember(version, peer) { m.store.list(peer) }
    val name = m.store.peerName(peer) ?: stringResource(R.string.unknown_member)
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(peer) { runCatching { m.resolvePeers(listOf(peer)) } }
    LaunchedEffect(peer, version) { m.markRead(peer) }                 // mark what is on screen as read (server receipt retried until it succeeds)
    val lastOut = msgs.lastOrNull { it.outgoing }

    Column(Modifier.fillMaxSize().background(LC.colors.bg).imePadding()) {
        Box(Modifier.fillMaxWidth().padding(vertical = Spacing.sm)) {
            Box(Modifier.align(Alignment.CenterStart).clickable(onClick = onBack).padding(horizontal = Spacing.lg, vertical = Spacing.sm).semantics { contentDescription = "Back" }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, null, tint = LC.accent, modifier = Modifier.size(20.dp)) }
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {          // Apple-style centered header
                Avatar(name, 40.dp); Spacer(Modifier.height(2.dp))
                Text(name, color = LC.colors.textPrimary, style = T.labelMedium, maxLines = 1)
            }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(LC.colors.separator))
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(msgs.reversed(), key = { it.clientMsgId }) { msg -> Bubble(msg, isLastOut = msg.clientMsgId == lastOut?.clientMsgId) { scope.launch { m.retry(peer, msg.clientMsgId) } } }
            item { Row(Modifier.fillMaxWidth().padding(vertical = Spacing.md), Arrangement.Center, Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lock, null, tint = LC.colors.textSecondary, modifier = Modifier.size(12.dp)); Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.encrypted_banner), color = LC.colors.textSecondary, style = T.labelMedium) } }
        }
        Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = Spacing.lg, vertical = Spacing.sm), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1f).heightIn(min = 40.dp).background(LC.colors.surface, RoundedCornerShape(20.dp)).padding(horizontal = Spacing.lg, vertical = 10.dp)) {
                if (text.isEmpty()) Text(stringResource(R.string.message_hint), color = LC.colors.textSecondary, style = T.bodyLarge)
                BasicTextField(text, { text = it.take(8000) }, maxLines = 6, cursorBrush = SolidColor(LC.accent),
                    textStyle = T.bodyLarge.copy(color = LC.colors.textPrimary), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.width(Spacing.sm))
            val enabled = text.isNotBlank()
            Box(Modifier.size(40.dp).background(if (enabled) LC.accent else LC.colors.surfaceRaised, CircleShape)
                .clickable(enabled = enabled) { val t = text.trim(); text = ""; scope.launch { m.sendText(peer, t) } }, Alignment.Center) {
                Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.send), tint = if (enabled) Color.White else LC.colors.textTertiary) }
        }
    }
}

@Composable
private fun Bubble(msg: LocalMessage, isLastOut: Boolean, onRetry: () -> Unit) {
    val out = msg.outgoing
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (out) Alignment.End else Alignment.Start) {
        Box(Modifier.widthIn(max = 300.dp).background(if (out) LC.accent else LC.colors.bubbleIncoming, RoundedCornerShape(Radius.bubble)).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Column {
                Text(if (msg.undecryptable) stringResource(R.string.undecryptable) else msg.body, color = if (out) Color.White else LC.colors.textPrimary, style = T.bodyLarge)
                Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(msg.ts)), Modifier.align(Alignment.End),
                    color = if (out) Color.White.copy(alpha = 0.7f) else LC.colors.textSecondary, style = T.labelSmall)
            }
        }
        if (out && (isLastOut || msg.status == MsgStatus.FAILED)) {
            // Status text reflects what the SERVER reported (delivered_at / read_at); nothing here is inferred or faked.
            val rel = { t: Long -> DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() }
            val label = when (msg.status) {
                MsgStatus.SENDING -> stringResource(R.string.status_sending)
                MsgStatus.SENT, MsgStatus.RECEIVED -> stringResource(R.string.status_sent)
                MsgStatus.DELIVERED -> stringResource(R.string.status_delivered, msg.deliveredAt?.let(rel) ?: "")
                MsgStatus.READ -> stringResource(R.string.status_read, msg.readAt?.let(rel) ?: "")
                MsgStatus.FAILED -> stringResource(R.string.status_failed)
            }
            Text(label, Modifier.padding(top = 2.dp, end = 4.dp).then(if (msg.status == MsgStatus.FAILED) Modifier.clickable(onClick = onRetry) else Modifier),
                color = if (msg.status == MsgStatus.FAILED) LC.colors.destructive else LC.colors.textSecondary, style = T.labelSmall)
        }
    }
}
