package io.github.zimbrel.qorvel.tv.work

import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener

/**
 * Closes the connections of [pool] that a request is done with when [isUnwanted] tells so of its server: a panel may count beside the
 * stream one that waits for the next request. Those in use go on, and those of the other servers are only closed with them.
 */
internal class IdleConnections(private val pool: ConnectionPool, private val isUnwanted: (host: String) -> Boolean) : EventListener() {
    // Told once the connection waits in the pool, whether the request was answered, failed or was cancelled.
    override fun connectionReleased(call: Call, connection: Connection) {
        // A redirect may have led the request to another server than the one it names.
        if (!isUnwanted(call.request().url.host) && !isUnwanted(connection.route().address.url.host)) return
        try {
            pool.evictAll()
        } catch (_: RuntimeException) {
            // The request has its answer all the same.
        }
    }
}
