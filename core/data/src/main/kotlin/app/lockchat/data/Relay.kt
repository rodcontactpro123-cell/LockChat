package app.lockchat.data

import app.lockchat.crypto.RemoteBundle
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable data class MessageRow(
    val id: String, @SerialName("sender_id") val senderId: String, @SerialName("recipient_id") val recipientId: String = "",
    @SerialName("client_msg_id") val clientMsgId: String, @SerialName("envelope_type") val envelopeType: Int = 0,
    val ciphertext: String = "", @SerialName("created_at") val createdAt: String,
    @SerialName("delivered_at") val deliveredAt: String? = null, @SerialName("read_at") val readAt: String? = null,
)

class RelayException(val code: String, val retryable: Boolean, message: String? = null) : Exception(message ?: code)

/** Everything the messenger needs from the server. Implemented by Supabase in production and by a fake in unit tests. */
interface RelayApi {
    /** Messages addressed to me that I have not acknowledged yet (oldest first). Ciphertext is hex (`\x…`). */
    suspend fun fetchPending(limit: Int): List<MessageRow>
    suspend fun ack(serverId: String, read: Boolean)
    /** Idempotent on (me, clientMsgId): a duplicate returns the existing row. */
    suspend fun send(peer: String, clientMsgId: String, envelopeType: Int, ciphertext: ByteArray): MessageRow
    /** My own sent rows still on the server (for delivery/read facts). */
    suspend fun fetchOutgoing(): List<MessageRow>
    suspend fun fetchBundle(peer: String): RemoteBundle
    suspend fun profiles(ids: List<String>): Map<String, String>
}

internal fun ByteArray.toPgHex() = "\\x" + joinToString("") { "%02x".format(it) }
internal fun String.fromPgHex(): ByteArray = removePrefix("\\x").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
internal fun parseTs(s: String): Long = java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli()
