package app.lockchat.data

import app.lockchat.crypto.CryptoSelfTest
import app.lockchat.crypto.SecureKv
import app.lockchat.crypto.SignalCryptoEngine
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable private data class IdentityRow(
    @SerialName("identity_key") val identityKey: String, @SerialName("signed_prekey_id") val signedPreKeyId: Int,
    @SerialName("kyber_prekey_id") val kyberPreKeyId: Int,
)
@Serializable private data class IdOnly(val id: Long)

/**
 * Gate between "signed in & approved" and "allowed to message". Messaging stays disabled until every step passes:
 *  1 LIBRARY    native libsignal loads and a full session round-trips on this device (throw-away keys, no network)
 *  2 LOCAL      the Keystore-sealed store opens; this device belongs to this account (otherwise wiped first)
 *  3 PUBLISH    our PUBLIC keys are on the server and byte-identical to the local identity (registration verified by reading it back)
 *  4 PREKEYS    enough one-time prekeys are available for new contacts
 * Only public keys are ever uploaded (see KeyUpload); private keys exist solely in the Keystore-sealed local store.
 */
class CryptoBootstrap(private val client: SupabaseClient, private val engine: SignalCryptoEngine, private val kv: SecureKv) {
    enum class Stage { LIBRARY, LOCAL, PUBLISH, PREKEYS }
    sealed interface Result {
        data object Ready : Result
        data class Failed(val stage: Stage, val detail: String, val canResetLocalKeys: Boolean) : Result
    }

    suspend fun run(userId: String): Result {
        CryptoSelfTest.run().onFailure { return Result.Failed(Stage.LIBRARY, it.message ?: it.javaClass.simpleName, false) }
        try {
            val owner = kv.get("meta", "owner")?.let { String(it) }
            if (owner != null && owner != userId) kv.clear()                       // never mix two accounts' keys or history
            kv.put("meta", "owner", userId.toByteArray())
            engine.ensureIdentity()
        } catch (e: Exception) { return Result.Failed(Stage.LOCAL, e.message ?: e.javaClass.simpleName, canResetLocalKeys = true) }

        try {
            if (!serverMatchesLocal(userId)) {
                val up = engine.buildKeyUpload(100)
                client.postgrest.rpc("publish_prekeys", buildJsonObject { put("p_identity", toJson(up.identity)); put("p_one_time", toJson(up.oneTime)) })
                if (!serverMatchesLocal(userId)) return Result.Failed(Stage.PUBLISH, "server key does not match this device after publishing", false)
            }
        } catch (e: Exception) { return Result.Failed(Stage.PUBLISH, e.message ?: "network", false) }

        try {
            val remaining = client.from("one_time_prekeys").select(io.github.jan.supabase.postgrest.query.Columns.list("id")) {
                filter { eq("user_id", userId); eq("kind", "ec") }
            }.decodeList<IdOnly>().size
            if (remaining < 25) client.postgrest.rpc("publish_one_time_prekeys", buildJsonObject { put("p_one_time", toJson(engine.buildOneTimeUpload(100))) })
        } catch (e: Exception) { return Result.Failed(Stage.PREKEYS, e.message ?: "network", false) }
        return Result.Ready
    }

    /** Reads our row back from the server and checks identity + that we still hold the private halves of the published prekeys. */
    private suspend fun serverMatchesLocal(userId: String): Boolean {
        val row = client.from("identity_keys").select { filter { eq("user_id", userId) } }.decodeSingleOrNull<IdentityRow>() ?: return false
        val serverKey = java.util.Base64.getEncoder().encodeToString(row.identityKey.fromPgHex())
        return serverKey == engine.publicIdentityBase64() && engine.hasSignedPreKey(row.signedPreKeyId) && engine.hasKyberPreKey(row.kyberPreKeyId)
    }

    /** User-confirmed recovery when the local store is unreadable. Destroys local keys AND local history on this device. */
    fun resetLocalKeys() = kv.clear()

    private fun toJson(v: Any?): JsonElement = when (v) {
        is Number -> JsonPrimitive(v); is String -> JsonPrimitive(v)
        is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJson(it.value) })
        is List<*> -> JsonArray(v.map(::toJson)); else -> JsonNull
    }
}
