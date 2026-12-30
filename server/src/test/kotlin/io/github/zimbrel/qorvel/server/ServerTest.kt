package io.github.zimbrel.qorvel.server

import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.slf4j.LoggerFactory

class ServerTest {
    private fun withModules(modules: Set<ServerModule>, block: suspend ApplicationTestBuilder.() -> Unit) = runTest {
        testApplication {
            application { qorvelServer(modules) }
            block()
        }
    }

    private fun HttpResponse.assertSecurityHeaders() {
        assertEquals(CONTENT_SECURITY_POLICY, headers["Content-Security-Policy"])
        assertEquals("nosniff", headers["X-Content-Type-Options"])
        assertEquals("no-referrer", headers["Referrer-Policy"])
        assertEquals("DENY", headers["X-Frame-Options"])
    }

    @Test
    fun policyAllowsOnlyOwnScriptsAndWasm() {
        assertTrue("script-src 'self' 'wasm-unsafe-eval';" in CONTENT_SECURITY_POLICY)
        assertFalse("unsafe-inline" in CONTENT_SECURITY_POLICY)
        assertFalse("unsafe-eval'" in CONTENT_SECURITY_POLICY.replace("wasm-unsafe-eval", ""))
        assertTrue("frame-ancestors 'none'" in CONTENT_SECURITY_POLICY)
    }

    @Test
    fun webModuleServesIndexAtRootAndByName() = withModules(setOf(ServerModule.Web)) {
        val root = client.get("/")
        assertEquals(HttpStatusCode.OK, root.status)
        assertTrue(root.headers[HttpHeaders.ContentType].orEmpty().startsWith("text/html"))
        assertTrue("<title>QorveL</title>" in root.bodyAsText())
        assertEquals(HttpStatusCode.OK, client.get("/index.html").status)
        root.assertSecurityHeaders()
    }

    @Test
    fun webModuleServesItsResources() = withModules(setOf(ServerModule.Web)) {
        val script = client.get("/app.js")
        assertEquals(HttpStatusCode.OK, script.status)
        assertTrue(script.headers[HttpHeaders.ContentType].orEmpty().contains("javascript"))
        script.assertSecurityHeaders()
    }

    /** A browser compiles a module as it comes only under this type. */
    @Test
    fun webAssemblyIsServedAsSuch() = withModules(setOf(ServerModule.Web)) {
        val wasm = client.get("/empty.wasm")
        assertEquals(HttpStatusCode.OK, wasm.status)
        assertEquals("application/wasm", wasm.headers[HttpHeaders.ContentType])
        wasm.assertSecurityHeaders()
    }

    @Test
    fun webModuleAnswersHeadWithoutBody() = withModules(setOf(ServerModule.Web)) {
        val response = client.head("/")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("", response.bodyAsText())
        response.assertSecurityHeaders()
    }

    @Test
    fun unlistedPathsAreNotFoundWithTheHeaders() = withModules(setOf(ServerModule.Web)) {
        listOf("/nope", "/web/index.html", "/../build.gradle.kts", "/%2e%2e/build.gradle.kts", "/api/v1/vaults", "/admin")
            .forEach { path ->
                val response = client.get(path)
                // A path that climbs out of the root is refused earlier still, as a 400.
                val expected = if ("%2e" in path || ".." in path) setOf(HttpStatusCode.NotFound, HttpStatusCode.BadRequest) else setOf(HttpStatusCode.NotFound)
                assertTrue("$path -> ${response.status}", response.status in expected)
                response.assertSecurityHeaders()
            }
    }

    @Test
    fun writesAreNotRouted() = withModules(setOf(ServerModule.Web)) {
        val response = client.post("/") { setBody("x") }
        assertTrue(response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.MethodNotAllowed)
        response.assertSecurityHeaders()
    }

    @Test
    fun withoutWebEverythingIsNotFoundWithTheHeaders() = withModules(emptySet()) {
        listOf("/", "/index.html", "/app.js").forEach { path ->
            val response = client.get(path)
            assertEquals(path, HttpStatusCode.NotFound, response.status)
            response.assertSecurityHeaders()
        }
    }

    @Test
    fun moduleListIsParsedAndTypoRefused() {
        assertEquals(setOf(ServerModule.Web), ServerModule.parse(" Web , "))
        assertEquals(emptySet<ServerModule>(), ServerModule.parse(null))
        assertEquals(emptySet<ServerModule>(), ServerModule.parse(""))
        val error = runCatching { ServerModule.parse("web,sink") }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun logsHoldNeitherAuthorizationNorQueryNorBody() = runTest {
        val logger = LoggerFactory.getLogger("qorvel.http.test") as LogbackLogger
        val appender = ListAppender<ILoggingEvent>().apply {
            context = LoggerFactory.getILoggerFactory() as LoggerContext
            start()
        }
        logger.addAppender(appender)
        try {
            testApplication {
                application { qorvelServer(setOf(ServerModule.Web), logger) }
                client.get("/index.html?token=query-secret") { header(HttpHeaders.Authorization, "Bearer header-secret") }
                client.post("/nope") {
                    header(HttpHeaders.Cookie, "session=cookie-secret")
                    setBody("body-secret")
                }
            }
        } finally {
            logger.detachAppender(appender)
        }
        val lines = appender.list.map { it.formattedMessage }
        assertTrue(lines.isNotEmpty())
        assertNotNull("lines: $lines", lines.firstOrNull { it.startsWith("GET /index.html 200") })
        val all = lines.joinToString("\n")
        listOf("header-secret", "query-secret", "cookie-secret", "body-secret", "Bearer", "Authorization").forEach {
            assertFalse("log holds $it", it in all)
        }
    }
}
