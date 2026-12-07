package app.lockchat.crypto

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class CryptoTest {
    private fun engine(kv: SecureKv = MemoryKv()) = SignalCryptoEngine(PersistentSignalStore(kv)).also { it.ensureIdentity() }

    @Test fun selfTestPasses() { CryptoSelfTest.run().getOrThrow() }

    @Test fun uploadContainsNoPrivateKeyMaterial() {
        val store = PersistentSignalStore(MemoryKv()); val e = SignalCryptoEngine(store); e.ensureIdentity()
        val up = e.buildKeyUpload(5)
        val wire = (up.identity.values + up.oneTime.flatMap { it.values }).joinToString("|")
        val priv = store.identityKeyPair.privateKey.serialize()
        assertFalse("identity private key leaked into upload", wire.contains(Base64.getEncoder().encodeToString(priv)))
        assertFalse(wire.contains(String(priv, Charsets.ISO_8859_1)))
        // every uploaded field is one of the documented PUBLIC fields
        val allowed = setOf("registration_id", "identity_key", "signed_prekey_id", "signed_prekey", "signed_prekey_signature",
            "kyber_prekey_id", "kyber_prekey", "kyber_prekey_signature")
        assertEquals(allowed, up.identity.keys)
        up.oneTime.forEach { assertTrue(it.keys.all { k -> k in setOf("kind", "key_id", "public_key", "signature") }) }
    }

    @Test fun sessionSurvivesRestart() {
        val akv = MemoryKv(); val bkv = MemoryKv()
        val a = engine(akv); val b = engine(bkv)
        a.startSession("bob", b.buildKeyUpload(2).toRemoteBundle())
        assertEquals("1", String(b.decrypt("alice", a.encrypt("bob", "1".toByteArray()))))
        // "restart": brand-new engine objects over the same persisted state
        val a2 = SignalCryptoEngine(PersistentSignalStore(akv)); val b2 = SignalCryptoEngine(PersistentSignalStore(bkv))
        assertTrue(a2.hasSession("bob"))
        assertEquals("2", String(b2.decrypt("alice", a2.encrypt("bob", "2".toByteArray()))))
        assertEquals("3", String(a2.decrypt("bob", b2.encrypt("alice", "3".toByteArray()))))
    }

    @Test fun tamperedCiphertextIsRejected() {
        val a = engine(); val b = engine()
        a.startSession("bob", b.buildKeyUpload(1).toRemoteBundle())
        val env = a.encrypt("bob", "secret".toByteArray())
        val bad = env.bytes.copyOf().also { it[it.size - 3] = (it[it.size - 3].toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) { b.decrypt("alice", Envelope(env.type, bad)) }
    }

    @Test fun replayedMessageIsRejectedByTheRatchet() {
        val a = engine(); val b = engine()
        a.startSession("bob", b.buildKeyUpload(1).toRemoteBundle())
        val env = a.encrypt("bob", "once".toByteArray())
        b.decrypt("alice", env)
        assertThrows(Exception::class.java) { b.decrypt("alice", env) }   // why MessengerCore must dedupe BEFORE decrypting
    }

    @Test fun memoryKvRollsBackOnFailure() {
        val kv = MemoryKv(); kv.put("k", "a", byteArrayOf(1))
        runCatching { kv.atomically { kv.put("k", "a", byteArrayOf(9)); kv.put("k", "b", byteArrayOf(2)); error("boom") } }
        assertArrayEquals(byteArrayOf(1), kv.get("k", "a")); assertNull(kv.get("k", "b"))
    }
}
