package app.lockchat.data

import app.lockchat.crypto.CryptoEngine
import app.lockchat.crypto.SecureKv
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect

/**
 * Production wiring: Supabase relay + Realtime. Realtime payloads are NOT trusted as the source of truth; every event
 * (and every re-subscribe, network change, app foreground and a 60 s timer) just triggers [MessengerCore.syncAll], which
 * re-reads the server. So a dropped socket or missed event can delay a message but never lose it.
 * Construct ONLY after encryption initialisation succeeded (see CryptoBootstrap / AuthGate).
 */
class SecureMessenger(private val client: SupabaseClient, crypto: CryptoEngine, kv: SecureKv, private val myId: String) {
    val store = MessageStore(kv)
    private val relay = SupabaseRelay(client, myId)
    val core = MessengerCore(relay, crypto, kv, store, myId)
    val lastError = core.lastError
    suspend fun searchMembers(q: String) = relay.search(q)

    suspend fun sendText(peer: String, text: String) = core.sendText(peer, text)
    suspend fun retry(peer: String, cid: String) = core.retry(peer, cid)
    suspend fun markRead(peer: String) = core.markRead(peer)
    suspend fun resolvePeers(ids: List<String>) = core.resolvePeers(ids)

    /** Runs until cancelled. [externalTriggers] = network regained / app foregrounded / push wake-up. */
    suspend fun run(externalTriggers: Flow<Unit>): Unit = coroutineScope {
        val kick = Channel<Unit>(Channel.CONFLATED)
        launch { for (k in kick) runCatching { core.syncAll() } }
        launch { externalTriggers.collect { kick.trySend(Unit) } }
        launch { while (true) { delay(60_000); kick.trySend(Unit) } }

        val ch = client.realtime.channel("inbox-$myId")
        val inserts = ch.postgresChangeFlow<PostgresAction.Insert>("public") { table = "messages"; filter("recipient_id", FilterOperator.EQ, myId) }
        val updates = ch.postgresChangeFlow<PostgresAction.Update>("public") { table = "messages"; filter("sender_id", FilterOperator.EQ, myId) }
        launch { inserts.collect { kick.trySend(Unit) } }
        launch { updates.collect { kick.trySend(Unit) } }
        launch { ch.status.collect { if (it == RealtimeChannel.Status.SUBSCRIBED) kick.trySend(Unit) } }   // every (re)subscribe => catch up
        ch.subscribe()
        kick.trySend(Unit)
        try { awaitCancellation() } finally { withContext(NonCancellable) { runCatching { ch.unsubscribe(); client.realtime.removeChannel(ch) } } }
    }
}
