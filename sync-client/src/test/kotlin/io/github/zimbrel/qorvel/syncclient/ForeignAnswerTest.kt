package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.core.vault.VaultCreation
import io.github.zimbrel.qorvel.spec.store.Sealed
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.route
import io.ktor.server.testing.TestApplication
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What stands in front of a storage, or in its place, may answer for it: a proxy that lets the house in alone, a hotel that asks to sign in, any other site. */
class ForeignAnswerTest {
    @get:Rule
    val testServer = TestServers()

    private var asked = 0
    private var says: suspend ApplicationCall.() -> Unit = { page(HttpStatusCode.Forbidden) }
    private val address = TestApplication {
        routing {
            route("{path...}") {
                handle {
                    asked++
                    call.says()
                }
            }
        }
    }
    private val time = TestTimeSource()
    private val pace = StoragePace(time)
    private val vault = Sealed.id()
    private val token = ByteArray(32)
    private val recovery = HttpRecoveryStorage(address.client, ORIGIN, pace = pace)
    private val journal = HttpJournalStorage(address.client, ORIGIN, vault, "token", pace = pace)

    @After
    fun stop() = runBlocking { address.stop() }

    private fun real(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(30_000) { block() } }

    private suspend fun create(storage: HttpRecoveryStorage = recovery) = storage.createVault("not that of the server", vault, Sealed.id(), token, byteArrayOf(1))

    @Test
    fun aRefusalOfAnotherIsNoRefusalOfTheCode() = real {
        for (status in listOf(HttpStatusCode.Forbidden, HttpStatusCode.Unauthorized, HttpStatusCode.NotFound, HttpStatusCode.Conflict, HttpStatusCode.OK, HttpStatusCode.Created)) {
            says = { page(status) }
            assertEquals("$status", VaultCreation.NotAStorage, create(HttpRecoveryStorage(address.client, ORIGIN)))
        }
        says = { respond(HttpStatusCode.Forbidden) }
        assertEquals("it says nothing", VaultCreation.NotAStorage, create(HttpRecoveryStorage(address.client, ORIGIN)))
        says = { response.header(HttpHeaders.Location, "/sign-in"); respond(HttpStatusCode.Found) }
        assertEquals("it sends elsewhere", VaultCreation.NotAStorage, create(HttpRecoveryStorage(address.client, ORIGIN)))
    }

    @Test
    fun aProxyWhoseStorageIsDownIsAStorageThatDoesNotAnswer() = real {
        says = { page(HttpStatusCode.BadGateway) }
        repeat(10) {
            val failure = runCatching { create() }.exceptionOrNull() as SyncHttpException
            assertEquals(502 to false, failure.status to failure.isForeign)
        }
        assertEquals(10, asked)
    }

    @Test
    fun theCodeThatTheStorageRefusesIsToldSo() = real {
        val server = testServer()
        assertEquals(VaultCreation.CodeRefused, create(HttpRecoveryStorage(server.client, ORIGIN)))
    }

    @Test
    fun whatAnotherAnswersSaysNothingOfTheVault() = real {
        for (status in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.NotFound, HttpStatusCode.Forbidden)) {
            says = { page(status) }
            fun storage() = HttpRecoveryStorage(address.client, ORIGIN)
            val requests = listOf<suspend () -> Any?>(
                { storage().findVault(token) }, { storage().keyring(vault, "token", 1) }, { storage().snapshots(vault, "token") },
                { storage().addDevice(vault, Sealed.id(), token) }, { storage().keepOnly(vault, emptySet(), 1, token, null, token) }, { storage().changeCode(vault, 1, token, token, token) },
            )
            requests.forEachIndexed { index, request ->
                val failure = runCatching { request() }.exceptionOrNull()
                assertTrue("$status $index: $failure", failure is SyncHttpException && failure.status == 0 && failure.code == "unreachable")
            }
        }
    }

    /** A server of before a route knows nothing of it, and says so without a word. */
    @Test
    fun aStorageThatIsTooOldIsAStorageStill() = real {
        says = { respond(HttpStatusCode.NotFound) }
        assertEquals(emptyList<Any>(), journal.snapshots().all)
        assertNull(journal.readAttachment(Sealed.id()))
        assertEquals(2, asked)
    }

    @Test
    fun theEngineIsToldToLeaveItAloneAndTheTokenIsNotRefused() = real {
        says = { page(HttpStatusCode.Unauthorized) }
        repeat(20) {
            val failure = runCatching { journal.keyring() }.exceptionOrNull() as StorageException
            assertEquals(false, failure.isTokenRefused)
            assertEquals(15.minutes, failure.retryAfter)
        }
        assertEquals("one request for the twenty", 1, asked)
        assertNull("its clock is not that of the storage", journal.lastContact)
        time += 15.minutes
        runCatching { journal.keyring() }
        assertEquals(2, asked)
    }

    @Test
    fun theChangesAreNotListenedToMeanwhileAndAreAtOnceOnAnotherNetwork() = real {
        says = { page(HttpStatusCode.OK) }
        val heard = async { HttpSyncStore(address.client, ORIGIN, vault, "token", reconnectMillis = 10, pace = pace).changes().first() }
        delay(1_000)
        assertEquals("a page is no stream", 1, asked)
        runCatching { journal.keyring() }
        assertEquals("it is one and the same address", 1, asked)
        says = { respondText("event: entries\ndata: {}\n\n", ContentType.Text.EventStream) }
        pace.askAgain()
        assertEquals(Change.Resumed, heard.await())
    }

    @Test
    fun theEngineHasItAskedAtOnceFiveTimesAtMostAndHearsThatTheStorageIsBack() = real {
        says = { page(HttpStatusCode.Forbidden) }
        var back = 0
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { journal.answersAgain.collect { back++ } }
        repeat(20) {
            journal.askAgain()
            runCatching { journal.keyring() }
        }
        assertEquals(5, asked)
        assertEquals(0, back)
        time += 10.minutes
        says = { respond(HttpStatusCode.NotFound) }
        journal.askAgain()
        repeat(3) { journal.snapshots() }
        withTimeout(5.seconds) { while (back == 0) delay(10) }
        assertEquals("the first answer alone is news", 1, back)
        listening.cancel()
    }

    @Test
    fun whoeverCreatesAVaultAgainAsksAgainFiveTimesAtMost() = real {
        repeat(20) { assertEquals(VaultCreation.NotAStorage, create()) }
        assertEquals(5, asked)
        time += 10.minutes
        create()
        assertEquals(6, asked)
    }

    /** Whoever changes the words waits as well, and may be on the right network by the next try. */
    @Test
    fun aChangeOfTheWordsAsksAgainFiveTimesAtMost() = real {
        val requests = listOf<suspend () -> Any?>({ recovery.keepOnly(vault, emptySet(), 1, token, null, token) }, { recovery.changeCode(vault, 1, token, token, token) })
        repeat(10) { time -> assertTrue("$time", (runCatching { requests[time % 2]() }.exceptionOrNull() as SyncHttpException).isForeign) }
        assertEquals(5, asked)
    }

    @Test
    fun aPairingIsRefusedAndNotAskedAgain() = real {
        says = { page(HttpStatusCode.NotFound) }
        val pairing = PairingClient(address.client, ORIGIN, pollMillis = 10, pace = pace)
        val failure = runCatching { pairing.waitSlot("mailbox", PairingSlot.Response) }.exceptionOrNull()
        assertTrue("$failure", failure is PairingRefused)
        assertEquals(1, asked)
    }

    /** The user asks for a code: the storage that was left alone is asked at once. */
    @Test
    fun aCodeThatTheUserAsksForIsAskedOfAStorageThatWasLeftAlone() = real {
        says = { page(HttpStatusCode.Forbidden) }
        val host = HttpHostStorage(address.client, ORIGIN, vault, "token", pace)
        repeat(2) { runCatching { host.open("mailbox") } }
        assertEquals(2, asked)
    }

    /** Each yes is one more request, and no proxy is given more to refuse for that. */
    @Test
    fun aYesThatIsSaidAgainIsAskedAtOnceAsFarAsTheRefusalsAllowIt() = real {
        val host = HttpHostStorage(address.client, ORIGIN, vault, "token", pace)
        runCatching { host.isOpen("mailbox") }
        runCatching { host.isOpen("mailbox") }
        assertEquals(1, asked)
        repeat(10) {
            host.askAgain()
            runCatching { host.isOpen("mailbox") }
        }
        assertEquals(5, asked)
    }

    /** Nothing that the user does brings the next code closer. */
    @Test
    fun aCodeThatCannotBeAskedForYetSaysWhen() = real {
        val host = HttpHostStorage(address.client, ORIGIN, vault, "token", pace)
        repeat(4) { assertTrue(runCatching { host.open("mailbox") }.exceptionOrNull() is PairingRefused) }
        repeat(2) { assertEquals(10.minutes, (runCatching { host.open("mailbox") }.exceptionOrNull() as StorageException).retryAfter) }
        time += 9.minutes
        assertEquals(1.minutes, (runCatching { host.open("mailbox") }.exceptionOrNull() as StorageException).retryAfter)
        assertEquals(5, asked)
    }

    private companion object {
        const val ORIGIN = "http://localhost"

        suspend fun ApplicationCall.page(status: HttpStatusCode) = respondText("<html><body>openresty</body></html>", ContentType.Text.Html, status)
    }
}
