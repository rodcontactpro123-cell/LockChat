package app.lockchat.crypto

import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.kem.KEMPublicKey
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SignalMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import org.signal.libsignal.protocol.util.KeyHelper
import java.security.SecureRandom

/** Everything above this interface is crypto-library agnostic; only this file touches libsignal. */
interface CryptoEngine {
    fun ensureIdentity(): Boolean                              // true if newly created
    fun buildKeyUpload(oneTimeCount: Int = 100): KeyUpload     // public material only
    fun hasSession(peerId: String): Boolean
    fun startSession(peerId: String, bundle: RemoteBundle)
    fun encrypt(peerId: String, plaintext: ByteArray): Envelope
    fun decrypt(peerId: String, envelope: Envelope): ByteArray
}

class Envelope(val type: Int, val bytes: ByteArray) {
    companion object { const val SIGNAL = 2; const val PREKEY = 3 }   // == CiphertextMessage.WHISPER_TYPE / PREKEY_TYPE
}

/** Shapes match the JSON accepted by `publish_prekeys` / returned by `fetch_prekey_bundle` (binary = base64). */
data class KeyUpload(val identity: Map<String, Any>, val oneTime: List<Map<String, Any>>)
data class RemoteBundle(
    val registrationId: Int, val deviceId: Int, val identityKey: ByteArray,
    val signedPreKeyId: Int, val signedPreKey: ByteArray, val signedPreKeySignature: ByteArray,
    val preKeyId: Int?, val preKey: ByteArray?,
    val kyberPreKeyId: Int, val kyberPreKey: ByteArray, val kyberPreKeySignature: ByteArray,
)

class SignalCryptoEngine(private val store: PersistentSignalStore) : CryptoEngine {
    private val rng = SecureRandom()
    private fun addr(peerId: String) = SignalProtocolAddress(peerId, 1)
    private fun b64(b: ByteArray) = java.util.Base64.getEncoder().encodeToString(b)

    override fun ensureIdentity(): Boolean {
        if (store.hasIdentity()) return false
        store.initIdentity(IdentityKeyPair.generate(), KeyHelper.generateRegistrationId(false))
        return true
    }

    override fun buildKeyUpload(oneTimeCount: Int): KeyUpload {
        val idPair = store.identityKeyPair
        val now = System.currentTimeMillis()
        val spkId = rng.nextInt(0x7FFFFF) + 1
        val spkPair = ECKeyPair.generate()
        val spkSig = idPair.privateKey.calculateSignature(spkPair.publicKey.serialize())
        store.storeSignedPreKey(spkId, SignedPreKeyRecord(spkId, now, spkPair, spkSig))

        val lastId = rng.nextInt(0x7FFFFF) + 1
        val lastKem = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        val lastSig = idPair.privateKey.calculateSignature(lastKem.publicKey.serialize())
        store.storeKyberPreKey(lastId, KyberPreKeyRecord(lastId, now, lastKem, lastSig))
        store.setLastResortKyberId(lastId)

        val oneTime = buildOneTimeUpload(oneTimeCount)
        val identity = mapOf(
            "registration_id" to store.localRegistrationId, "identity_key" to b64(idPair.publicKey.serialize()),
            "signed_prekey_id" to spkId, "signed_prekey" to b64(spkPair.publicKey.serialize()), "signed_prekey_signature" to b64(spkSig),
            "kyber_prekey_id" to lastId, "kyber_prekey" to b64(lastKem.publicKey.serialize()), "kyber_prekey_signature" to b64(lastSig),
        )
        return KeyUpload(identity, oneTime)
    }

    /** Fresh one-time EC + Kyber prekeys (public halves returned for upload; private halves stay in the local store). */
    fun buildOneTimeUpload(count: Int): List<Map<String, Any>> {
        val idPair = store.identityKeyPair
        val now = System.currentTimeMillis()
        val out = mutableListOf<Map<String, Any>>()
        repeat(count) {
            val ecId = rng.nextInt(0x7FFFFF) + 1
            val ec = ECKeyPair.generate()
            store.storePreKey(ecId, PreKeyRecord(ecId, ec))
            out += mapOf("kind" to "ec", "key_id" to ecId, "public_key" to b64(ec.publicKey.serialize()))
            val kId = rng.nextInt(0x7FFFFF) + 1
            val kem = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
            val ksig = idPair.privateKey.calculateSignature(kem.publicKey.serialize())
            store.storeKyberPreKey(kId, KyberPreKeyRecord(kId, now, kem, ksig))
            out += mapOf("kind" to "kyber", "key_id" to kId, "public_key" to b64(kem.publicKey.serialize()), "signature" to b64(ksig))
        }
        return out
    }

    /** Public identity key (base64) — compared against what the server holds to verify registration. */
    fun publicIdentityBase64(): String = b64(store.identityKeyPair.publicKey.serialize())
    fun hasSignedPreKey(id: Int) = store.containsSignedPreKey(id)
    fun hasKyberPreKey(id: Int) = store.containsKyberPreKey(id)

    override fun hasSession(peerId: String) = store.containsSession(addr(peerId))

    override fun startSession(peerId: String, b: RemoteBundle) {
        val bundle = PreKeyBundle(
            b.registrationId, b.deviceId,
            b.preKeyId ?: -1, b.preKey?.let { ECPublicKey(it) },
            b.signedPreKeyId, ECPublicKey(b.signedPreKey), b.signedPreKeySignature,
            IdentityKey(b.identityKey, 0),
            b.kyberPreKeyId, KEMPublicKey(b.kyberPreKey), b.kyberPreKeySignature,
        )
        SessionBuilder(store, addr(peerId)).process(bundle)
    }

    override fun encrypt(peerId: String, plaintext: ByteArray): Envelope {
        val msg = SessionCipher(store, addr(peerId)).encrypt(plaintext)
        return Envelope(msg.type, msg.serialize())
    }

    override fun decrypt(peerId: String, envelope: Envelope): ByteArray {
        val cipher = SessionCipher(store, addr(peerId))
        return when (envelope.type) {
            CiphertextMessage.PREKEY_TYPE -> cipher.decrypt(PreKeySignalMessage(envelope.bytes))
            CiphertextMessage.WHISPER_TYPE -> cipher.decrypt(SignalMessage(envelope.bytes))
            else -> error("unsupported envelope type ${envelope.type}")
        }
    }
}

/** Turns an upload into the bundle a peer would receive (used by the self-test and unit tests). */
fun KeyUpload.toRemoteBundle(): RemoteBundle {
    fun d(k: String) = java.util.Base64.getDecoder().decode(identity[k] as String)
    val ec = oneTime.firstOrNull { it["kind"] == "ec" }
    val ky = oneTime.firstOrNull { it["kind"] == "kyber" }
    return RemoteBundle(
        identity["registration_id"] as Int, 1, d("identity_key"),
        identity["signed_prekey_id"] as Int, d("signed_prekey"), d("signed_prekey_signature"),
        ec?.get("key_id") as Int?, ec?.let { java.util.Base64.getDecoder().decode(it["public_key"] as String) },
        (ky?.get("key_id") ?: identity["kyber_prekey_id"]) as Int,
        java.util.Base64.getDecoder().decode((ky?.get("public_key") ?: identity["kyber_prekey"]) as String),
        java.util.Base64.getDecoder().decode((ky?.get("signature") ?: identity["kyber_prekey_signature"]) as String),
    )
}

/**
 * Proves, on THIS device, that the native libsignal library loads and that a full session
 * (key agreement + two-way ratchet) works end to end, using throw-away in-memory identities. Nothing touches the network or disk.
 */
object CryptoSelfTest {
    fun run(): Result<Unit> = runCatching {
        val alice = SignalCryptoEngine(PersistentSignalStore(MemoryKv()))
        val bob = SignalCryptoEngine(PersistentSignalStore(MemoryKv()))
        alice.ensureIdentity(); bob.ensureIdentity()
        alice.startSession("bob", bob.buildKeyUpload(1).toRemoteBundle())
        val first = alice.encrypt("bob", "ping".toByteArray())
        check(first.type == Envelope.PREKEY) { "first message must be a pre-key message" }
        check(String(bob.decrypt("alice", first)) == "ping") { "decrypt mismatch (a->b)" }
        val reply = bob.encrypt("alice", "pong".toByteArray())
        check(String(alice.decrypt("bob", reply)) == "pong") { "decrypt mismatch (b->a)" }
    }
}
