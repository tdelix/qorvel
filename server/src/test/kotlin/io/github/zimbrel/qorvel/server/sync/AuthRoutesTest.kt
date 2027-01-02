package io.github.zimbrel.qorvel.server.sync

import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.qorvelServer
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.slf4j.LoggerFactory

/** The tokens, the revocation, the rate and the quota of the sync routes. */
class AuthRoutesTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private class Vault(val store: SyncStore) {
        val id = randomId()
        val device = randomId()
        val deviceToken = newToken(java.security.SecureRandom())
        val recoveryToken = newToken(java.security.SecureRandom())
        val keyring = fakeKeyring(id, 1)

        init {
            check(store.createVault(id, device, sha256(recoveryToken), keyring, 1, sha256(deviceToken)) == CreateResult.Created)
        }

        val deviceBearer get() = "Bearer ${encodeBase64Url(deviceToken)}"
        val recoveryBearer get() = "Bearer ${encodeBase64Url(recoveryToken)}"
    }

    private fun withServer(
        service: (SyncStore) -> SyncService = { SyncService(it, sha256("code".toByteArray()), FailureLimiter(10, 60_000)) },
        block: suspend ApplicationTestBuilder.(SyncStore, SyncService) -> Unit,
    ) = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database)
            val sync = service(store)
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), sync = sync) }
                block(store, sync)
            }
        }
    }

    private suspend fun ApplicationTestBuilder.call(
        method: String,
        path: String,
        bearer: String? = null,
        ifMatch: String? = null,
        body: String? = null,
        forwardedFor: String? = null,
    ): HttpResponse {
        val setup: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            if (forwardedFor != null) header("X-Forwarded-For", forwardedFor)
            if (ifMatch != null) header(HttpHeaders.IfMatch, ifMatch)
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        return when (method) {
            "GET" -> client.get(path, setup)
            "PUT" -> client.put(path, setup)
            "POST" -> client.post(path, setup)
            else -> client.delete(path, setup)
        }
    }

    private suspend fun HttpResponse.code() = Json.parseToJsonElement(bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content

    private suspend fun HttpResponse.assertError(status: HttpStatusCode, code: String) {
        assertEquals(status, this.status)
        assertEquals(code, code())
    }

    private fun changeBody(keyring: ByteArray, hash: ByteArray) =
        """{"keyring":"${encodeBase64Url(keyring)}","recoveryTokenHash":"${encodeBase64Url(hash)}"}"""

    // ---- Tokens: 401 and 403 ----

    @Test
    fun aMissingMalformedUnknownOrRevokedTokenIsAnswered401AlikeAndATokenOfAnotherVault403() = withServer { store, _ ->
        val a = Vault(store)
        val b = Vault(store)
        val unknown = "Bearer ${encodeBase64Url(randomHash())}"
        store.revokeDevice(a.id, a.device)
        listOf(null, "", "Bearer", "Bearer short", "Basic ${encodeBase64Url(b.deviceToken)}", unknown, a.deviceBearer).forEach { bearer ->
            call("DELETE", "/api/v1/vaults/${a.id}/devices/${randomId()}", bearer).assertError(HttpStatusCode.Unauthorized, "token_invalid")
        }
        // A valid token of another vault, and any vault that does not exist, are told alike.
        call("DELETE", "/api/v1/vaults/${a.id}/devices/${randomId()}", b.deviceBearer).assertError(HttpStatusCode.Forbidden, "forbidden")
        call("DELETE", "/api/v1/vaults/${randomId()}/devices/${randomId()}", b.deviceBearer).assertError(HttpStatusCode.Forbidden, "forbidden")
    }

    @Test
    fun theRecoveryTokenFindsTheVaultAndNothingElseDoes() = withServer { store, _ ->
        val a = Vault(store)
        val found = call("GET", "/api/v1/recovery", a.recoveryBearer)
        assertEquals(HttpStatusCode.OK, found.status)
        assertEquals(a.id, Json.parseToJsonElement(found.bodyAsText()).jsonObject["vault"]!!.jsonPrimitive.content)
        call("GET", "/api/v1/recovery", a.deviceBearer).assertError(HttpStatusCode.Unauthorized, "token_invalid")
        call("GET", "/api/v1/recovery", "Bearer ${encodeBase64Url(randomHash())}").assertError(HttpStatusCode.Unauthorized, "token_invalid")
        call("GET", "/api/v1/recovery").assertError(HttpStatusCode.Unauthorized, "token_invalid")
    }

    // ---- Devices ----

    @Test
    fun theRecoveryTokenAddsADeviceOnceAndTheDeviceTokenWorks() = withServer { store, _ ->
        val a = Vault(store)
        val device = randomId()
        val added = call("POST", "/api/v1/vaults/${a.id}/devices", a.recoveryBearer, body = """{"device":"$device"}""")
        assertEquals(HttpStatusCode.Created, added.status)
        assertEquals("no-store", added.headers[HttpHeaders.CacheControl])
        val token = Json.parseToJsonElement(added.bodyAsText()).jsonObject["deviceToken"]!!.jsonPrimitive.content
        assertEquals(a.id to device, store.authenticateDevice(sha256(decodeBase64Url(token)!!)))
        call("POST", "/api/v1/vaults/${a.id}/devices", a.recoveryBearer, body = """{"device":"$device"}""")
            .assertError(HttpStatusCode.Conflict, "device_exists")
        // A device whose token was revoked cannot come back under the same identifier.
        store.revokeDevice(a.id, device)
        call("POST", "/api/v1/vaults/${a.id}/devices", a.recoveryBearer, body = """{"device":"$device"}""")
            .assertError(HttpStatusCode.Conflict, "device_exists")
    }

    @Test
    fun addingADeviceAsksForTheRecoveryTokenOfThisVaultAndAValidIdentifier() = withServer { store, _ ->
        val a = Vault(store)
        val b = Vault(store)
        val body = """{"device":"${randomId()}"}"""
        call("POST", "/api/v1/vaults/${a.id}/devices", a.deviceBearer, body = body).assertError(HttpStatusCode.Forbidden, "forbidden")
        call("POST", "/api/v1/vaults/${a.id}/devices", b.recoveryBearer, body = body).assertError(HttpStatusCode.Forbidden, "forbidden")
        call("POST", "/api/v1/vaults/${randomId()}/devices", a.recoveryBearer, body = body).assertError(HttpStatusCode.Forbidden, "forbidden")
        listOf("""{"device":"$RECOVERY_DEVICE_ID"}""", """{"device":"abc"}""", """{"device":"${randomId()}","x":1}""", "nope").forEach {
            call("POST", "/api/v1/vaults/${a.id}/devices", a.recoveryBearer, body = it).assertError(HttpStatusCode.BadRequest, "malformed")
        }
    }

    @Test
    fun aDeviceTokenRevokesAnotherDeviceAtOnceAndForGood() = withServer { store, _ ->
        val a = Vault(store)
        val other = randomId()
        val otherToken = encodeBase64Url(decodeBase64Url(Json.parseToJsonElement(
            call("POST", "/api/v1/vaults/${a.id}/devices", a.recoveryBearer, body = """{"device":"$other"}""").bodyAsText(),
        ).jsonObject["deviceToken"]!!.jsonPrimitive.content)!!)
        val otherBearer = "Bearer $otherToken"
        assertEquals(HttpStatusCode.NoContent, call("DELETE", "/api/v1/vaults/${a.id}/devices/$other", a.deviceBearer).status)
        call("DELETE", "/api/v1/vaults/${a.id}/devices/${randomId()}", otherBearer).assertError(HttpStatusCode.Unauthorized, "token_invalid")
        assertEquals("an unknown device answers 204 too", HttpStatusCode.NoContent, call("DELETE", "/api/v1/vaults/${a.id}/devices/${randomId()}", a.deviceBearer).status)
        assertEquals("a revoked device stays revoked", HttpStatusCode.NoContent, call("DELETE", "/api/v1/vaults/${a.id}/devices/$other", a.deviceBearer).status)
        call("DELETE", "/api/v1/vaults/${a.id}/devices/$other", a.recoveryBearer).assertError(HttpStatusCode.Forbidden, "forbidden")
        call("DELETE", "/api/v1/vaults/${a.id}/devices/not-an-id", a.deviceBearer).assertError(HttpStatusCode.BadRequest, "malformed")
        assertNotNull("the revoking device is still active", store.authenticateDevice(sha256(a.deviceToken)))
    }

    // ---- Change of recovery code ----

    @Test
    fun theChangeOfRecoveryCodeIsOneStepAndTheOldTokenIsUnknownFromThen() = withServer { store, _ ->
        val a = Vault(store)
        val newToken = randomHash()
        val next = fakeKeyring(a.id, 2, epoch = 2, previous = sha256(a.keyring), devices = listOf(a.device))
        val changed = call("PUT", "/api/v1/vaults/${a.id}/recovery", a.recoveryBearer, "\"1\"", changeBody(next, sha256(newToken)))
        assertEquals(HttpStatusCode.NoContent, changed.status)
        assertEquals("\"2\"", changed.headers[HttpHeaders.ETag])
        call("GET", "/api/v1/recovery", a.recoveryBearer).assertError(HttpStatusCode.Unauthorized, "token_invalid")
        assertEquals(a.id, store.findVault(sha256(newToken)))
        val found = call("GET", "/api/v1/recovery", "Bearer ${encodeBase64Url(newToken)}")
        assertEquals(a.id, Json.parseToJsonElement(found.bodyAsText()).jsonObject["vault"]!!.jsonPrimitive.content)
        assertEquals(2L, store.keyringInForce(a.id)!!.version)
        assertNotNull("every version is kept", store.keyringVersion(a.id, 1))
        assertEquals("the device token still opens the vault", a.id to a.device, store.authenticateDevice(sha256(a.deviceToken)))
    }

    /** Whoever saw the former words may have got a token before they changed. */
    @Test
    fun theTokensOfDevicesThatTheNewKeyringDoesNotNameGoWithTheFormerWords() = withServer { store, _ ->
        val a = Vault(store)
        suspend fun add(device: String): String {
            val answer = call("POST", "/api/v1/vaults/${a.id}/devices", a.recoveryBearer, body = """{"device":"$device"}""")
            return "Bearer ${Json.parseToJsonElement(answer.bodyAsText()).jsonObject["deviceToken"]!!.jsonPrimitive.content}"
        }
        val kept = randomId()
        val keptBearer = add(kept)
        val strangerBearer = add(randomId())
        assertEquals(HttpStatusCode.OK, call("GET", "/api/v1/vaults/${a.id}/entries", strangerBearer).status)
        val next = fakeKeyring(a.id, 2, epoch = 2, previous = sha256(a.keyring), envelopes = 3, devices = listOf(a.device, kept))
        assertEquals(HttpStatusCode.NoContent, call("PUT", "/api/v1/vaults/${a.id}/recovery", a.recoveryBearer, "\"1\"", changeBody(next, randomHash())).status)
        call("GET", "/api/v1/vaults/${a.id}/entries", strangerBearer).assertError(HttpStatusCode.Unauthorized, "token_invalid")
        listOf(a.deviceBearer, keptBearer).forEach { assertEquals(HttpStatusCode.OK, call("GET", "/api/v1/vaults/${a.id}/entries", it).status) }
    }

    @Test
    fun theChangeOfRecoveryCodeAsksForTheCurrentRecoveryTokenOfThisVault() = withServer { store, _ ->
        val a = Vault(store)
        val b = Vault(store)
        val body = changeBody(fakeKeyring(a.id, 2, previous = sha256(a.keyring)), randomHash())
        val path = "/api/v1/vaults/${a.id}/recovery"
        call("PUT", path, a.deviceBearer, "\"1\"", body).assertError(HttpStatusCode.Forbidden, "forbidden")
        call("PUT", path, b.recoveryBearer, "\"1\"", body).assertError(HttpStatusCode.Forbidden, "forbidden")
        call("PUT", path, b.deviceBearer, "\"1\"", body).assertError(HttpStatusCode.Forbidden, "forbidden")
        store.revokeDevice(a.id, a.device)
        call("PUT", path, a.deviceBearer, "\"1\"", body).assertError(HttpStatusCode.Unauthorized, "token_invalid")
        call("PUT", path, null, "\"1\"", body).assertError(HttpStatusCode.Unauthorized, "token_invalid")
        call("PUT", "/api/v1/vaults/${randomId()}/recovery", a.recoveryBearer, "\"1\"", body).assertError(HttpStatusCode.Forbidden, "forbidden")
        assertEquals("nothing changed", 1L, store.keyringInForce(a.id)!!.version)
        assertEquals(a.id, store.findVault(sha256(a.recoveryToken)))
    }

    @Test
    fun aChangeOfRecoveryCodeThatIsRefusedChangesNothing() = withServer { store, _ ->
        val a = Vault(store)
        val b = Vault(store)
        val path = "/api/v1/vaults/${a.id}/recovery"
        val next = fakeKeyring(a.id, 2, previous = sha256(a.keyring))
        val hash = randomHash()
        call("PUT", path, a.recoveryBearer, null, changeBody(next, hash)).assertError(HttpStatusCode.PreconditionRequired, "if_match_required")
        call("PUT", path, a.recoveryBearer, "1", changeBody(next, hash)).assertError(HttpStatusCode.BadRequest, "malformed")
        call("PUT", path, a.recoveryBearer, "\"7\"", changeBody(next, hash)).assertError(HttpStatusCode.PreconditionFailed, "keyring_changed")
        call("PUT", path, a.recoveryBearer, "\"1\"", changeBody(fakeKeyring(a.id, 2, previous = randomHash()), hash)).assertError(HttpStatusCode.BadRequest, "malformed")
        call("PUT", path, a.recoveryBearer, "\"1\"", changeBody(fakeKeyring(b.id, 2, previous = sha256(a.keyring)), hash)).assertError(HttpStatusCode.BadRequest, "malformed")
        call("PUT", path, a.recoveryBearer, "\"1\"", changeBody("garbage".toByteArray(), hash)).assertError(HttpStatusCode.BadRequest, "malformed")
        call("PUT", path, a.recoveryBearer, "\"1\"", changeBody(next, ByteArray(31))).assertError(HttpStatusCode.BadRequest, "malformed")
        call("PUT", path, a.recoveryBearer, "\"1\"", "nope").assertError(HttpStatusCode.BadRequest, "malformed")
        call("PUT", path, a.recoveryBearer, "\"1\"", changeBody(next, sha256(b.recoveryToken))).assertError(HttpStatusCode.Conflict, "recovery_refused")
        assertEquals(1L, store.keyringInForce(a.id)!!.version)
        assertEquals(1L, store.keyringCount(a.id))
        assertEquals(a.id, store.findVault(sha256(a.recoveryToken)))
        assertEquals(b.id, store.findVault(sha256(b.recoveryToken)))
    }

    // ---- Rate and quota ----

    @Test
    fun aTokenOverItsRateGets429WithRetryAfterAndAnotherTokenIsNotAffected() = withServer(
        service = { SyncService(it, sha256("code".toByteArray()), FailureLimiter(10, 60_000), deviceRate = RequestLimiter(3, 60_000)) },
    ) { store, _ ->
        val a = Vault(store)
        val b = Vault(store)
        val path = "/api/v1/vaults/${a.id}/devices/${randomId()}"
        repeat(3) { assertEquals(HttpStatusCode.NoContent, call("DELETE", path, a.deviceBearer).status) }
        val limited = call("DELETE", path, a.deviceBearer)
        limited.assertError(HttpStatusCode.TooManyRequests, "rate_limited")
        assertTrue(limited.headers[HttpHeaders.RetryAfter]!!.toLong() in 1..60)
        assertEquals(HttpStatusCode.NoContent, call("DELETE", "/api/v1/vaults/${b.id}/devices/${randomId()}", b.deviceBearer).status)
    }

    @Test
    fun tooManyUnknownTokensFromOneAddressRefuseTheNextUnknownOneButNotAGoodToken() = withServer(
        service = { SyncService(it, sha256("code".toByteArray()), FailureLimiter(3, 60_000)) },
    ) { store, _ ->
        val a = Vault(store)
        repeat(3) { call("GET", "/api/v1/recovery", "Bearer ${encodeBase64Url(randomHash())}").assertError(HttpStatusCode.Unauthorized, "token_invalid") }
        val limited = call("GET", "/api/v1/recovery", "Bearer ${encodeBase64Url(randomHash())}")
        limited.assertError(HttpStatusCode.TooManyRequests, "rate_limited")
        assertNotNull(limited.headers[HttpHeaders.RetryAfter])
        // Behind a proxy all the visitors have this address: the one with a right token goes through.
        assertEquals(HttpStatusCode.OK, call("GET", "/api/v1/recovery", a.recoveryBearer).status)
        assertEquals(HttpStatusCode.OK, call("GET", "/api/v1/vaults/${a.id}/keyring", a.deviceBearer).status)
        call("GET", "/api/v1/recovery", null).assertError(HttpStatusCode.TooManyRequests, "rate_limited")
    }

    @Test
    fun anAddressThatAsksTooOftenWhileBlockedIsNotLookedAtAnyMore() = withServer(
        service = { SyncService(it, sha256("code".toByteArray()), FailureLimiter(1, 60_000), blockedLookups = RequestLimiter(2, 60_000)) },
    ) { store, _ ->
        val a = Vault(store)
        call("GET", "/api/v1/recovery", "Bearer ${encodeBase64Url(randomHash())}").assertError(HttpStatusCode.Unauthorized, "token_invalid")
        assertEquals(HttpStatusCode.OK, call("GET", "/api/v1/recovery", a.recoveryBearer).status)
        assertEquals(HttpStatusCode.OK, call("GET", "/api/v1/recovery", a.recoveryBearer).status)
        call("GET", "/api/v1/recovery", a.recoveryBearer).assertError(HttpStatusCode.TooManyRequests, "rate_limited")
    }

    @Test
    fun aHeaderOfAProxyIsIgnoredUnlessTheConnectionComesFromADeclaredProxy() = withServer(
        service = { SyncService(it, sha256("code".toByteArray()), FailureLimiter(2, 60_000)) },
    ) { _, _ ->
        // Whatever the visitor says it is, it counts as one address.
        repeat(2) { call("GET", "/api/v1/recovery", "Bearer ${encodeBase64Url(randomHash())}", forwardedFor = "10.0.0.$it").assertError(HttpStatusCode.Unauthorized, "token_invalid") }
        call("GET", "/api/v1/recovery", "Bearer ${encodeBase64Url(randomHash())}", forwardedFor = "10.0.0.9").assertError(HttpStatusCode.TooManyRequests, "rate_limited")
    }

    @Test
    fun whatAVaultKeepsIsCountedAndTheQuotaRefusesWhatWouldPassIt() = withServer(
        // The keyrings may use the reserve too: with it, there are 1 500 bytes.
        service = { SyncService(it, sha256("code".toByteArray()), FailureLimiter(10, 60_000), quotaBytes = 1_500 - StorageLimits.WORDS_RESERVE) },
    ) { store, sync ->
        val a = Vault(store)
        assertEquals(a.keyring.size.toLong(), store.usageBytes(a.id))
        store.putSetting("unrelated", ByteArray(5_000))
        assertEquals("what is not the vault's is not counted", a.keyring.size.toLong(), store.usageBytes(a.id))
        val db = sync.store
        // Entries, attachments and snapshot headers count too.
        val before = store.usageBytes(a.id)
        val big = fakeKeyring(a.id, 2, previous = sha256(a.keyring), envelopes = 5)
        assertTrue(before + big.size > 1_500)
        call("PUT", "/api/v1/vaults/${a.id}/recovery", a.recoveryBearer, "\"1\"", changeBody(big, randomHash()))
            .assertError(HttpStatusCode.PayloadTooLarge, "quota_exceeded")
        assertEquals(1L, store.keyringCount(a.id))
        val small = fakeKeyring(a.id, 2, previous = sha256(a.keyring))
        assertTrue(before + small.size <= 1_500)
        assertEquals(HttpStatusCode.NoContent, call("PUT", "/api/v1/vaults/${a.id}/recovery", a.recoveryBearer, "\"1\"", changeBody(small, randomHash())).status)
        assertNull(db.keyringVersion(a.id, 3))
    }

    @Test
    fun theLogsHoldNoTokenNoHashAndNoIdentifierOfTheseRoutes() = runTest {
        val logger = LoggerFactory.getLogger("qorvel.http.test.auth") as LogbackLogger
        val appender = ListAppender<ILoggingEvent>().apply {
            context = logger.loggerContext
            start()
        }
        logger.addAppender(appender)
        var secrets = listOf<String>()
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database)
            val a = Vault(store)
            val newToken = randomHash()
            secrets = listOf(
                encodeBase64Url(a.deviceToken), encodeBase64Url(a.recoveryToken), encodeBase64Url(sha256(a.deviceToken)),
                encodeBase64Url(sha256(a.recoveryToken)), encodeBase64Url(newToken), encodeBase64Url(sha256(newToken)),
            )
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), logger, SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000))) }
                call("GET", "/api/v1/recovery", a.recoveryBearer)
                call("GET", "/api/v1/recovery", "Bearer ${encodeBase64Url(randomHash())}")
                call("POST", "/api/v1/vaults/${a.id}/devices", a.recoveryBearer, body = """{"device":"${randomId()}"}""")
                call("DELETE", "/api/v1/vaults/${a.id}/devices/${randomId()}", a.deviceBearer)
                val next = fakeKeyring(a.id, 2, previous = sha256(a.keyring))
                call("PUT", "/api/v1/vaults/${a.id}/recovery", a.recoveryBearer, "\"1\"", changeBody(next, sha256(newToken)))
            }
        }
        val all = appender.list.joinToString("\n") { it.formattedMessage }
        assertTrue(all.contains("GET /api/v1/recovery 200"))
        assertTrue(all.contains("PUT /api/v1/vaults/"))
        secrets.forEach { assertFalse("log holds a secret", it in all) }
        assertFalse(all.contains("Bearer"))
    }
}
