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
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.security.SecureRandom
import java.time.Duration
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.slf4j.LoggerFactory

/** The pairing mailbox: slots, expiry, approval and the one exchange of the enrolment token. */
class PairingRoutesTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val random = SecureRandom()

    private class Vault(val store: SyncStore) {
        val id = randomId()
        val device = randomId()
        val deviceToken = newToken(SecureRandom())
        val recoveryToken = newToken(SecureRandom())

        init {
            check(store.createVault(id, device, sha256(recoveryToken), fakeKeyring(id, 1), 1, sha256(deviceToken)) == CreateResult.Created)
        }

        val bearer get() = "Bearer ${encodeBase64Url(deviceToken)}"
        val recoveryBearer get() = "Bearer ${encodeBase64Url(recoveryToken)}"
    }

    private fun withServer(
        failures: FailureLimiter = FailureLimiter(20, 60_000),
        logger: org.slf4j.Logger = LoggerFactory.getLogger("qorvel.http.test.pairing"),
        block: suspend ApplicationTestBuilder.(SyncStore, ManualClock) -> Unit,
    ) = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val clock = ManualClock()
            val store = SyncStore(db.database)
            val sync = SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000), mailboxes = Mailboxes(clock), pairingFailures = failures)
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), logger, sync) }
                block(store, clock)
            }
        }
    }

    private suspend fun HttpResponse.code() = Json.parseToJsonElement(bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content

    private suspend fun ApplicationTestBuilder.open(v: Vault, mailbox: String, bearer: String? = v.bearer, vault: String = v.id) =
        client.post("/api/v1/vaults/$vault/pairing") {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.Json)
            setBody("""{"mailbox":"$mailbox"}""")
        }

    private suspend fun ApplicationTestBuilder.put(mailbox: String, slot: String, bytes: ByteArray, bearer: String? = null) =
        client.put("/api/v1/pairing/$mailbox/$slot") {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }

    private suspend fun ApplicationTestBuilder.read(mailbox: String, slot: String) = client.get("/api/v1/pairing/$mailbox/$slot")

    private suspend fun ApplicationTestBuilder.approve(v: Vault, mailbox: String, device: String, hash: ByteArray, bearer: String? = v.bearer) =
        client.put("/api/v1/vaults/${v.id}/pairing/$mailbox/approval") {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.Json)
            setBody("""{"device":"$device","enrolmentTokenHash":"${encodeBase64Url(hash)}"}""")
        }

    private suspend fun ApplicationTestBuilder.enrol(mailbox: String, token: ByteArray?) =
        client.post("/api/v1/pairing/$mailbox/enrolment") { if (token != null) header(HttpHeaders.Authorization, "Bearer ${encodeBase64Url(token)}") }

    private fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)

    @Test
    fun aDeviceOpensOneMailboxAtATimeAndTheIdentifierIsUnique() = withServer { store, _ ->
        val v = Vault(store)
        val other = Vault(store)
        val box = randomId()
        val opened = open(v, box)
        assertEquals(HttpStatusCode.Created, opened.status)
        assertEquals(300, Json.parseToJsonElement(opened.bodyAsText()).jsonObject["expiresIn"]!!.jsonPrimitive.content.toInt())
        open(v, randomId()).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("mailbox_exists", it.code()) }
        open(other, box).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("mailbox_exists", it.code()) }
        assertEquals(HttpStatusCode.BadRequest, open(other, "not an id").status)
        assertEquals(HttpStatusCode.Forbidden, open(v, randomId(), bearer = other.bearer).status)
        assertEquals(HttpStatusCode.Forbidden, open(v, randomId(), bearer = v.recoveryBearer).status)
        assertEquals(HttpStatusCode.Unauthorized, open(v, randomId(), bearer = null).status)
        assertEquals(HttpStatusCode.Created, open(other, randomId()).status)
    }

    @Test
    fun theThreeSlotsTakeOneDepositEachInOrderAndTheResponseNeedsTheOpenersToken() = withServer { store, _ ->
        val v = Vault(store)
        val other = Vault(store)
        val box = randomId()
        open(v, box)
        read(box, "commitment").let { assertEquals(HttpStatusCode.NoContent, it.status) }
        put(box, "response", bytes(10), v.bearer).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("slot_out_of_order", it.code()) }
        put(box, "reveal", bytes(10)).let { assertEquals("slot_out_of_order", it.code()) }
        val commitment = bytes(100)
        assertEquals(HttpStatusCode.NoContent, put(box, "commitment", commitment).status)
        put(box, "commitment", bytes(100)).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("slot_taken", it.code()) }
        assertArrayEquals(commitment, read(box, "commitment").bodyAsBytes())
        // The response is the opener's: no token, another vault's, or another device's token of the same vault, are told alike.
        val second = randomId()
        val secondToken = newToken(random)
        store.addDevice(v.id, second, sha256(secondToken))
        assertEquals(HttpStatusCode.Unauthorized, put(box, "response", bytes(10)).status)
        assertEquals(HttpStatusCode.Unauthorized, put(box, "response", bytes(10), other.bearer).status)
        assertEquals(HttpStatusCode.Unauthorized, put(box, "response", bytes(10), "Bearer ${encodeBase64Url(secondToken)}").status)
        assertEquals(HttpStatusCode.NoContent, put(box, "response", bytes(10), v.bearer).status)
        assertEquals(HttpStatusCode.NoContent, put(box, "reveal", bytes(1_024)).status)
        read(box, "response").let { assertEquals(HttpStatusCode.OK, it.status); assertEquals(10, it.bodyAsBytes().size) }
    }

    @Test
    fun aSlotOverOneKibibyteOrEmptyOrOfAnotherNameIsRefused() = withServer { store, _ ->
        val v = Vault(store)
        val box = randomId()
        open(v, box)
        put(box, "commitment", bytes(1_025)).let { assertEquals(HttpStatusCode.PayloadTooLarge, it.status); assertEquals("too_large", it.code()) }
        assertEquals(HttpStatusCode.BadRequest, put(box, "commitment", ByteArray(0)).status)
        assertEquals(HttpStatusCode.NotFound, put(box, "other", bytes(10)).status)
        assertEquals(HttpStatusCode.NotFound, read(box, "other").status)
        assertEquals(HttpStatusCode.NoContent, put(box, "commitment", bytes(1_024)).status)
    }

    @Test
    fun aMailboxExpiresAfterFiveMinutesAndAnswersLikeOneThatNeverExisted() = withServer { store, clock ->
        val v = Vault(store)
        val box = randomId()
        open(v, box)
        put(box, "commitment", bytes(10))
        clock.advance(Duration.ofSeconds(299))
        assertEquals(HttpStatusCode.OK, read(box, "commitment").status)
        clock.advance(Duration.ofSeconds(2))
        val gone = read(box, "commitment")
        val never = read(randomId(), "commitment")
        assertEquals(HttpStatusCode.NotFound, gone.status)
        assertEquals(never.bodyAsText(), gone.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, put(box, "response", bytes(5), v.bearer).status)
        assertEquals(HttpStatusCode.Unauthorized, enrol(box, bytes(32)).status)
        // The opener may open another at once.
        assertEquals(HttpStatusCode.Created, open(v, randomId()).status)
    }

    @Test
    fun theEnrolmentTokenIsExchangedOnceAfterTheApprovalOfTheOpener() = withServer { store, _ ->
        val v = Vault(store)
        val box = randomId()
        val newDevice = randomId()
        val token = bytes(32)
        open(v, box)
        // Before the approval, whatever the token.
        listOf(token, bytes(32), null).forEach { enrol(box, it).let { r -> assertEquals(HttpStatusCode.Accepted, r.status); assertEquals("", r.bodyAsText()) } }
        val second = randomId()
        val secondToken = newToken(random)
        store.addDevice(v.id, second, sha256(secondToken))
        assertEquals(HttpStatusCode.Forbidden, approve(v, box, newDevice, sha256(token), bearer = "Bearer ${encodeBase64Url(secondToken)}").status)
        assertEquals(HttpStatusCode.Forbidden, approve(v, box, newDevice, sha256(token), bearer = Vault(store).bearer).status)
        approve(v, randomId(), newDevice, sha256(token)).let { assertEquals(HttpStatusCode.NotFound, it.status); assertEquals("not_found", it.code()) }
        approve(v, box, second, sha256(token)).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("device_exists", it.code()) }
        approve(v, box, "0".repeat(32), sha256(token)).let { assertEquals(HttpStatusCode.BadRequest, it.status) }
        assertEquals(HttpStatusCode.NoContent, approve(v, box, newDevice, sha256(token)).status)
        approve(v, box, randomId(), sha256(bytes(32))).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("already_approved", it.code()) }
        assertEquals(HttpStatusCode.NoContent, approve(v, box, newDevice, sha256(token)).status)
        approve(v, box, newDevice, sha256(bytes(32))).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("already_approved", it.code()) }
        // A wrong token, none, or a malformed one: 401, the mailbox stays good for the right one.
        listOf(bytes(32), null).forEach { enrol(box, it).let { r -> assertEquals(HttpStatusCode.Unauthorized, r.status); assertEquals("token_invalid", r.code()) } }
        val enrolled = enrol(box, token)
        assertEquals(HttpStatusCode.Created, enrolled.status)
        // The answer to the approval was lost, and the new device was the faster.
        assertEquals(HttpStatusCode.NoContent, approve(v, box, newDevice, sha256(token)).status)
        val deviceToken = Json.parseToJsonElement(enrolled.bodyAsText()).jsonObject["deviceToken"]!!.jsonPrimitive.content
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/vaults/${v.id}/keyring") { header(HttpHeaders.Authorization, "Bearer $deviceToken") }.status)
        enrol(box, token).let { assertEquals(HttpStatusCode.Unauthorized, it.status); assertEquals("token_invalid", it.code()) }
        // The opener may add the next device at once.
        assertEquals(HttpStatusCode.Created, open(v, randomId()).status)
    }

    private suspend fun ApplicationTestBuilder.pair(v: Vault, device: String, bearer: String = v.bearer): ByteArray {
        val box = randomId()
        val token = bytes(32)
        assertEquals(HttpStatusCode.Created, open(v, box, bearer).status)
        assertEquals(HttpStatusCode.NoContent, approve(v, box, device, sha256(token), bearer).status)
        val text = enrol(box, token).bodyAsText()
        client.delete("/api/v1/vaults/${v.id}/pairing/$box") { header(HttpHeaders.Authorization, bearer) }
        return decodeBase64Url(Json.parseToJsonElement(text).jsonObject["deviceToken"]!!.jsonPrimitive.content)!!
    }

    private suspend fun ApplicationTestBuilder.revoke(v: Vault, device: String, bearer: String) =
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/vaults/${v.id}/devices/$device") { header(HttpHeaders.Authorization, bearer) }.status)

    /** What it had approved is not exchanged any more, and its mailbox is closed. */
    @Test
    fun theEnrolmentThatARevokedDeviceApprovedGivesNoToken() = withServer { store, _ ->
        val v = Vault(store)
        val second = randomId()
        val secondToken = newToken(random)
        store.addDevice(v.id, second, sha256(secondToken))
        val box = randomId()
        val token = bytes(32)
        open(v, box)
        put(box, "commitment", bytes(10))
        assertEquals(HttpStatusCode.NoContent, approve(v, box, randomId(), sha256(token)).status)
        revoke(v, v.device, "Bearer ${encodeBase64Url(secondToken)}")
        enrol(box, token).let { assertEquals(HttpStatusCode.Unauthorized, it.status); assertEquals("token_invalid", it.code()) }
        assertEquals(HttpStatusCode.NotFound, read(box, "commitment").status)
    }

    /** A device that no keyring names is on no list: nobody would think of revoking it. */
    @Test
    fun theTokensThatARevokedDeviceGaveOutGoWithItButForThoseOfTheDevicesOfTheKeyring() = withServer { store, _ ->
        val v = Vault(store)
        val (kept, hidden, last) = List(3) { randomId() }
        val keptToken = pair(v, kept)
        store.swapKeyring(v.id, 1, fakeKeyring(v.id, 2, previous = store.keyringInForce(v.id)!!.hash, devices = listOf(v.device, kept)), false, Long.MAX_VALUE)
        val hiddenToken = pair(v, hidden)
        val lastToken = pair(v, last, "Bearer ${encodeBase64Url(keptToken)}")
        revoke(v, v.device, "Bearer ${encodeBase64Url(keptToken)}")
        assertEquals(listOf(v.id to kept, null, v.id to last), listOf(keptToken, hiddenToken, lastToken).map { store.authenticateDevice(sha256(it)) })
        revoke(v, kept, "Bearer ${encodeBase64Url(lastToken)}")
        assertEquals("let in by the one that leaves, and in no keyring", null, store.authenticateDevice(sha256(lastToken)))
    }

    @Test
    fun aDeviceAtOneSecondAndABrowserAtFiveOnTheSameAddressStayUnderTheLimitsAndDoNotBlockEachOther() = withServer(failures = FailureLimiter(3, 60_000)) { store, _ ->
        val v = Vault(store)
        val box = randomId()
        open(v, box)
        // One minute of polling: the opener reads a slot every second (60), the browser a slot and the enrolment every 5 seconds (12 + 12).
        repeat(60) { assertEquals(HttpStatusCode.NoContent, read(box, "commitment").status) }
        repeat(12) {
            assertEquals(HttpStatusCode.NoContent, read(box, "response").status)
            assertEquals(HttpStatusCode.Accepted, enrol(box, bytes(32)).status)
        }
        // Waiting is not a failure: the address is not blocked, and a mailbox still gets its 36 requests of margin.
        assertEquals(HttpStatusCode.NoContent, read(box, "reveal").status)
        repeat(35) { assertEquals(HttpStatusCode.NoContent, read(box, "reveal").status) }
        assertEquals(HttpStatusCode.TooManyRequests, read(box, "reveal").status)
    }

    private suspend fun ApplicationTestBuilder.commit(mailbox: String, closeHash: String?, bytes: ByteArray = bytes(20)) =
        client.put("/api/v1/pairing/$mailbox/commitment") {
            if (closeHash != null) header("X-Close-Token-Hash", closeHash)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }

    private suspend fun ApplicationTestBuilder.closeAs(mailbox: String, token: String?) =
        client.delete("/api/v1/pairing/$mailbox") { if (token != null) header(HttpHeaders.Authorization, "Bearer $token") }

    @Test
    fun theDeviceThatLeftTheCommitmentClosesTheMailboxWithTheTokenItGaveTheHashOf() = withServer { store, _ ->
        val v = Vault(store)
        val box = randomId()
        open(v, box)
        val token = bytes(32)
        assertEquals(HttpStatusCode.NoContent, commit(box, encodeBase64Url(sha256(token))).status)
        // Whoever knows the identifier only, a wrong token, another mailbox's token: 401 alike, the mailbox stays.
        listOf(null, encodeBase64Url(bytes(32)), "short").forEach {
            val r = closeAs(box, it)
            assertEquals(HttpStatusCode.Unauthorized, r.status)
            assertEquals("token_invalid", r.code())
        }
        assertEquals(HttpStatusCode.NoContent, read(box, "response").status)
        assertEquals(HttpStatusCode.NoContent, closeAs(box, encodeBase64Url(token)).status)
        assertEquals(HttpStatusCode.NotFound, read(box, "commitment").status)
        // Gone: the same token answers like an unknown mailbox.
        assertEquals("token_invalid", closeAs(box, encodeBase64Url(token)).code())
        assertEquals(HttpStatusCode.Created, open(v, randomId()).status)
    }

    @Test
    fun aCommitmentWithoutAHashCannotBeClosedByAnyoneButItsOpener() = withServer { store, _ ->
        val v = Vault(store)
        val box = randomId()
        open(v, box)
        commit(box, null)
        assertEquals(HttpStatusCode.Unauthorized, closeAs(box, encodeBase64Url(bytes(32))).status)
        assertEquals(HttpStatusCode.Unauthorized, closeAs(randomId(), encodeBase64Url(bytes(32))).status)
        assertEquals(HttpStatusCode.OK, read(box, "commitment").status)
    }

    @Test
    fun theHashIsRefusedAnywhereButWithTheCommitmentAndWhenItIsNotAHash() = withServer { store, _ ->
        val v = Vault(store)
        val box = randomId()
        open(v, box)
        listOf("x", "A".repeat(42), "A".repeat(44), "!".repeat(43)).forEach { assertEquals(HttpStatusCode.BadRequest, commit(box, it).status) }
        assertEquals(HttpStatusCode.NoContent, read(box, "commitment").status)
        commit(box, encodeBase64Url(sha256(bytes(32))))
        val hash = encodeBase64Url(sha256(bytes(32)))
        val response = client.put("/api/v1/pairing/$box/response") {
            header(HttpHeaders.Authorization, v.bearer)
            header("X-Close-Token-Hash", hash)
            setBody(bytes(5))
        }
        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun theOpenerGivesUpAPairingAndAnotherVaultCannot() = withServer { store, _ ->
        val v = Vault(store)
        val other = Vault(store)
        val box = randomId()
        open(v, box)
        val mine = client.delete("/api/v1/vaults/${other.id}/pairing/$box") { header(HttpHeaders.Authorization, other.bearer) }
        assertEquals(HttpStatusCode.NoContent, mine.status)
        assertEquals(HttpStatusCode.NoContent, read(box, "commitment").status)
        client.delete("/api/v1/vaults/${v.id}/pairing/$box") { header(HttpHeaders.Authorization, v.bearer) }.also { assertEquals(HttpStatusCode.NoContent, it.status) }
        assertEquals(HttpStatusCode.NotFound, read(box, "commitment").status)
        assertEquals(HttpStatusCode.Forbidden, client.delete("/api/v1/vaults/${v.id}/pairing/$box") { header(HttpHeaders.Authorization, other.bearer) }.status)
    }

    @Test
    fun attemptsOnUnknownMailboxesAreLimitedByAddress() = withServer(failures = FailureLimiter(3, 60_000)) { store, _ ->
        val v = Vault(store)
        val box = randomId()
        open(v, box)
        repeat(3) { assertEquals(HttpStatusCode.NotFound, read(randomId(), "commitment").status) }
        val limited = read(randomId(), "commitment")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertEquals("rate_limited", limited.code())
        assertTrue(limited.headers[HttpHeaders.RetryAfter]!!.toLong() >= 1)
        // The address is blocked for every mailbox, the right one included.
        assertEquals(HttpStatusCode.TooManyRequests, read(box, "commitment").status)
        assertEquals(HttpStatusCode.TooManyRequests, enrol(box, bytes(32)).status)
    }

    @Test
    fun aMailboxIdentifierNeverReachesTheLog() = runTest {
        val logger = LoggerFactory.getLogger("qorvel.http.test.mailbox") as LogbackLogger
        val appender = ListAppender<ILoggingEvent>().apply {
            context = logger.loggerContext
            start()
        }
        logger.addAppender(appender)
        val box = randomId()
        withServerLogged(logger) { v, _ ->
            open(v, box)
            put(box, "commitment", bytes(10))
            read(box, "commitment")
            client.delete("/api/v1/vaults/${v.id}/pairing/$box") { header(HttpHeaders.Authorization, v.bearer) }
        }
        val all = appender.list.joinToString("\n") { it.formattedMessage }
        assertTrue(all.contains("GET /api/v1/pairing/{mailbox}/commitment 200"))
        assertTrue(all.contains("DELETE /api/v1/vaults/"))
        assertFalse("log holds a mailbox identifier", box in all)
    }

    /** The database fails between the exchange and its answer: the log names no mailbox, and the exchange is not spent. */
    @Test
    fun anExchangeThatFailsIsTriedAgainAndNamesNoMailbox() = runTest {
        val loggers = listOf(LoggerFactory.getLogger("qorvel.http.test.failure"), LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).map { it as LogbackLogger }
        val appender = ListAppender<ILoggingEvent>().apply {
            context = loggers[0].loggerContext
            start()
        }
        loggers.forEach { it.addAppender(appender) }
        val box = randomId()
        val token = bytes(32)
        try {
            withServerLogged(loggers[0]) { v, db ->
                open(v, box)
                approve(v, box, randomId(), sha256(token))
                db.driver.execute(null, "ALTER TABLE device RENAME TO gone", 0)
                assertEquals(HttpStatusCode.InternalServerError, enrol(box, token).status)
                db.driver.execute(null, "ALTER TABLE gone RENAME TO device", 0)
                assertEquals(HttpStatusCode.Created, enrol(box, token).status)
            }
        } finally {
            loggers.forEach { it.detachAppender(appender) }
        }
        val all = appender.list.toList().joinToString("\n") { it.formattedMessage + it.throwableProxy?.message.orEmpty() }
        assertTrue(all, all.contains("POST /api/v1/pairing/{mailbox}/enrolment failed"))
        assertFalse("log holds a mailbox identifier", box in all)
    }

    private suspend fun withServerLogged(logger: org.slf4j.Logger, block: suspend ApplicationTestBuilder.(Vault, SyncDatabase) -> Unit) {
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database)
            val sync = SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000))
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), logger, sync) }
                block(Vault(store), db)
            }
        }
    }
}
