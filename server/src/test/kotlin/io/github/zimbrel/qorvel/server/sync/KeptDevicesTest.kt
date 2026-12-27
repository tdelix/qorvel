package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.qorvelServer
import io.ktor.client.request.get
import io.ktor.client.request.header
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
import java.security.SecureRandom
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The end, in one request with the 24 words, of every token but those of the devices that stay. */
class KeptDevicesTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val random = SecureRandom()
    private val vault = randomId()
    private val device = randomId()
    private val deviceToken = newToken(random)
    private val recoveryToken = newToken(random)
    private val first = fakeKeyring(vault, 1, devices = listOf(device))

    private fun withServer(block: suspend ApplicationTestBuilder.(SyncService) -> Unit) = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database)
            assertEquals(CreateResult.Created, store.createVault(vault, device, sha256(recoveryToken), first, 1, sha256(deviceToken)))
            val sync = SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000))
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), sync = sync) }
                block(sync)
            }
        }
    }

    /** A device that the words let in, and that no keyring names yet. */
    private fun SyncService.admit(id: String = randomId()): ByteArray = newToken(random).also { assertEquals(AddDeviceResult.ADDED, store.addDevice(vault, id, sha256(it))) }

    private fun SyncService.isLetIn(token: ByteArray) = store.authenticateDevice(sha256(token)) != null

    private suspend fun HttpResponse.code() = Json.parseToJsonElement(bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content

    private suspend fun ApplicationTestBuilder.keep(body: String, token: ByteArray = recoveryToken, of: String = vault) = client.put("/api/v1/vaults/$of/kept-devices") {
        header(HttpHeaders.Authorization, "Bearer ${encodeBase64Url(token)}")
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private fun body(kept: List<String> = listOf(device), version: Long = 1, last: ByteArray = first, noise: ByteArray? = null) = buildJsonObject {
        putJsonArray("kept") { kept.forEach { add(it) } }
        put("version", version)
        put("hash", encodeBase64Url(sha256(last)))
        noise?.let { put("noise", encodeBase64Url(sha256(it))) }
    }.toString()

    @Test
    fun thoseWhoWaitForAKeyringAreCutOffTooAndThoseWhoStayGoOn() = withServer { sync ->
        val joining = randomId()
        val joiningToken = sync.admit(joining)
        val accomplice = sync.admit()
        val noise = fakeKeyring(vault, 2, previous = sha256(first), devices = listOf(device))
        assertTrue(sync.store.swapKeyring(vault, 1, noise, anyKept = false, maxBytes = Long.MAX_VALUE) is SwapResult.Swapped)
        // As its answer may be lost, it is asked again.
        repeat(2) {
            val answer = keep(body(listOf(device, joining), noise = noise))
            assertEquals(HttpStatusCode.NoContent, answer.status)
            assertEquals("\"2\"", answer.headers[HttpHeaders.ETag])
            assertEquals(encodeBase64Url(sha256(noise)), answer.headers[KEYRING_HASH])
            assertEquals(listOf(true, true, false), listOf(deviceToken, joiningToken, accomplice).map { sync.isLetIn(it) })
        }
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/vaults/$vault/keyring") { header(HttpHeaders.Authorization, "Bearer ${encodeBase64Url(deviceToken)}") }.status)
    }

    @Test
    fun streamsOfThoseWhoLeaveAndEveryMailboxAreClosed() = withServer { sync ->
        val leaving = randomId()
        sync.admit(leaving)
        val mailbox = randomId()
        assertTrue(sync.mailboxes.open(vault, device, mailbox))
        val (staysOpen, closes) = listOf(device, leaving).map { sync.changes.subscribe(vault, it) }
        assertEquals(HttpStatusCode.PreconditionFailed, keep(body(version = 2)).status)
        assertTrue("nothing is closed for nothing", sync.mailboxes.exists(mailbox) && !closes.closed)
        assertEquals(HttpStatusCode.NoContent, keep(body()).status)
        assertEquals(listOf(false, true), listOf(staysOpen.closed, closes.closed))
        assertFalse("whoever it let in is on no list", sync.mailboxes.exists(mailbox))
    }

    @Test
    fun aKeyringThatCameMeanwhileCutsNobodyOff() = withServer { sync ->
        val waiting = sync.admit()
        val second = fakeKeyring(vault, 2, previous = sha256(first), devices = listOf(device))
        sync.store.swapKeyring(vault, 1, second, anyKept = false, maxBytes = Long.MAX_VALUE)
        for (late in listOf(body(emptyList()), body(emptyList(), last = second), body(emptyList(), noise = first))) {
            assertEquals("keyring_changed", keep(late).also { assertEquals(HttpStatusCode.PreconditionFailed, it.status) }.code())
        }
        assertTrue(sync.isLetIn(deviceToken) && sync.isLetIn(waiting))
    }

    @Test
    fun theWordsAloneMayAskForIt() = withServer { sync ->
        val waiting = sync.admit()
        for (token in listOf(deviceToken, waiting)) assertEquals("forbidden", keep(body(), token).also { assertEquals(HttpStatusCode.Forbidden, it.status) }.code())
        assertEquals(HttpStatusCode.Forbidden, keep(body(), of = randomId()).status)
        assertEquals(HttpStatusCode.Unauthorized, keep(body(), newToken(random)).status)
        assertEquals("the words changed since they were shown", KeepResult.Refused, sync.store.keepOnly(vault, emptySet(), 1, sha256(first), null) { false })
        assertTrue(sync.isLetIn(deviceToken) && sync.isLetIn(waiting))
    }

    @Test
    fun aBodyOfAnyOtherFormChangesNothing() = withServer { sync ->
        val hash = encodeBase64Url(sha256(first))
        val wrong = listOf(
            "", "{}", """{"kept":[],"version":1}""", """{"kept":["short"],"version":1,"hash":"$hash"}""", """{"kept":[],"version":0,"hash":"$hash"}""", """{"kept":[],"version":1,"hash":"short"}""",
            """{"kept":[],"version":1,"hash":"$hash","noise":"short"}""", """{"kept":[],"version":1,"hash":"$hash","more":1}""", body(List(KeyringHeader.MAX_ENVELOPES + 1) { randomId() }),
        )
        for (one in wrong) assertEquals(one, "malformed", keep(one).also { assertEquals(one, HttpStatusCode.BadRequest, it.status) }.code())
        assertTrue(sync.isLetIn(deviceToken))
    }

    /** The keyring of the words cuts off whoever it does not name in the transaction that puts it in force: nobody comes in between the two. */
    @Test
    fun theKeyringOfTheWordsLeavesNoTokenToWhoeverItDoesNotNameEvenWhenItSetsNothingAside() = withServer { sync ->
        val waiting = sync.admit()
        val next = fakeKeyring(vault, 2, epoch = 2, previous = sha256(first), devices = listOf(device))
        assertTrue(sync.store.swapKeyring(vault, 1, next, anyKept = true, maxBytes = Long.MAX_VALUE) is SwapResult.Swapped)
        assertEquals(listOf(true, false), listOf(deviceToken, waiting).map { sync.isLetIn(it) })
    }
}
