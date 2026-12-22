package io.github.zimbrel.qorvel.server

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.calllogging.processingTimeMillis
import io.ktor.server.request.httpMethod
import io.ktor.server.request.uri
import io.ktor.server.routing.routing
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * The server with [modules] switched on. Only the routes of those modules answer; any other path is a 404.
 * Every response, a 404 included, carries the security headers.
 */
fun Application.qorvelServer(
    modules: Set<ServerModule>,
    callLogger: Logger = LoggerFactory.getLogger("qorvel.http"),
) {
    install(SecurityHeaders)
    install(CallLogging) {
        logger = callLogger
        // Method, path and status only: never a header, a query string or a body.
        format { call -> "${call.request.httpMethod.value} ${call.request.uri.substringBefore('?')} ${call.response.status()?.value}" }
    }
    routing {
        if (ServerModule.Web in modules) webRoutes()
    }
}
