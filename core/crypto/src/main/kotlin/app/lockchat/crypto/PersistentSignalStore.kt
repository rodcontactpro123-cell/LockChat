package app.lockchat.crypto

import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.groups.state.SenderKeyRecord
import org.signal.libsignal.protocol.state.IdentityKeyStore
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SessionRecord
import org.signal.libsignal.protocol.state.SignalProtocolStore
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.util.UUID

/**
 * Durable libsignal store. All state (identity private key, sessions, prekeys) lives in [EncryptedKv],
 * i.e. sealed by a non-exportable Android Keystore key. Private keys are never sent anywhere.
 *
 * NOTE: written against libsignal's Java API from memory and NOT compiled in the authoring sandbox.
 * The interface signatures below are the likeliest to need small adjustments (see docs/ARCHITECTURE.md §9).
 */
class PersistentSignalStore(private val kv: SecureKv) : SignalProtocolStore {

    // ---- identity ----
    fun hasIdentity() = kv.get("identity", "self") != null
    fun initIdentity(pair: IdentityKeyPair, registrationId: Int) {
        kv.put("identity", "self", pair.serialize())
        kv.put("identity", "regid", registrationId.toString().toByteArray())
    }
    override fun getIdentityKeyPair(): IdentityKeyPair = IdentityKeyPair(kv.get("identity", "self")!!)
    override fun getLocalRegistrationId(): Int = String(kv.get("identity", "regid")!!).toInt()

    override fun saveIdentity(address: SignalProtocolAddress, key: IdentityKey): IdentityKeyStore.IdentityChange {
        val old = kv.get("trusted", address.toString())
        kv.put("trusted", address.toString(), key.serialize())
        return if (old == null || old.contentEquals(key.serialize())) IdentityKeyStore.IdentityChange.NEW_OR_UNCHANGED
        else IdentityKeyStore.IdentityChange.REPLACED_EXISTING
    }
    /** Trust-on-first-use. A changed key is rejected here; the UI must surface a safety-number change. */
    override fun isTrustedIdentity(address: SignalProtocolAddress, key: IdentityKey, direction: IdentityKeyStore.Direction): Boolean {
        val known = kv.get("trusted", address.toString()) ?: return true
        return known.contentEquals(key.serialize())
    }
    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? =
        kv.get("trusted", address.toString())?.let { IdentityKey(it, 0) }

    // ---- one-time EC prekeys ----
    override fun loadPreKey(id: Int): PreKeyRecord =
        kv.get("prekey", "$id")?.let { PreKeyRecord(it) } ?: throw InvalidKeyIdException("no prekey $id")
    override fun storePreKey(id: Int, record: PreKeyRecord) = kv.put("prekey", "$id", record.serialize())
    override fun containsPreKey(id: Int) = kv.get("prekey", "$id") != null
    override fun removePreKey(id: Int) = kv.delete("prekey", "$id")

    // ---- signed prekeys ----
    override fun loadSignedPreKey(id: Int): SignedPreKeyRecord =
        kv.get("spk", "$id")?.let { SignedPreKeyRecord(it) } ?: throw InvalidKeyIdException("no signed prekey $id")
    override fun loadSignedPreKeys(): MutableList<SignedPreKeyRecord> =
        kv.ids("spk").mapNotNull { id -> kv.get("spk", id)?.let { SignedPreKeyRecord(it) } }.toMutableList()
    override fun storeSignedPreKey(id: Int, record: SignedPreKeyRecord) = kv.put("spk", "$id", record.serialize())
    override fun containsSignedPreKey(id: Int) = kv.get("spk", "$id") != null
    override fun removeSignedPreKey(id: Int) = kv.delete("spk", "$id")

    // ---- Kyber (post-quantum) prekeys ----
    override fun loadKyberPreKey(id: Int): KyberPreKeyRecord =
        kv.get("kpk", "$id")?.let { KyberPreKeyRecord(it) } ?: throw InvalidKeyIdException("no kyber prekey $id")
    override fun loadKyberPreKeys(): MutableList<KyberPreKeyRecord> =
        kv.ids("kpk").mapNotNull { id -> kv.get("kpk", id)?.let { KyberPreKeyRecord(it) } }.toMutableList()
    override fun storeKyberPreKey(id: Int, record: KyberPreKeyRecord) = kv.put("kpk", "$id", record.serialize())
    override fun containsKyberPreKey(id: Int) = kv.get("kpk", "$id") != null
    /** One-time Kyber keys are deleted on use; the last-resort key (id stored under "kpk_last") is kept. */
    override fun markKyberPreKeyUsed(kyberPreKeyId: Int, signedPreKeyId: Int, baseKey: ECPublicKey) {
        if (kv.get("meta", "kpk_last")?.let { String(it).toInt() } != kyberPreKeyId) kv.delete("kpk", "$kyberPreKeyId")
    }
    fun setLastResortKyberId(id: Int) = kv.put("meta", "kpk_last", id.toString().toByteArray())

    // ---- sessions ----
    override fun loadSession(a: SignalProtocolAddress): SessionRecord =
        kv.get("session", a.toString())?.let { SessionRecord(it) } ?: SessionRecord()
    override fun loadExistingSessions(addresses: MutableList<SignalProtocolAddress>): MutableList<SessionRecord> =
        addresses.map { a -> kv.get("session", a.toString())?.let { SessionRecord(it) }
            ?: throw org.signal.libsignal.protocol.NoSessionException("no session for $a") }.toMutableList()
    override fun getSubDeviceSessions(name: String): MutableList<Int> =
        kv.ids("session", "$name:").map { it.substringAfter(':').toInt() }.filter { it != 1 }.toMutableList()
    override fun storeSession(a: SignalProtocolAddress, record: SessionRecord) = kv.put("session", a.toString(), record.serialize())
    override fun containsSession(a: SignalProtocolAddress) =
        kv.get("session", a.toString())?.let { SessionRecord(it).hasSenderChain() } ?: false
    override fun deleteSession(a: SignalProtocolAddress) = kv.delete("session", a.toString())
    override fun deleteAllSessions(name: String) { kv.ids("session", "$name:").forEach { kv.delete("session", it) } }

    // ---- sender keys (groups; unused until group chats land) ----
    override fun storeSenderKey(sender: SignalProtocolAddress, distributionId: UUID, record: SenderKeyRecord) =
        kv.put("senderkey", "$sender|$distributionId", record.serialize())
    override fun loadSenderKey(sender: SignalProtocolAddress, distributionId: UUID): SenderKeyRecord? =
        kv.get("senderkey", "$sender|$distributionId")?.let { SenderKeyRecord(it) }
}
