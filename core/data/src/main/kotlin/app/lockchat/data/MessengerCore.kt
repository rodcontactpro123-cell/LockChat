package app.lockchat.data

import app.lockchat.crypto.CryptoEngine
import app.lockchat.crypto.Envelope
import app.lockchat.crypto.SecureKv
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Base64
import java.util.UUID

/**
 * Delivery logic, independent of Supabase (so it is unit-testable). Guarantees:
 *  - DECRYPT + LOCAL SAVE commit in one transaction; the server ack happens only AFTER that commit.
 *    Crash before commit => nothing changed, ciphertext still on the server, retried. Crash after commit but before ack =>
 *    next sync sees the message is already stored and only re-acks (it is never decrypted twice).
 *  - Duplicates (realtime + catch-up, redelivery, retries) are dropped by server id and (sender, client id).
 *  - One mutex serialises all sync work, so realtime events and catch-up never race on the ratchet.
 *  - Outgoing ciphertext is stored before sending; retries re-send the SAME ciphertext (idempotent server insert).
 */
class MessengerCore(
    private val api: RelayApi, private val crypto: CryptoEngine, private val kv: SecureKv,
    val store: MessageStore, private val myId: String, private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    /** Full reconciliation. Safe to call as often as you like (app start, reconnect, network change, push wake-up, timer). */
    suspend fun syncAll() = mutex.withLock {
        val errors = mutableListOf<String>()
        suspend fun step(name: String, f: suspend () -> Unit) = try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { errors += "$name: ${e.message}" }
        step("outbox") { flushOutbox() }
        step("inbox") { pullInbox() }
        step("receipts") { pullReceipts() }
        step("readacks") { flushReadAcks() }
        runCatching { store.pruneSeen(clock() - 96L * 3600_000) }
        _lastError.value = errors.firstOrNull()
    }

    // ---------------- receiving ----------------
    private suspend fun pullInbox() {
        while (true) {
            val rows = api.fetchPending(100)
            if (rows.isEmpty()) return
            var handled = 0
            for (r in rows.sortedWith(compareBy({ parseTs(it.createdAt) }, { it.id }))) { if (processIncoming(r)) handled++ }
            if (handled == 0 || rows.size < 100) return
        }
    }

    /** @return true if the row is now safely stored and acknowledged. */
    private suspend fun processIncoming(r: MessageRow): Boolean {
        val ts = parseTs(r.createdAt)
        if (!store.isProcessed(r.id)) {
            try {
                kv.atomically {
                    val plain = crypto.decrypt(r.senderId, Envelope(r.envelopeType, r.ciphertext.fromPgHex()))
                    store.recordIncoming(r.id, r.senderId, r.clientMsgId, String(plain), ts)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (store.bumpFailure(r.id) < 3) return false          // transient? try again next sync
                kv.atomically { store.recordIncoming(r.id, r.senderId, r.clientMsgId, "", ts, undecryptable = true) }   // give up, keep a visible marker
            }
        }
        api.ack(r.id, read = false)   // only after the local commit above
        return true
    }

    // ---------------- sending ----------------
    suspend fun sendText(peer: String, text: String): String {
        val cid = UUID.randomUUID().toString()
        store.addOutgoing(peer, cid, text, clock())            // visible immediately as "sending"
        mutex.withLock { try { transmit(peer, cid, text) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; handleSendError(peer, cid, e) } }
        return cid
    }

    suspend fun retry(peer: String, cid: String) {
        store.markSending(peer, cid)
        mutex.withLock { val m = store.getByClientId(peer, cid) ?: return; try { transmit(peer, cid, m.body) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; handleSendError(peer, cid, e) } }
    }

    private fun handleSendError(peer: String, cid: String, e: Exception) {
        if (e is RelayException && !e.retryable) store.markFailed(peer, cid)   // e.g. forbidden / no keys: user must act
        _lastError.value = e.message                                             // retryable: stays "sending", flushed on reconnect
    }

    private suspend fun transmit(peer: String, cid: String, text: String) {
        var item = store.getOutbox(cid)
        if (item == null) {
            val bundle = if (!crypto.hasSession(peer)) api.fetchBundle(peer) else null        // network first, outside the transaction
            item = kv.atomically {
                if (!crypto.hasSession(peer)) crypto.startSession(peer, bundle ?: throw RelayException("no_session", true))
                val env = crypto.encrypt(peer, text.toByteArray())
                OutboxItem(peer, cid, env.type, Base64.getEncoder().encodeToString(env.bytes)).also { store.putOutbox(it) }
            }
        }
        val row = api.send(peer, cid, item.envType, Base64.getDecoder().decode(item.ciphertextB64))
        store.markSent(peer, cid, row.id, parseTs(row.createdAt))
    }

    private suspend fun flushOutbox() {
        for (m in store.pendingSends()) {
            try { transmit(m.peerId, m.clientMsgId, m.body) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                handleSendError(m.peerId, m.clientMsgId, e); if (e !is RelayException || e.retryable) throw e   // network down: stop, retry later
            }
        }
    }

    // ---------------- receipts ----------------
    private suspend fun pullReceipts() {
        for (r in api.fetchOutgoing()) {
            store.applyReceipt(r.recipientId, r.clientMsgId, r.id, parseTs(r.createdAt), r.deliveredAt?.let(::parseTs), r.readAt?.let(::parseTs))
        }
    }

    /** Called when the user views a conversation. Server read-receipts are retried until they succeed. */
    suspend fun markRead(peer: String) {
        store.markConversationRead(peer)
        mutex.withLock { try { flushReadAcks() } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; _lastError.value = e.message } }
    }
    private suspend fun flushReadAcks() { for (id in store.pendingReadAcks()) { api.ack(id, read = true); store.readAckDone(id) } }

    suspend fun resolvePeers(ids: List<String>) {
        val missing = ids.filter { store.peerName(it) == null }.distinct()
        if (missing.isEmpty()) return
        api.profiles(missing).forEach { (id, name) -> store.putPeerName(id, name) }
    }
}
