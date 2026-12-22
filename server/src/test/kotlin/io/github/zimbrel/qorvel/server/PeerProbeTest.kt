package io.github.zimbrel.qorvel.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.server.plugins.origin
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import org.junit.Assert.fail
import org.junit.Test

class PeerProbeTest {
    @Test
    fun probe() = testApplication {
        application { routing { get("/x") { call.respondText("[" + call.request.origin.remoteAddress + "|" + call.request.origin.remoteHost + "]") } } }
        fail(client.get("/x").bodyAsText())
    }
}
