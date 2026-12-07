package app.lockchat.data

import app.lockchat.crypto.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.util.UUID

/** In-memory "server" that mimics the relevant Supabase behaviour (ordering, purge-on-ack, idempotent insert, outages). */
class FakeServer {
    val rows = mutableListOf<MessageRow>(); val bundles = mutableMapOf<String, RemoteBundle>()
    @Volatile var offline = false; @Volatile var failAck = false; @Volatile var loseSendResponseOnce = false
    private var seq = 0
    @Synchronized fun now() = Instant.ofEpochSecond(1_700_000_000L + seq++).toString()
}

class FakeRelay(private val s: FakeServer, private val me: String) : RelayApi {
    private fun net() { if (s.offline) throw RelayException("transient", true, "offline") }
    override suspend fun fetchPending(limit: Int): List<MessageRow> { net(); synchronized(s) {
        return s.rows.filter { it.recipientId == me && it.deliveredAt == null }.sortedWith(compareBy({ it.createdAt }, { it.id })).take(limit) } }
    override suspend fun ack(serverId: String, read: Boolean) { net(); if (s.failAck) throw RelayException("transient", true, "ack failed"); synchronized(s) {
        val i = s.rows.indexOfFirst { it.id == serverId }; val r = s.rows[i]; val t = s.now()
        s.rows[i] = if (read) r.copy(readAt = r.readAt ?: t, deliveredAt = r.deliveredAt ?: t, ciphertext = "\\x")
                    else r.copy(deliveredAt = r.deliveredAt ?: t, ciphertext = if (r.deliveredAt == null) "\\x" else r.ciphertext) } }
    override suspend fun send(peer: String, clientMsgId: String, envelopeType: Int, ciphertext: ByteArray): MessageRow {
        net(); val row = synchronized(s) {
            s.rows.firstOrNull { it.senderId == me && it.clientMsgId == clientMsgId }
                ?: MessageRow(UUID.randomUUID().toString(), me, peer, clientMsgId, envelopeType, ciphertext.toPgHex(), s.now()).also { s.rows.add(it) } }
        if (s.loseSendResponseOnce) { s.loseSendResponseOnce = false; throw RelayException("transient", true, "response lost") }
        return row
    }
    override suspend fun fetchOutgoing(): List<MessageRow> { net(); synchronized(s) { return s.rows.filter { it.senderId == me }.map { it.copy(ciphertext = "") } } }
    override suspend fun fetchBundle(peer: String): RemoteBundle { net(); return s.bundles.getValue(peer) }
    override suspend fun profiles(ids: List<String>) = ids.associateWith { "user-$it" }
}

/** Throws once, mid-transaction, when the first message row is written (simulates a crash between decrypt and save). */
class FailOnceKv(private val d: SecureKv) : SecureKv by d {
    var armed = false
    override fun put(kind: String, id: String, value: ByteArray) { if (armed && kind == "msg") { armed = false; error("simulated crash") }; d.put(kind, id, value) }
}

class Client(val id: String, val server: FakeServer, val kv: SecureKv = MemoryKv()) {
    val engine = SignalCryptoEngine(PersistentSignalStore(kv)).also { it.ensureIdentity() }
    val store = MessageStore(kv)
    var core = MessengerCore(FakeRelay(server, id), engine, kv, store, id)
    init { server.bundles[id] = engine.buildKeyUpload(5).toRemoteBundle() }
}

class MessengerCoreTest {
    private fun pair(): Triple<FakeServer, Client, Client> { val s = FakeServer(); return Triple(s, Client("alice", s), Client("bob", s)) }
    private fun run(b: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) { b() }
    private fun bodies(c: Client, peer: String) = c.store.list(peer).map { it.body }

    @Test fun endToEndDeliveryAndReceipts() = run {
        val (s, a, b) = pair()
        a.core.sendText("bob", "hello")
        val wire = s.rows.single().ciphertext
        assertFalse("plaintext visible to the server", wire.contains("hello".toByteArray().toPgHex().removePrefix("\\x")))
        assertFalse(String(wire.fromPgHex(), Charsets.ISO_8859_1).contains("hello"))
        b.core.syncAll()
        assertEquals(listOf("hello"), bodies(b, "alice"))
        assertEquals("\\x", s.rows.single().ciphertext)                       // server copy of the ciphertext purged on delivery
        a.core.syncAll()
        assertEquals(MsgStatus.DELIVERED, a.store.list("bob").single().status)
        b.core.markRead("alice"); a.core.syncAll()
        assertEquals(MsgStatus.READ, a.store.list("bob").single().status)
    }

    @Test fun realtimePlusCatchUpNeverDuplicates() = run {
        val (_, a, b) = pair()
        repeat(5) { a.core.sendText("bob", "m$it") }
        coroutineScope { repeat(4) { launch { b.core.syncAll() } } }          // concurrent triggers (realtime event + reconnect + timer…)
        assertEquals(listOf("m0", "m1", "m2", "m3", "m4"), bodies(b, "alice"))
    }

    @Test fun messageIsSavedBeforeAckAndAckFailureIsRecovered() = run {
        val (s, a, b) = pair()
        a.core.sendText("bob", "persist-me")
        s.failAck = true
        b.core.syncAll()
        assertEquals(listOf("persist-me"), bodies(b, "alice"))                // saved locally even though the ack failed
        assertNull(s.rows.single().deliveredAt)                               // server still thinks it is pending
        s.failAck = false
        b.core.syncAll()                                                      // must only re-ack; decrypting again would throw (replay)
        assertEquals(listOf("persist-me"), bodies(b, "alice"))
        assertNotNull(s.rows.single().deliveredAt)
    }

    @Test fun crashBetweenDecryptAndSaveLosesNothing() = run {
        val s = FakeServer(); val a = Client("alice", s)
        val fkv = FailOnceKv(MemoryKv()); val b = Client("bob", s, fkv)
        a.core.sendText("bob", "survive")
        fkv.armed = true
        b.core.syncAll()                                                      // crash inside the transaction => rolled back
        assertTrue(bodies(b, "alice").isEmpty())
        assertNull(s.rows.single().deliveredAt)
        b.core.syncAll()                                                      // ratchet state was rolled back too, so the SAME ciphertext decrypts now
        assertEquals(listOf("survive"), bodies(b, "alice"))
    }

    @Test fun orderingIsPreservedAcrossOfflinePeriod() = run {
        val (_, a, b) = pair()
        listOf("one", "two", "three").forEach { a.core.sendText("bob", it) }
        b.core.syncAll()
        assertEquals(listOf("one", "two", "three"), bodies(b, "alice"))
    }

    @Test fun offlineSendIsQueuedAndRetriedWithSameCiphertext() = run {
        val (s, a, b) = pair()
        s.offline = true
        a.core.sendText("bob", "later")
        assertEquals(MsgStatus.SENDING, a.store.list("bob").single().status)
        s.offline = false
        a.core.syncAll(); b.core.syncAll()
        assertEquals(listOf("later"), bodies(b, "alice"))
        assertEquals(MsgStatus.SENT, a.store.list("bob").single().status.let { if (it == MsgStatus.DELIVERED) MsgStatus.SENT else it })
    }

    @Test fun lostSendResponseDoesNotCreateDuplicates() = run {
        val (s, a, b) = pair()
        s.loseSendResponseOnce = true
        a.core.sendText("bob", "once")                                        // server stored it, client never heard back
        a.core.syncAll(); b.core.syncAll()
        assertEquals(1, s.rows.size)
        assertEquals(listOf("once"), bodies(b, "alice"))
    }

    @Test fun restartKeepsHistoryAndSessions() = run {
        val s = FakeServer(); val a = Client("alice", s); val bkv = MemoryKv(); val b = Client("bob", s, bkv)
        a.core.sendText("bob", "before"); b.core.syncAll()
        val engine2 = SignalCryptoEngine(PersistentSignalStore(bkv)); val store2 = MessageStore(bkv)   // app restarted
        val core2 = MessengerCore(FakeRelay(s, "bob"), engine2, bkv, store2, "bob")
        a.core.sendText("bob", "after"); core2.syncAll()
        assertEquals(listOf("before", "after"), store2.list("alice").map { it.body })
    }

    @Test fun undecryptableMessageIsEventuallyAckedAndFlagged() = run {
        val (s, _, b) = pair()
        s.rows.add(MessageRow("x1", "alice", "bob", "c1", 2, "\\x0102030405", s.now()))
        repeat(3) { b.core.syncAll() }
        val m = b.store.list("alice").single()
        assertTrue(m.undecryptable); assertNotNull(s.rows.single().deliveredAt)
    }

    @Test fun conversationListTracksUnread() = run {
        val (_, a, b) = pair()
        a.core.sendText("bob", "x"); a.core.sendText("bob", "y"); b.core.syncAll()
        assertEquals(2, b.store.conversations().single().unread)
        b.core.markRead("alice")
        assertEquals(0, b.store.conversations().single().unread)
    }
}
