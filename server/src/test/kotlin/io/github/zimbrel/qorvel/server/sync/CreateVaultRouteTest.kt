package io.github.zimbrel.qorvel.server.sync

import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.github.zimbrel.qorvel.server.CONTENT_SECURITY_POLICY
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.qorvelServer
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.slf4j.LoggerFactory

class CreateVaultRouteTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val code = "a-creation-code-for-tests"
    private val path = "/api/v1/vaults"

    private fun body(
        vault: String = randomId(),
        device: String = randomId(),
        hash: ByteArray = randomHash(),
        keyring: ByteArray = fakeKeyring(vault, 1),
    ) = """{"vault":"$vault","device":"$device","recoveryTokenHash":"${encodeBase64Url(hash)}","keyring":"${encodeBase64Url(keyring)}"}"""

    private fun withServer(
        limiter: FailureLimiter = FailureLimiter(10, 60_000),
        block: suspend ApplicationTestBuilder.(SyncStore) -> Unit,
    ) = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database)
            testApplication {
                application {
                    qorvelServer(setOf(ServerModule.Sync), sync = SyncService(store, sha256(code.toByteArray()), limiter))
                }
                block(store)
            }
        }
    }

    private suspend fun ApplicationTestBuilder.post(payload: String, creationCode: String? = code): HttpResponse =
        client.post(path) {
            if (creationCode != null) header("X-QorveL-Creation-Code", creationCode)
            contentType(ContentType.Application.Json)
            setBody(payload)
        }

    private suspend fun HttpResponse.assertCode(status: HttpStatusCode, code: String) {
        assertEquals(status, this@assertCode.status)
        assertEquals(code, Json.parseToJsonElement(bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)
        assertEquals(CONTENT_SECURITY_POLICY, headers["Content-Security-Policy"])
        assertNotNull("Date", headers[HttpHeaders.Date])
    }

    @Test
    fun withoutTheCodeOrWithAWrongOneNothingIsCreatedAndTheAnswerIsTheSame() = withServer { store ->
        val vault = randomId()
        val payload = body(vault = vault)
        listOf(null, "", "wrong", code.uppercase(), code.dropLast(1)).forEach { given ->
            post(payload, given).assertCode(HttpStatusCode.Forbidden, "creation_code_refused")
        }
        assertNull(store.keyringInForce(vault))
    }

    @Test
    fun withTheRightCodeTheVaultIsCreatedWithTheHashesAndTheFirstDeviceToken() = withServer { store ->
        val vault = randomId()
        val device = randomId()
        val hash = randomHash()
        val keyring = fakeKeyring(vault, 1)
        val response = post(body(vault, device, hash, keyring))
        assertEquals(HttpStatusCode.Created, response.status)
        assertEquals("no-store", response.headers[HttpHeaders.CacheControl])
        assertEquals(CONTENT_SECURITY_POLICY, response.headers["Content-Security-Policy"])
        val token = decodeBase64Url(Json.parseToJsonElement(response.bodyAsText()).jsonObject["deviceToken"]!!.jsonPrimitive.content)!!
        assertEquals(32, token.size)
        assertEquals(vault to device, store.authenticateDevice(sha256(token)))
        assertEquals(vault, store.findVault(hash))
        assertArrayEquals(keyring, store.keyringInForce(vault)!!.bytes)
    }

    @Test
    fun theCodeCanBeTypedWithBlanksAround() = withServer {
        assertEquals(HttpStatusCode.Created, post(body(), " $code ").status)
    }

    @Test
    fun twoCreationsGetDifferentTokens() = withServer {
        val a = post(body())
        val b = post(body())
        assertTrue(a.status == HttpStatusCode.Created && b.status == HttpStatusCode.Created)
        val ta = Json.parseToJsonElement(a.bodyAsText()).jsonObject["deviceToken"]!!.jsonPrimitive.content
        val tb = Json.parseToJsonElement(b.bodyAsText()).jsonObject["deviceToken"]!!.jsonPrimitive.content
        assertTrue(ta != tb)
    }

    @Test
    fun aVaultOrARecoveryTokenThatExistsAnswersTheSameConflict() = withServer {
        val vault = randomId()
        val hash = randomHash()
        assertEquals(HttpStatusCode.Created, post(body(vault = vault, hash = hash)).status)
        post(body(vault = vault)).assertCode(HttpStatusCode.Conflict, "vault_exists")
        post(body(hash = hash)).assertCode(HttpStatusCode.Conflict, "vault_exists")
    }

    @Test
    fun aMalformedRequestIsRefusedAndNothingIsCreated() = withServer { store ->
        val vault = randomId()
        val good = body(vault = vault)
        val cases = mapOf(
            "not json" to "nope",
            "unknown field" to good.replace("{", """{"extra":1,"""),
            "missing field" to """{"vault":"$vault"}""",
            "vault not hex" to body(vault = "Z".repeat(32), keyring = fakeKeyring(vault, 1)),
            "vault upper case" to body(vault = vault.uppercase(), keyring = fakeKeyring(vault, 1)),
            "device short" to body(device = "abcd"),
            "device of the recovery pair" to body(device = RECOVERY_DEVICE_ID),
            "hash of 31 bytes" to body(hash = ByteArray(31)),
            "keyring of another vault" to body(vault = vault, keyring = fakeKeyring(randomId(), 1)),
            "keyring not framed" to body(vault = vault, keyring = "garbage".toByteArray()),
            "keyring not base64url" to good.replace(Regex("\"keyring\":\"[^\"]*\""), "\"keyring\":\"a+b/c==\""),
        )
        cases.forEach { (name, payload) ->
            val response = post(payload)
            assertEquals(name, HttpStatusCode.BadRequest, response.status)
            assertEquals(name, "malformed", Json.parseToJsonElement(response.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)
        }
        assertNull(store.keyringInForce(vault))
    }

    @Test
    fun aBodyAboveTheLimitIsRefused() = withServer {
        val vault = randomId()
        val huge = body(vault = vault, keyring = ByteArray(1_100_000))
        assertEquals(HttpStatusCode.PayloadTooLarge, post(huge).status)
    }

    @Test
    fun tooManyWrongCodesFromOneAddressAreRefusedUntilTheWindowPasses() = withServer(FailureLimiter(3, 60_000)) { store ->
        val vault = randomId()
        repeat(3) { post(body(), "wrong-$it").assertCode(HttpStatusCode.Forbidden, "creation_code_refused") }
        val blocked = post(body(vault = vault))
        blocked.assertCode(HttpStatusCode.TooManyRequests, "rate_limited")
        assertNotNull(blocked.headers[HttpHeaders.RetryAfter])
        assertTrue(blocked.headers[HttpHeaders.RetryAfter]!!.toLong() in 1..60)
        assertNull("not even the right code passes while blocked", store.keyringInForce(vault))
    }

    @Test
    fun rightCodesDoNotCountAsFailures() = withServer(FailureLimiter(2, 60_000)) {
        repeat(5) { assertEquals(HttpStatusCode.Created, post(body()).status) }
    }

    @Test
    fun theLogsHoldNoTokenNoCodeNoHashAndNoRequestContent() = runTest {
        val logger = LoggerFactory.getLogger("qorvel.http.test.create") as LogbackLogger
        val appender = ListAppender<ILoggingEvent>().apply {
            context = logger.loggerContext
            start()
        }
        logger.addAppender(appender)
        val vault = randomId()
        val hash = randomHash()
        var token = ""
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database)
            testApplication {
                application {
                    qorvelServer(setOf(ServerModule.Sync), logger, SyncService(store, sha256(code.toByteArray()), FailureLimiter(10, 60_000)))
                }
                post(body(), "wrong-code-in-the-header")
                val ok = post(body(vault = vault, hash = hash))
                token = Json.parseToJsonElement(ok.bodyAsText()).jsonObject["deviceToken"]!!.jsonPrimitive.content
            }
        }
        val all = appender.list.joinToString("\n") { it.formattedMessage }
        assertTrue(all.isNotEmpty())
        listOf(code, "wrong-code-in-the-header", token, encodeBase64Url(hash), vault, "X-QorveL-Creation-Code").forEach {
            assertFalse("log holds $it", it in all)
        }
        assertTrue(all.contains("POST /api/v1/vaults 201"))
        assertTrue(all.contains("POST /api/v1/vaults 403"))
    }
}
