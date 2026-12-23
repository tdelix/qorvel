package io.github.zimbrel.qorvel.ui

import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener

/** Leaves in [pool] no connection to a server that [isStreaming] once a request is done with it; the idle ones of the others go with it, those in use do not. */
internal class NoIdleBeside(private val pool: ConnectionPool, private val isStreaming: (host: String) -> Boolean) : EventListener() {
    // Called once the connection is back in the pool, however the request ended.
    override fun connectionReleased(call: Call, connection: Connection) {
        if (!isStreaming(call.request().url.host)) return
        try {
            pool.evictAll()
        } catch (_: RuntimeException) {
            // A socket that did not close: the request has its answer all the same.
        }
    }
}
