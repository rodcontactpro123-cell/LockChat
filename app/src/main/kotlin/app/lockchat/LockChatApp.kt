package app.lockchat

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import app.lockchat.crypto.EncryptedKv
import app.lockchat.crypto.PersistentSignalStore
import app.lockchat.crypto.SignalCryptoEngine
import app.lockchat.data.AuthRepository
import app.lockchat.data.CryptoBootstrap
import app.lockchat.data.SecureMessenger
import app.lockchat.data.createBackend
import app.lockchat.ui.theme.AppearanceStore
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

/** Manual DI (kept trivial on purpose; swap for Hilt when it earns its keep). */
class LockChatApp : Application() {
    val backend by lazy { createBackend(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY) }
    val auth by lazy { AuthRepository(backend, BuildConfig.EMAIL_DOMAIN) }
    val appearance by lazy { AppearanceStore(this) }
    /** One database: Signal state AND message history (so decrypt + save are one transaction). */
    val kv by lazy { EncryptedKv(this) }
    val crypto by lazy { SignalCryptoEngine(PersistentSignalStore(kv)) }
    val bootstrap by lazy { CryptoBootstrap(backend, crypto, kv) }
    fun createMessenger(userId: String) = SecureMessenger(backend, crypto, kv, userId)

    /** "Look at the server again" signals: network regained, app foregrounded. */
    val syncTriggers = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override fun onCreate() {
        super.onCreate()
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { syncTriggers.tryEmit(Unit) }
        })
    }
}
