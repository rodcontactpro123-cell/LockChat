package app.lockchat.data

import app.lockchat.crypto.SecureKv
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable enum class MsgStatus { SENDING, SENT, DELIVERED, READ, FAILED, RECEIVED }

@Serializable data class LocalMessage(
    val peerId: String, val clientMsgId: String, val outgoing: Boolean, val body: String, val ts: Long, val status: MsgStatus,
    val serverId: String? = null, val undecryptable: Boolean = false,
    val readLocal: Boolean = false, val readAckSent: Boolean = false,
    val deliveredAt: Long? = null, val readAt: Long? = null,
)
@Serializable data class Convo(val peerId: String, val lastBody: String, val lastTs: Long, val unread: Int, val lastOutgoing: Boolean)
@Serializable data class OutboxItem(val peerId: String, val clientMsgId: String, val envType: Int, val ciphertextB64: String)

/**
 * Local, encrypted message history (lives in the same [SecureKv] database as the Signal state so decrypt + store commit together).
 * Dedup keys: server message id ("seen") and (peer, client_msg_id) ("mid"). Sort key: server time, then client id.
 */
class MessageStore(private val kv: SecureKv) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _version = MutableStateFlow(0)
    /** Increments after every change; the UI re-reads on change. */
    val version: StateFlow<Int> = _version
    private fun bump() { _version.update { it + 1 } }

    private fun msgKey(peer: String, ts: Long, cid: String) = "$peer|${ts.toString().padStart(15, '0')}|$cid"
    private fun midKey(peer: String, cid: String) = "$peer|$cid"
    private inline fun <reified T> enc(v: T) = json.encodeToString(v).toByteArray()
    private inline fun <reified T> dec(b: ByteArray?): T? = b?.let { json.decodeFromString<T>(String(it)) }

    private fun load(peer: String, cid: String): Pair<String, LocalMessage>? {
        val key = kv.get("mid", midKey(peer, cid))?.let { String(it) } ?: return null
        val m = dec<LocalMessage>(kv.get("msg", key)) ?: return null
        return key to m
    }
    private fun save(key: String, m: LocalMessage) = kv.put("msg", key, enc(m))

    fun getByClientId(peer: String, cid: String): LocalMessage? = load(peer, cid)?.second
    fun isProcessed(serverId: String) = kv.get("seen", serverId) != null

    private fun touchConvo(peer: String, body: String, ts: Long, outgoing: Boolean, unreadDelta: Int) {
        val old = dec<Convo>(kv.get("convo", peer))
        val newer = old == null || ts >= old.lastTs
        kv.put("convo", peer, enc(Convo(peer, if (newer) body else old!!.lastBody, if (newer) ts else old!!.lastTs,
            ((old?.unread ?: 0) + unreadDelta).coerceAtLeast(0), if (newer) outgoing else old!!.lastOutgoing)))
    }

    /** Returns false if this message was already stored (duplicate delivery / replay). */
    fun recordIncoming(serverId: String, peer: String, cid: String, body: String, ts: Long, undecryptable: Boolean = false): Boolean =
        kv.atomically {
            if (isProcessed(serverId) || kv.get("mid", midKey(peer, cid)) != null) { kv.put("seen", serverId, ts.toString().toByteArray()); return@atomically false }
            val key = msgKey(peer, ts, cid)
            save(key, LocalMessage(peer, cid, false, body, ts, MsgStatus.RECEIVED, serverId, undecryptable))
            kv.put("mid", midKey(peer, cid), key.toByteArray())
            kv.put("seen", serverId, ts.toString().toByteArray())
            kv.delete("fail", serverId)
            touchConvo(peer, if (undecryptable) "" else body, ts, false, +1)
            true
        }.also { bump() }

    fun bumpFailure(serverId: String): Int {
        val n = (kv.get("fail", serverId)?.let { String(it).toInt() } ?: 0) + 1
        kv.put("fail", serverId, n.toString().toByteArray()); return n
    }

    fun addOutgoing(peer: String, cid: String, body: String, ts: Long) {
        kv.atomically {
            if (kv.get("mid", midKey(peer, cid)) != null) return@atomically
            val key = msgKey(peer, ts, cid)
            save(key, LocalMessage(peer, cid, true, body, ts, MsgStatus.SENDING))
            kv.put("mid", midKey(peer, cid), key.toByteArray())
            touchConvo(peer, body, ts, true, 0)
        }; bump()
    }

    private fun rewrite(peer: String, cid: String, serverTs: Long?, f: (LocalMessage) -> LocalMessage) {
        val (key, old) = load(peer, cid) ?: return
        val updated = f(old).let { if (serverTs != null) it.copy(ts = serverTs) else it }
        val newKey = msgKey(peer, updated.ts, cid)
        if (newKey != key) { kv.delete("msg", key); kv.put("mid", midKey(peer, cid), newKey.toByteArray()) }
        save(newKey, updated)
    }

    /** Insert accepted by the server. Never downgrades an already-higher status. */
    fun markSent(peer: String, cid: String, serverId: String, serverTs: Long) {
        kv.atomically { rewrite(peer, cid, serverTs) { it.copy(serverId = serverId, status = if (it.status.ordinal >= MsgStatus.SENT.ordinal && it.status != MsgStatus.FAILED) it.status else MsgStatus.SENT) }; kv.delete("outbox", cid) }; bump()
    }
    fun markFailed(peer: String, cid: String) {
        kv.atomically { rewrite(peer, cid, null) { if (it.status == MsgStatus.SENDING) it.copy(status = MsgStatus.FAILED) else it } }; bump()
    }
    fun markSending(peer: String, cid: String) {
        kv.atomically { rewrite(peer, cid, null) { if (it.status == MsgStatus.FAILED) it.copy(status = MsgStatus.SENDING) else it } }; bump()
    }

    /** Applies server-side delivery/read facts to one of OUR messages. Status only moves forward. */
    fun applyReceipt(peer: String, cid: String, serverId: String, serverTs: Long, deliveredAt: Long?, readAt: Long?) {
        kv.atomically {
            if (load(peer, cid) == null) return@atomically
            rewrite(peer, cid, serverTs) { m ->
                val target = when { readAt != null -> MsgStatus.READ; deliveredAt != null -> MsgStatus.DELIVERED; else -> MsgStatus.SENT }
                m.copy(serverId = serverId, deliveredAt = deliveredAt ?: m.deliveredAt, readAt = readAt ?: m.readAt,
                    status = if (m.status.ordinal >= target.ordinal && m.status != MsgStatus.FAILED && m.status != MsgStatus.SENDING) m.status else target)
            }
            kv.delete("outbox", cid)
        }; bump()
    }

    fun list(peer: String, limit: Int = 300): List<LocalMessage> =
        kv.ids("msg", "$peer|", limit, descending = true).reversed().mapNotNull { dec<LocalMessage>(kv.get("msg", it)) }

    fun conversations(): List<Convo> = kv.ids("convo").mapNotNull { dec<Convo>(kv.get("convo", it)) }.sortedByDescending { it.lastTs }

    /** Marks the conversation read locally and queues server read-receipts (sent by the messenger, retried until they succeed). */
    fun markConversationRead(peer: String) {
        kv.atomically {
            kv.ids("msg", "$peer|").forEach { key ->
                val m = dec<LocalMessage>(kv.get("msg", key)) ?: return@forEach
                if (!m.outgoing && !m.readLocal && m.serverId != null && !m.undecryptable) {
                    save(key, m.copy(readLocal = true)); kv.put("readq", m.serverId, midKey(peer, m.clientMsgId).toByteArray())
                } else if (!m.outgoing && !m.readLocal) save(key, m.copy(readLocal = true))
            }
            dec<Convo>(kv.get("convo", peer))?.let { kv.put("convo", peer, enc(it.copy(unread = 0))) }
        }; bump()
    }
    fun pendingReadAcks(): List<String> = kv.ids("readq")
    fun readAckDone(serverId: String) {
        kv.atomically {
            val ref = kv.get("readq", serverId)?.let { String(it) }
            ref?.split("|", limit = 2)?.let { (p, c) -> rewrite(p, c, null) { it.copy(readAckSent = true) } }
            kv.delete("readq", serverId)
        }
    }

    // ---- outbox: ciphertext prepared for sending, persisted so a retry NEVER re-encrypts (no extra ratchet steps) ----
    fun putOutbox(item: OutboxItem) = kv.put("outbox", item.clientMsgId, enc(item))
    fun getOutbox(cid: String): OutboxItem? = dec(kv.get("outbox", cid))
    fun outboxIds(): List<String> = kv.ids("outbox")
    fun pendingSends(): List<LocalMessage> =
        kv.ids("mid").mapNotNull { k -> dec<LocalMessage>(kv.get("msg", String(kv.get("mid", k) ?: return@mapNotNull null))) }
            .filter { it.outgoing && it.status == MsgStatus.SENDING }.sortedBy { it.ts }

    // ---- peers (display names cache) ----
    fun putPeerName(peer: String, name: String) = kv.put("peer", peer, name.toByteArray())
    fun peerName(peer: String): String? = kv.get("peer", peer)?.let { String(it) }

    /** Drops dedup markers older than the server retention window (+ safety margin); server rows are gone by then. */
    fun pruneSeen(olderThanMs: Long) {
        kv.ids("seen").forEach { id -> val ts = kv.get("seen", id)?.let { String(it).toLongOrNull() } ?: 0L; if (ts < olderThanMs) kv.delete("seen", id) }
    }
}
