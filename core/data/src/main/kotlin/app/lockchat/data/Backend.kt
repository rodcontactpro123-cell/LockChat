package app.lockchat.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

fun createBackend(url: String, anonKey: String): SupabaseClient = createSupabaseClient(url, anonKey) {
    install(Auth); install(Postgrest); install(Realtime); install(Storage); install(Functions)
}

@Serializable data class MyStatus(
    val status: String, val role: String, val banned: Boolean, val permanent: Boolean,
    @SerialName("banned_until") val bannedUntil: String? = null,
)

enum class InviteStatus { VALID, INVALID, EXPIRED, REVOKED, USED, RATE_LIMITED, ERROR }
sealed interface RegisterResult {
    data class Ok(val active: Boolean) : RegisterResult        // false = waiting for creator approval
    data class Failed(val reason: String) : RegisterResult
}

/** Auth + invitation flow. All validation is server-side (edge function `register`); this class only calls it. */
class AuthRepository(private val client: SupabaseClient, private val emailDomain: String) {
    private val json = Json { ignoreUnknownKeys = true }
    private fun email(username: String) = "${username.lowercase()}@$emailDomain"

    suspend fun verifyInvite(code: String): InviteStatus = runCatching {
        val r = client.functions.invoke("register", buildJsonObject { put("action", "verify"); put("code", code) })
        val o = json.parseToJsonElement(r.bodyAsText()).jsonObject
        o["status"]?.jsonPrimitive?.content?.let { InviteStatus.valueOf(it.uppercase()) } ?: InviteStatus.RATE_LIMITED
    }.getOrDefault(InviteStatus.ERROR)

    suspend fun register(code: String, username: String, password: String, note: String = ""): RegisterResult = runCatching {
        val r = client.functions.invoke("register", buildJsonObject {
            put("action", "register"); put("code", code); put("username", username); put("password", password); put("message", note)
        })
        val o: JsonObject = json.parseToJsonElement(r.bodyAsText()).jsonObject
        o["status"]?.jsonPrimitive?.content?.let { RegisterResult.Ok(it == "active") }
            ?: RegisterResult.Failed(o["error"]?.jsonPrimitive?.content ?: "server_error")
    }.getOrElse { RegisterResult.Failed("network") }

    suspend fun signIn(username: String, password: String) =
        client.auth.signInWith(Email) { this.email = email(username); this.password = password }

    /** Loads any persisted session; true if the user is signed in. */
    suspend fun hasSession(): Boolean { client.auth.awaitInitialization(); return client.auth.currentSessionOrNull() != null }

    /** Server-side truth about this account (pending / active / declined / banned). Null = unreachable or no profile. */
    suspend fun myStatus(): MyStatus? = runCatching {
        json.decodeFromString<MyStatus>(client.postgrest.rpc("my_status").data)
    }.getOrNull()

    suspend fun signOut() = runCatching { client.auth.signOut() }
    fun currentUserId(): String? = client.auth.currentUserOrNull()?.id
}
