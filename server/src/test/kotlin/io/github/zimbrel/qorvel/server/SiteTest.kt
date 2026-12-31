package io.github.zimbrel.qorvel.server

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The built site, out of the jar of the server; run by the task `siteTest`. */
class SiteTest {
    private val types = mapOf(
        "html" to "text/html", "js" to "text/javascript", "css" to "text/css", "json" to "application/json", "svg" to "image/svg+xml",
        "png" to "image/png", "woff2" to "font/woff2", "wasm" to "application/wasm", "txt" to "text/plain",
    )

    /** The name of each encoding in a request, with the end of the name of the copy that has it. */
    private val copyOf = mapOf("br" to "br", "gzip" to "gz")

    @Test
    fun everyFileOfTheSiteIsServedAsItIs() = runTest {
        val site = File(checkNotNull(System.getProperty("qorvel.site")))
        val (copies, files) = site.walkTopDown().filter { it.isFile && it.name != "sources.sha256" }.partition { it.extension in copyOf.values }
        assertTrue(files.any { it.invariantSeparatorsPath.contains("/assets/") })
        assertTrue(files.any { it.extension == "wasm" } && files.any { it.name == "sw.js" })
        assertTrue(copies.any { it.name.endsWith(".js.br") } && copies.any { it.name.endsWith(".js.gz") })
        testApplication {
            application { qorvelServer(setOf(ServerModule.Web)) }
            assertEquals("what the site was built from is nobody's business", HttpStatusCode.NotFound, client.get("/sources.sha256").status)
            (files.map { it.relativeTo(site).invariantSeparatorsPath to it } + ("" to site.resolve("index.html"))).forEach { (path, file) ->
                val answer = client.get("/$path")
                assertEquals(path, HttpStatusCode.OK, answer.status)
                assertEquals(path, types[file.extension], answer.headers[HttpHeaders.ContentType]?.substringBefore(';'))
                assertArrayEquals(path, file.readBytes(), answer.bodyAsBytes())
                assertEquals(path, CONTENT_SECURITY_POLICY, answer.headers["Content-Security-Policy"])
                assertNull(path, answer.headers[HttpHeaders.ContentEncoding])
                assertNull(path, answer.headers[HttpHeaders.LastModified])
                // What an update of the site changes under the same name, the page and what installs the rest first of all, is asked for each time.
                val isNamedAfterContent = path.startsWith("assets/")
                assertEquals(path, if (isNamedAfterContent) "public, max-age=31536000, immutable" else "no-cache", answer.headers[HttpHeaders.CacheControl])
                copyOf.forEach { (encoding, extension) ->
                    val copy = File("$file.$extension")
                    val compressed = client.get("/$path") { header(HttpHeaders.AcceptEncoding, encoding) }
                    assertEquals(path, answer.headers[HttpHeaders.ContentType], compressed.headers[HttpHeaders.ContentType])
                    assertEquals(path, encoding.takeIf { copy.isFile }, compressed.headers[HttpHeaders.ContentEncoding])
                    assertArrayEquals(path, (if (copy.isFile) copy else file).readBytes(), compressed.bodyAsBytes())
                }
            }
        }
    }
}
