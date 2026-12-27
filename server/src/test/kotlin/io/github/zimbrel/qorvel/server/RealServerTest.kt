package io.github.zimbrel.qorvel.server

import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.github.zimbrel.qorvel.server.sync.TempDirectories
import io.github.zimbrel.qorvel.server.sync.encodeBase64Url
import io.github.zimbrel.qorvel.server.sync.fakeKeyring
import io.github.zimbrel.qorvel.server.sync.randomHash
import io.github.zimbrel.qorvel.server.sync.randomId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** The real server, on a free local port, called over HTTP: the engine, the modules, the database and the log together. */
class RealServerTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val creationCode = "real-server-creation-code"
    private val httpLogger = LoggerFactory.getLogger("qorvel.http") as LogbackLogger
    private val setupLogger = LoggerFactory.getLogger("qorvel.setup") as LogbackLogger
    private val appender = ListAppender<ILoggingEvent>()
    private lateinit var server: RunningServer
    private lateinit var base: String
    private val client = HttpClient.newHttpClient()

    @Before
    fun start() {
        appender.context = httpLogger.loggerContext
        appender.start()
        httpLogger.addAppender(appender)
        setupLogger.addAppender(appender)
        val config = ServerConfig(setOf(ServerModule.Web, ServerModule.Sync), port = 0, dataDirectory = tempDirectory(), creationCode = creationCode)
        server = startServer(config, host = "127.0.0.1")
        base = "http://127.0.0.1:${runBlocking { server.port() }}"
    }

    @After
    fun stop() {
        server.stop()
        httpLogger.detachAppender(appender)
        setupLogger.detachAppender(appender)
    }

    private fun get(path: String): HttpResponse<String> =
        client.send(HttpRequest.newBuilder(URI("$base$path")).header("Authorization", "Bearer header-secret").build(), HttpResponse.BodyHandlers.ofString())

    private fun createVault(code: String?, vault: String = randomId()): HttpResponse<String> {
        val payload = """{"vault":"$vault","device":"${randomId()}","recoveryTokenHash":"${encodeBase64Url(randomHash())}","keyring":"${encodeBase64Url(fakeKeyring(vault, 1))}"}"""
        val request = HttpRequest.newBuilder(URI("$base/api/v1/vaults")).POST(HttpRequest.BodyPublishers.ofString(payload))
            .header("Content-Type", "application/json")
        if (code != null) request.header("X-QorveL-Creation-Code", code)
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun logLines() = appender.list.map { it.formattedMessage }

    @Test
    fun theSiteIsServedWithItsHeaders() {
        val root = get("/")
        assertEquals(200, root.statusCode())
        assertTrue("<title>QorveL</title>" in root.body())
        assertEquals(CONTENT_SECURITY_POLICY, root.headers().firstValue("Content-Security-Policy").get())
        assertTrue(root.headers().firstValue("Date").isPresent)
        assertEquals(404, get("/nothing-here").statusCode())
        assertEquals(CONTENT_SECURITY_POLICY, get("/nothing-here").headers().firstValue("Content-Security-Policy").get())
    }

    @Test
    fun aVaultIsCreatedOverHttpOnlyWithTheCode() {
        assertEquals(403, createVault(null).statusCode())
        assertEquals(403, createVault("wrong").statusCode())
        val created = createVault(creationCode)
        assertEquals(201, created.statusCode())
        assertTrue(Regex("\"deviceToken\":\"[A-Za-z0-9_-]{43}\"").containsMatchIn(created.body()))
        val vault = randomId()
        assertEquals(201, createVault(creationCode, vault).statusCode())
        assertEquals(409, createVault(creationCode, vault).statusCode())
    }

    @Test
    fun aServerThatKnowsOfNoProxySaysSoAtItsStart() {
        assertEquals(1, logLines().count { "QORVEL_TRUSTED_PROXIES is not set" in it })
    }

    @Test
    fun theLogHoldsTheMethodThePathAndTheStatusOnly() {
        get("/?token=query-secret")
        get("/index.html?other=another-secret")
        createVault(creationCode)
        // The line is written when the call ends, which can be just after the client has its answer.
        val deadline = System.currentTimeMillis() + 5_000
        while ("POST /api/v1/vaults 201" !in logLines() && System.currentTimeMillis() < deadline) Thread.sleep(25)
        val lines = logLines()
        assertTrue(lines.toString(), "GET / 200" in lines)
        assertTrue(lines.toString(), "GET /index.html 200" in lines)
        assertTrue(lines.toString(), "POST /api/v1/vaults 201" in lines)
        val all = lines.joinToString("\n")
        listOf("query-secret", "another-secret", "header-secret", "Bearer", creationCode).forEach { assertFalse("log holds $it", it in all) }
    }
}
