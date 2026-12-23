package io.github.zimbrel.qorvel.core.net

import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/**
 * The network this device is on, which Android 17 keeps the apps away from until the user allows it: [isClosed] tells whether it does.
 * A connection to an address there then goes unanswered. Nothing is refused here for all that: only what failed is told apart, should a
 * device let the app through all the same.
 *
 * @param addressesOf the addresses of a host, as the requests find them; may take a while.
 * @param ioContext where they are looked for.
 */
class HomeNetwork(
    private val ioContext: CoroutineContext,
    private val addressesOf: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).asList() },
    private val isClosed: () -> Boolean,
) {
    /** Whether the app is kept away from any address of this network. */
    val isShut: Boolean get() = isClosed()

    /** Whether [host], a name or an address without its port, is there, and the app kept away from it. */
    suspend fun isShutOff(host: String): Boolean = isClosed() && withContext(ioContext) { isThere(host) }

    /** Goes over each request: what a closed network leaves unanswered fails sooner, with a [HomeNetworkClosedException]. */
    val watch: Interceptor = Interceptor { chain ->
        if (isClosed() && isThere(chain.request().url.host)) answerOrTell(chain) else chain.proceed(chain.request())
    }

    private fun answerOrTell(chain: Interceptor.Chain): Response = try {
        val wait = minOf(chain.connectTimeoutMillis().takeIf { it > 0 } ?: MOST_WAITED_MS, MOST_WAITED_MS)
        chain.withConnectTimeout(wait, TimeUnit.MILLISECONDS).proceed(chain.request())
    } catch (e: IOException) {
        // Given up, or allowed meanwhile: another reason.
        throw if (chain.call().isCanceled() || !isClosed()) e else HomeNetworkClosedException()
    }

    private fun isThere(host: String): Boolean {
        val name = host.removeSurrounding("[", "]").trimEnd('.')
        // Announced on this network alone; the lookup itself is kept from the app.
        if (name.endsWith(".local", ignoreCase = true)) return true
        return try {
            addressesOf(name).any { it.isOfHome() }
        } catch (_: UnknownHostException) {
            false
        }
    }

    private companion object {
        /** Far more than a server of the same network takes, less than a stream is given before it is said to stall. */
        const val MOST_WAITED_MS = 4_000
    }
}

/** The private and link-local ranges, and the shared one of the providers' own networks. This device itself is none. */
internal fun InetAddress.isOfHome(): Boolean = when (this) {
    is Inet4Address -> isSiteLocalAddress || isLinkLocalAddress || address.let { it[0] == 100.toByte() && (it[1].toInt() and 0xC0) == 64 }
    is Inet6Address -> isLinkLocalAddress || isSiteLocalAddress || (address[0].toInt() and 0xFE) == 0xFC
    else -> false
}
