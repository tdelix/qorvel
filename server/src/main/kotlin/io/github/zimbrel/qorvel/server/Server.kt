package io.github.zimbrel.qorvel.server

import io.github.zimbrel.qorvel.server.sync.SyncService
import io.github.zimbrel.qorvel.server.sync.syncRoutes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.install
import io.ktor.server.engine.defaultExceptionStatusCode
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.request.httpMethod
import io.ktor.server.response.respond
import io.ktor.server.routing.routing
import io.ktor.util.cio.ChannelIOException
import kotlinx.coroutines.CancellationException
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/** A mailbox identifier names a pairing in progress: it never reaches a log. */
private val MAILBOX_PATH = Regex("(/pairing/)[^/?]+")

/** The path of a request as a log may hold it. */
private fun pathOf(call: ApplicationCall): String = call.request.local.uri.substringBefore('?').replace(MAILBOX_PATH, "$1{mailbox}")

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
            "${call.request.httpMethod.value} ${pathOf(call)} ${call.response.status()?.value}"
        }
    }
    // Inside every other plugin: Ktor would write the whole address of the request with the error.
    intercept(ApplicationCallPipeline.Call) {
        val call = context
        try {
            proceed()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val status = defaultExceptionStatusCode(e) ?: HttpStatusCode.InternalServerError
            if (status == HttpStatusCode.InternalServerError && e !is ChannelIOException) callLogger.error("${call.request.httpMethod.value} ${pathOf(call)} failed", e)
            if (!call.response.isCommitted) call.respond(status)
        }
    }
    routing {
        if (ServerModule.Web in modules) webRoutes()
        if (ServerModule.Sync in modules && sync != null) syncRoutes(sync)
    }
}
