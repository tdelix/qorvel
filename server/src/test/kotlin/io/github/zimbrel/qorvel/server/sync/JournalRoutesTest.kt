package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.qorvelServer
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.utils.io.writeFully
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.ByteBuffer
import java.security.SecureRandom
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The journal routes: append and read after a cursor. */
class JournalRoutesTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val random = SecureRandom()

    private class Vault(val store: SyncStore) {
        val id = randomId()
        val deviceToken = newToken(SecureRandom())
        val recoveryToken = newToken(SecureRandom())
        val first = fakeKeyring(id, 1)

        init {
            check(store.createVault(id, randomId(), sha256(recoveryToken), first, 1, sha256(deviceToken)) == CreateResult.Created)
        }

        val bearer get() = "Bearer ${encodeBase64Url(deviceToken)}"
        val recoveryBearer get() = "Bearer ${encodeBase64Url(recoveryToken)}"
    }

    private fun entry(id: String = randomId(), tier: Int = 256, epoch: Int = 1): ByteArray {
        val out = ByteBuffer.allocate(45 + tier + 16)
        out.put(1)
        out.putInt(epoch)
        out.put(unhex(id))
        out.put(ByteArray(24 + tier + 16).also(random::nextBytes))
        return out.array()
    }

    private fun withServer(quota: Long = SyncService.DEFAULT_QUOTA_BYTES, block: suspend ApplicationTestBuilder.(SyncStore) -> Unit) = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database)
            val sync = SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000), quotaBytes = quota)
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), sync = sync) }
                block(store)
            }
        }
    }

    private suspend fun ApplicationTestBuilder.append(vault: Vault, vararg entries: ByteArray, bearer: String? = vault.bearer, path: String = vault.id) =
        client.post("/api/v1/vaults/$path/entries") {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.Json)
            setBody("""{"entries":[${entries.joinToString(",") { "\"${encodeBase64Url(it)}\"" }}]}""")
        }

    private suspend fun ApplicationTestBuilder.read(vault: Vault, query: String = "", bearer: String? = vault.bearer) =
        client.get("/api/v1/vaults/${vault.id}/entries$query") { if (bearer != null) header(HttpHeaders.Authorization, bearer) }

    private suspend fun HttpResponse.obj() = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpResponse.entries() = obj()["entries"]!!.jsonArray.map { decodeBase64Url(it.jsonPrimitive.content)!! }

    private suspend fun HttpResponse.code() = obj()["code"]!!.jsonPrimitive.content

    @Test
    fun anAppendThenAReadGivesTheEntriesBackInOrderWithACursorToComeBackWith() = withServer { store ->
        val v = Vault(store)
        val empty = read(v)
        assertEquals(HttpStatusCode.OK, empty.status)
        assertEquals(JsonArray(emptyList()), empty.obj()["entries"])
        assertEquals(JsonNull, empty.obj()["snapshot"])
        assertEquals(false, empty.obj()["more"]!!.jsonPrimitive.boolean)
        val sent = (1..3).map { entry() }
        assertEquals(HttpStatusCode.OK, append(v, *sent.toTypedArray()).status)
        val page = read(v, "?after=${empty.obj()["cursor"]!!.jsonPrimitive.content}")
        assertEquals(sent.map(::hex), page.entries().map(::hex))
        val again = read(v, "?after=${page.obj()["cursor"]!!.jsonPrimitive.content}")
        assertTrue(again.entries().isEmpty())
    }

    @Test
    fun pagesAreCutByTheLimitAndTheCursorLeadsToTheNext() = withServer { store ->
        val v = Vault(store)
        val sent = (1..5).map { entry() }
        append(v, *sent.toTypedArray())
        val first = read(v, "?limit=2")
        assertEquals(2, first.entries().size)
        assertTrue(first.obj()["more"]!!.jsonPrimitive.boolean)
        val second = read(v, "?limit=2&after=${first.obj()["cursor"]!!.jsonPrimitive.content}")
        assertEquals(sent.drop(2).take(2).map(::hex), second.entries().map(::hex))
        val third = read(v, "?limit=2&after=${second.obj()["cursor"]!!.jsonPrimitive.content}")
        assertEquals(1, third.entries().size)
        assertEquals(false, third.obj()["more"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun aPageHoldsAtMost8MiBOfEntriesAndTheRestComesInTheNextOne() = withServer { store ->
        val v = Vault(store)
        // Twelve entries of about 1 MiB each, in two requests: a page of 500 of them would be 500 MiB.
        val sent = (1..12).map { entry(tier = 1_000_000) }
        sent.chunked(6).forEach { assertEquals(HttpStatusCode.OK, append(v, *it.toTypedArray()).status) }
        val first = read(v, "?limit=500")
        assertEquals(8, first.entries().size)
        assertTrue(first.obj()["more"]!!.jsonPrimitive.boolean)
        val second = read(v, "?limit=500&after=${first.obj()["cursor"]!!.jsonPrimitive.content}")
        assertEquals(4, second.entries().size)
        assertEquals(false, second.obj()["more"]!!.jsonPrimitive.boolean)
        assertEquals(sent.map(::hex), (first.entries() + second.entries()).map(::hex))
    }

    @Test
    fun aBodySentInChunksIsReadNoFurtherThanTheLimit() = withServer { store ->
        val v = Vault(store)
        val answer = client.post("/api/v1/vaults/${v.id}/entries") {
            header(HttpHeaders.Authorization, v.bearer)
            contentType(ContentType.Application.Json)
            setBody(object : io.ktor.http.content.OutgoingContent.WriteChannelContent() {
                override suspend fun writeTo(channel: io.ktor.utils.io.ByteWriteChannel) {
                    val piece = ByteArray(1_048_576) { 'x'.code.toByte() }
                    // Well past the limit: a server that read it all would hold it all.
                    runCatching { repeat(40) { channel.writeFully(piece); channel.flush() } }
                }
            })
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, answer.status)
        assertEquals("too_large", answer.code())
    }

    @Test
    fun aLimitOutOfRangeOrNotANumberIsMalformed() = withServer { store ->
        val v = Vault(store)
        listOf("0", "501", "-1", "x", "").forEach { read(v, "?limit=$it").let { r -> assertEquals(it, HttpStatusCode.BadRequest, r.status); assertEquals("malformed", r.code()) } }
        assertEquals(HttpStatusCode.OK, read(v, "?limit=500").status)
    }

    @Test
    fun aCursorThatIsNotOfThisJournalIsRefusedAlike() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        append(v, entry())
        append(other, *(1..10).map { entry() }.toTypedArray())
        val beyond = read(other).obj()["cursor"]!!.jsonPrimitive.content
        // A position of another vault, text, a negative number or something too long: all `cursor_invalid`, none says why.
        listOf(beyond, "1", store.cursorOf(v.id, 2), "abc", "-1", "1.5", "9".repeat(30), "a".repeat(65), "%201", "1%20").forEach {
            val r = read(v, "?after=$it")
            assertEquals(it, HttpStatusCode.BadRequest, r.status)
            assertEquals("cursor_invalid", r.code())
        }
    }

    @Test
    fun eachVaultCountsItsOwnPositionsFromOneAndACursorOfAnotherVaultGivesNothingOfIt() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        val mine = (1..3).map { entry() }
        append(other, *(1..5).map { entry() }.toTypedArray())
        val first = append(v, mine[0]).obj()["cursor"]!!.jsonPrimitive.content
        assertEquals("1", first.substringAfter('.'))
        append(v, mine[1], mine[2])
        val otherCursor = read(other).obj()["cursor"]!!.jsonPrimitive.content
        // The positions of the vault are 1, 2, 3 whatever the others wrote; the cursor of another vault is refused, past mine and within mine.
        listOf(otherCursor, store.cursorOf(other.id, 1)).forEach { assertEquals("cursor_invalid", read(v, "?after=$it").code()) }
        assertEquals(mine.drop(1).map(::hex), read(v, "?after=$first").entries().map(::hex))
        assertEquals("3", read(v).obj()["cursor"]!!.jsonPrimitive.content.substringAfter('.'))
    }

    @Test
    fun theSameBatchSentAgainIsNotStoredTwiceAndOtherBytesUnderAnIdentifierAreRefused() = withServer { store ->
        val v = Vault(store)
        val id = randomId()
        val a = entry(id)
        assertEquals(HttpStatusCode.OK, append(v, a).status)
        assertEquals(HttpStatusCode.OK, append(v, a).status)
        val fresh = entry()
        val clash = append(v, fresh, entry(id))
        assertEquals(HttpStatusCode.Conflict, clash.status)
        assertEquals("entry_exists", clash.code())
        val stored = read(v).entries()
        assertEquals(listOf(hex(a)), stored.map(::hex))
    }

    @Test
    fun anEmptyTooBigBadlyFramedOrBadlyEncodedBatchIsRefusedAndStoresNothing() = withServer { store ->
        val v = Vault(store)
        assertEquals("malformed", append(v).code())
        assertEquals("malformed", append(v, *(1..101).map { entry() }.toTypedArray()).code())
        assertEquals("malformed", append(v, entry(), "garbage".toByteArray()).code())
        assertEquals("malformed", append(v, entry().also { it[0] = 2 }).code())
        listOf("""{"entries":["!!!"]}""", """{"entries":"x"}""", """{}""", "not json", """{"entries":[1]}""", """{"entries":["AA"],"more":1}""").forEach {
            val r = client.post("/api/v1/vaults/${v.id}/entries") {
                header(HttpHeaders.Authorization, v.bearer)
                contentType(ContentType.Application.Json)
                setBody(it)
            }
            assertEquals(it, HttpStatusCode.BadRequest, r.status)
        }
        assertTrue(read(v).entries().isEmpty())
        assertEquals(HttpStatusCode.OK, append(v, *(1..100).map { entry() }.toTypedArray()).status)
        assertEquals(100, read(v, "?limit=500").entries().size)
    }

    @Test
    fun anEntryOverOneMebibyteIsTooLargeAndARequestOverTheCapIsTooLargeUnread() = withServer { store ->
        val v = Vault(store)
        val big = append(v, entry(tier = 1_048_576))
        assertEquals(HttpStatusCode.PayloadTooLarge, big.status)
        assertEquals("too_large", big.code())
        assertEquals(HttpStatusCode.OK, append(v, entry(tier = 1_048_576 - 61)).status)
        val huge = client.post("/api/v1/vaults/${v.id}/entries") {
            header(HttpHeaders.Authorization, v.bearer)
            contentType(ContentType.Application.Json)
            setBody("x".repeat(MAX_APPEND_BODY.toInt() + 1))
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, huge.status)
        assertEquals(1, read(v).entries().size)
    }

    @Test
    fun theQuotaRefusesWhatWouldPassItAndStoresNoneOfTheBatch() = withServer(quota = 1_500) { store ->
        val v = Vault(store)
        assertEquals(HttpStatusCode.OK, append(v, entry()).status)
        val over = append(v, entry(), entry(), entry(), entry())
        assertEquals(HttpStatusCode.PayloadTooLarge, over.status)
        assertEquals("quota_exceeded", over.code())
        assertEquals(1, read(v).entries().size)
        assertEquals(HttpStatusCode.OK, append(v, entry()).status)
    }

    @Test
    fun onlyADeviceOfTheVaultReadsOrAppends() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        append(v, entry())
        read(v, bearer = null).let { assertEquals(HttpStatusCode.Unauthorized, it.status); assertEquals("token_invalid", it.code()) }
        append(v, entry(), bearer = null).let { assertEquals(HttpStatusCode.Unauthorized, it.status) }
        // The recovery token is for the recovery routes; a token or a vault of someone else is told alike.
        listOf(v.recoveryBearer, other.bearer).forEach {
            assertEquals(HttpStatusCode.Forbidden, read(v, bearer = it).status)
            assertEquals(HttpStatusCode.Forbidden, append(v, entry(), bearer = it).status)
        }
        assertEquals(HttpStatusCode.Forbidden, append(v, entry(), path = randomId()).status)
        assertEquals(1, read(v).entries().size)
    }

    @Test
    fun aRevokedDeviceReadsNothingMore() = withServer { store ->
        val v = Vault(store)
        val device = randomId()
        val token = newToken(SecureRandom())
        store.addDevice(v.id, device, sha256(token))
        val bearer = "Bearer ${encodeBase64Url(token)}"
        assertEquals(HttpStatusCode.OK, read(v, bearer = bearer).status)
        store.revokeDevice(v.id, device)
        assertEquals(HttpStatusCode.Unauthorized, read(v, bearer = bearer).status)
    }

    @Test
    fun anEntryOfAnOlderEpochThanTheKeyringInForceIsRefusedWhateverWasStoredBefore() = withServer { store ->
        val v = Vault(store)
        val old = entry(epoch = 1)
        assertEquals(HttpStatusCode.OK, append(v, old).status)
        val next = fakeKeyring(v.id, 2, epoch = 2, previous = sha256(v.first))
        assertTrue(store.swapKeyring(v.id, 1, next, anyKept = false, maxBytes = Long.MAX_VALUE) is SwapResult.Swapped)

        // sealed before the change of key and sent after it
        val late = append(v, entry(epoch = 1))
        assertEquals(HttpStatusCode.Conflict, late.status)
        assertEquals("epoch_older", late.code())
        // a batch is all or none
        val mixed = append(v, entry(epoch = 2), entry(epoch = 1))
        assertEquals("epoch_older", mixed.code())
        assertEquals("only what was there before", 1, read(v).obj()["entries"]!!.jsonArray.size)
        // what was stored stays readable and may be sent again, with no second copy, alone or with a new entry
        assertEquals(HttpStatusCode.OK, append(v, old).status)
        assertEquals(HttpStatusCode.OK, append(v, old, entry(epoch = 2)).status)
        assertEquals(2, read(v).obj()["entries"]!!.jsonArray.size)
    }

    @Test
    fun anEntryOfALaterEpochThanTheKeyringInForceIsRefusedUntilThatKeyringIsThere() = withServer { store ->
        val v = Vault(store)
        val later = entry(epoch = 2)
        // -1 is written as the last epoch there is
        for (refused in listOf(append(v, later), append(v, entry(epoch = -1)), append(v, entry(epoch = 1), later))) {
            assertEquals(HttpStatusCode.Conflict, refused.status)
            assertEquals("epoch_newer", refused.code())
        }
        assertEquals("a batch is all or none", 0, read(v).obj()["entries"]!!.jsonArray.size)
        // whoever changes the key puts the keyring there first: the others may not have read it yet, their entries come as they were
        val next = fakeKeyring(v.id, 2, epoch = 2, previous = sha256(v.first))
        assertTrue(store.swapKeyring(v.id, 1, next, anyKept = false, maxBytes = Long.MAX_VALUE) is SwapResult.Swapped)
        assertEquals(HttpStatusCode.OK, append(v, later).status)
        assertEquals("epoch_older", append(v, entry(epoch = 1)).code())
        assertEquals(1, read(v).obj()["entries"]!!.jsonArray.size)
    }

    @Test
    fun aNewVersionOfTheKeyringInTheSameEpochRefusesNothing() = withServer { store ->
        val v = Vault(store)
        val next = fakeKeyring(v.id, 2, epoch = 1, previous = sha256(v.first))
        assertTrue(store.swapKeyring(v.id, 1, next, anyKept = false, maxBytes = Long.MAX_VALUE) is SwapResult.Swapped)
        assertEquals(HttpStatusCode.OK, append(v, entry(epoch = 1)).status)
    }
}
