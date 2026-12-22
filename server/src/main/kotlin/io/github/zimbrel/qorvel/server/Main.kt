package io.github.zimbrel.qorvel.server

import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer

private const val DEFAULT_PORT = 8080

/** Starts the server on `QORVEL_PORT` (default 8080) with the modules named by `QORVEL_MODULES`. */
fun main() {
    val modules = ServerModule.parse(System.getenv("QORVEL_MODULES"))
    val port = System.getenv("QORVEL_PORT")?.toIntOrNull() ?: DEFAULT_PORT
    embeddedServer(CIO, port = port, host = "0.0.0.0") { qorvelServer(modules) }.start(wait = true)
}
