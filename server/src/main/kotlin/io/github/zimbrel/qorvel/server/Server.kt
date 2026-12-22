package io.github.zimbrel.qorvel.server

import io.github.zimbrel.qorvel.server.sync.SyncService
import io.github.zimbrel.qorvel.server.sync.syncRoutes
import io.ktor.http.HttpHeaders
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.request.httpMethod
import io.ktor.server.routing.routing
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/** A mailbox identifier names a pairing in progress: it never reaches a log. */
private val MAILBOX_PATH = Regex("(/pairing/)[^/?]+")

/**
 * The server with [modules] switched on. Only the routes of those modules answer; any other path is a 404.
 * Every response, a 404 included, carries the security headers and the `Date` header.
 * The sync module needs its [sync] service.
 */
fun Application.qorvelServer(
    modules: Set<ServerModule>,
    callLogger: Logger = LoggerFactory.getLogger("qorvel.http"),
    sync: SyncService? = null,
) {
    require(ServerModule.Sync !in modules || sync != null) { "The sync module needs its service" }
    install(DefaultHeaders) { header(HttpHeaders.Server, "qorvel") }
    install(SecurityHeaders)
    install(CallLogging) {
        logger = callLogger
        // Method, path and status only: never a header, a query string or a body.
        format { call ->
            val path = call.request.local.uri.substringBefore('?').replace(MAILBOX_PATH, "$1{mailbox}")
            "${call.request.httpMethod.value} $path ${call.response.status()?.value}"
        }
    }
    routing {
        if (ServerModule.Web in modules) webRoutes()
        if (ServerModule.Sync in modules && sync != null) syncRoutes(sync)
    }
}
