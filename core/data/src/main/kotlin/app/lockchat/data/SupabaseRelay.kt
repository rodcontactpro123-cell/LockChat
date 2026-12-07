package app.lockchat.data

import app.lockchat.crypto.RemoteBundle
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.util.Base64

@Serializable private data class NewMessage(
    @SerialName("sender_id") val senderId: String, @SerialName("recipient_id") val recipientId: String,
    @SerialName("client_msg_id") val clientMsgId: String, @SerialName("envelope_type") val envelopeType: Int, val ciphertext: String,
)
@Serializable private data class ProfileRow(val id: String, val username: String, @SerialName("display_name") val displayName: String = "")

data class Member(val id: String, val name: String)

class SupabaseRelay(private val client: SupabaseClient, private val myId: String) : RelayApi {
    private val cols = "id,sender_id,recipient_id,client_msg_id,envelope_type,ciphertext,created_at,delivered_at,read_at"
    private val colsNoCipher = "id,sender_id,recipient_id,client_msg_id,created_at,delivered_at,read_at"

    override suspend fun fetchPending(limit: Int): List<MessageRow> = call {
        client.from("messages").select(io.github.jan.supabase.postgrest.query.Columns.raw(cols)) {
            filter { eq("recipient_id", myId); exact("delivered_at", null) }       // RLS also guarantees "mine"
            order("created_at", Order.ASCENDING); order("id", Order.ASCENDING); limit(limit.toLong())
        }.decodeList<MessageRow>()
    }

    override suspend fun ack(serverId: String, read: Boolean) = call {
        val now = java.time.Instant.now().toString()      // value is ignored: the server stamps its own clock (trigger)
        client.from("messages").update(buildJsonObject { if (read) put("read_at", now) else put("delivered_at", now) }) { filter { eq("id", serverId) } }
        Unit
    }

    override suspend fun send(peer: String, clientMsgId: String, envelopeType: Int, ciphertext: ByteArray): MessageRow = call {
        try {
            client.from("messages").insert(NewMessage(myId, peer, clientMsgId, envelopeType, ciphertext.toPgHex())) {
                select(io.github.jan.supabase.postgrest.query.Columns.raw(cols))
            }.decodeSingle<MessageRow>()
        } catch (e: Exception) {
            if (e.message?.contains("23505") == true || e.message?.contains("duplicate", true) == true) {   // already inserted by an earlier attempt
                client.from("messages").select(io.github.jan.supabase.postgrest.query.Columns.raw(cols)) {
                    filter { eq("sender_id", myId); eq("client_msg_id", clientMsgId) }
                }.decodeSingle<MessageRow>()
            } else throw e
        }
    }

    override suspend fun fetchOutgoing(): List<MessageRow> = call {
        client.from("messages").select(io.github.jan.supabase.postgrest.query.Columns.raw(colsNoCipher)) {
            filter { eq("sender_id", myId) }; order("created_at", Order.DESCENDING); limit(500)
        }.decodeList<MessageRow>()
    }

    override suspend fun fetchBundle(peer: String): RemoteBundle = call {
        val o = Json.parseToJsonElement(client.postgrest.rpc("fetch_prekey_bundle", buildJsonObject { put("p_target", peer) }).data).jsonObject
        fun s(k: String) = o[k]!!.jsonPrimitive.content
        fun i(k: String) = o[k]!!.jsonPrimitive.int
        fun d(k: String) = Base64.getDecoder().decode(s(k))
        val hasEc = o["prekey"].let { it != null && it !is JsonNull }
        RemoteBundle(i("registration_id"), i("device_id"), d("identity_key"), i("signed_prekey_id"), d("signed_prekey"), d("signed_prekey_signature"),
            if (hasEc) i("prekey_id") else null, if (hasEc) d("prekey") else null, i("kyber_prekey_id"), d("kyber_prekey"), d("kyber_prekey_signature"))
    }

    override suspend fun profiles(ids: List<String>): Map<String, String> = call {
        val arr = JsonArray(ids.map { JsonPrimitive(it) })
        Json { ignoreUnknownKeys = true }.decodeFromString<List<ProfileRow>>(
            client.postgrest.rpc("get_members", buildJsonObject { put("p_ids", arr) }).data
        ).associate { it.id to it.displayName.ifBlank { it.username } }
    }

    suspend fun search(query: String): List<Member> = call {
        Json { ignoreUnknownKeys = true }.decodeFromString<List<ProfileRow>>(
            client.postgrest.rpc("search_members", buildJsonObject { put("p_query", query) }).data
        ).map { Member(it.id, it.displayName.ifBlank { it.username }) }
    }

    /** Maps transport/server errors to retryable (network, 5xx, rate limit) vs permanent (forbidden, no keys). */
    private suspend fun <T> call(block: suspend () -> T): T = try { block() } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        val m = e.message ?: ""
        when {
            m.contains("no_keys") -> throw RelayException("no_keys", false, "This person hasn’t finished setting up encryption yet.")
            m.contains("forbidden") || m.contains("42501") || m.contains("row-level security", true) -> throw RelayException("forbidden", false, "Not allowed.")
            else -> throw RelayException("transient", true, m)
        }
    }
}
