package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Emits each time that this device goes on with another network than the last one it was seen on, be it between two collections: the television that is taken elsewhere, the cable in the place
 * of the Wi-Fi. The very first one is no change. The system is asked while this is collected alone, and one that does not want to tell says nothing.
 */
internal fun networkChanges(context: Context): Flow<Unit> {
    val last = AtomicReference<Network?>()
    return callbackFlow {
        val networks = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val former = last.getAndSet(network)
                if (former != null && former != network) trySend(Unit)
            }
        }
        // Some Android 11 refuse it now and then, and every version does to an app that has too many.
        val isHeard = runCatching { networks.registerDefaultNetworkCallback(callback) }.isSuccess
        awaitClose { if (isHeard) networks.unregisterNetworkCallback(callback) }
    }
}
