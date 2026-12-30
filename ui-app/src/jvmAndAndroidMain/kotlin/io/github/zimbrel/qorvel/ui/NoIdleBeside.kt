package io.github.zimbrel.qorvel.ui

import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener

/** Leaves in [pool] no connection to a server that [keepsNone] once a request is done with it; the idle ones of the others go with it, those in use do not. */
internal class NoIdleBeside(private val pool: ConnectionPool, private val keepsNone: (host: String) -> Boolean) : EventListener() {
    // Called once the connection is back in the pool, however the request ended.
    override fun connectionReleased(call: Call, connection: Connection) {
        if (keepsNone(call.request().url.host)) empty()
    }

    /** Closes those that wait for the next request. */
    fun empty() {
        try {
            pool.evictAll()
        } catch (_: RuntimeException) {
            // A socket that did not close: the request has its answer all the same.
        }
    }
}
