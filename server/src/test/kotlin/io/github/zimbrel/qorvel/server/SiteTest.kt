package io.github.zimbrel.qorvel.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The built site, out of the jar of the server; run by the task `siteTest`. */
class SiteTest {
    private val types = mapOf(
        "html" to "text/html", "js" to "text/javascript", "css" to "text/css", "json" to "application/json", "svg" to "image/svg+xml",
        "png" to "image/png", "woff2" to "font/woff2", "wasm" to "application/wasm", "txt" to "text/plain",
    )

    @Test
    fun everyFileOfTheSiteIsServedAsItIs() = runTest {
        val site = File(checkNotNull(System.getProperty("qorvel.site")))
        val files = site.walkTopDown().filter { it.isFile }.toList()
        assertTrue(files.any { it.extension == "wasm" } && files.any { it.name == "sw.js" })
        testApplication {
            application { qorvelServer(setOf(ServerModule.Web)) }
            (files.map { it.relativeTo(site).invariantSeparatorsPath to it } + ("" to site.resolve("index.html"))).forEach { (path, file) ->
                val answer = client.get("/$path")
                assertEquals(path, HttpStatusCode.OK, answer.status)
                assertEquals(path, types[file.extension], answer.headers[HttpHeaders.ContentType]?.substringBefore(';'))
                assertArrayEquals(path, file.readBytes(), answer.bodyAsBytes())
                assertEquals(path, CONTENT_SECURITY_POLICY, answer.headers["Content-Security-Policy"])
            }
        }
    }
}
