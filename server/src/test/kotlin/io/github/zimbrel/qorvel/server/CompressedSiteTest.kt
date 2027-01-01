package io.github.zimbrel.qorvel.server

import io.github.zimbrel.qorvel.server.sync.CreateResult
import io.github.zimbrel.qorvel.server.sync.FailureLimiter
import io.github.zimbrel.qorvel.server.sync.SyncDatabase
import io.github.zimbrel.qorvel.server.sync.SyncService
import io.github.zimbrel.qorvel.server.sync.SyncStore
import io.github.zimbrel.qorvel.server.sync.TempDirectories
import io.github.zimbrel.qorvel.server.sync.encodeBase64Url
import io.github.zimbrel.qorvel.server.sync.fakeKeyring
import io.github.zimbrel.qorvel.server.sync.newToken
import io.github.zimbrel.qorvel.server.sync.randomId
import io.github.zimbrel.qorvel.server.sync.sha256
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.security.SecureRandom
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The files of the site as a browser takes them. `long.js` has its two compressed copies beside it, `app.js` has none. */
class CompressedSiteTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private fun site(block: suspend ApplicationTestBuilder.() -> Unit) = runTest {
        testApplication {
            application { qorvelServer(setOf(ServerModule.Web)) }
            block()
        }
    }

    private suspend fun ApplicationTestBuilder.ask(path: String, encodings: String?, tag: String? = null): HttpResponse = client.get(path) {
        encodings?.let { header(HttpHeaders.AcceptEncoding, it) }
        tag?.let { header(HttpHeaders.IfNoneMatch, it) }
    }

    private fun resource(name: String): ByteArray = checkNotNull(javaClass.getResource("/web/$name")) { name }.readBytes()

    private suspend fun HttpResponse.assertIs(name: String, encoding: String?) {
        assertEquals(HttpStatusCode.OK, status)
        assertEquals(encoding, headers[HttpHeaders.ContentEncoding])
        assertArrayEquals(resource(name), bodyAsBytes())
    }

    @Test
    fun aBrowserThatTakesBrotliGetsIt() = site {
        ask("/long.js", "gzip, deflate, br, zstd").assertIs("long.js.br", "br")
    }

    @Test
    fun aBrowserThatTakesGzipAloneGetsIt() = site {
        ask("/long.js", "gzip, deflate").assertIs("long.js.gz", "gzip")
    }

    @Test
    fun aBrowserThatTakesNeitherGetsTheFileItself() = site {
        listOf(null, "identity", "deflate", "br;q=0, gzip;q=0").forEach { ask("/long.js", it).assertIs("long.js", null) }
    }

    @Test
    fun aFileWithoutCopiesGoesOutAsItIs() = site {
        ask("/app.js", "br, gzip").assertIs("app.js", null)
    }

    @Test
    fun aCopyHasTheTypeOfItsFileAndItsOwnLength() = site {
        mapOf("br" to "long.js.br", "gzip" to "long.js.gz", "identity" to "long.js").forEach { (encoding, name) ->
            val answers = listOf(ask("/long.js", encoding), client.head("/long.js") { header(HttpHeaders.AcceptEncoding, encoding) })
            answers.forEach {
                assertEquals(name, "text/javascript", it.headers[HttpHeaders.ContentType]?.substringBefore(';'))
                assertEquals(name, resource(name).size.toString(), it.headers[HttpHeaders.ContentLength])
            }
        }
    }

    @Test
    fun aCacheIsToldThatTheAnswerDependsOnWhatTheBrowserTakes() = site {
        listOf("br", "gzip", null).forEach { encoding ->
            listOf("/long.js", "/app.js", "/").forEach { path -> assertVaries(ask(path, encoding)) }
        }
        assertVaries(ask("/long.js", "br", tagOf("br")))
    }

    private fun assertVaries(answer: HttpResponse) =
        assertEquals(setOf(HttpHeaders.AcceptEncoding), answer.headers.getAll(HttpHeaders.Vary).orEmpty().toSet())

    private suspend fun ApplicationTestBuilder.tagOf(encoding: String): String = checkNotNull(ask("/long.js", encoding).headers[HttpHeaders.ETag])

    @Test
    fun eachCopyHasATagOfItsOwnThatStays() = site {
        val tags = listOf("br", "gzip", "identity").map { tagOf(it) }
        assertEquals(3, tags.toSet().size)
        assertTrue("$tags", tags.all { it.startsWith("\"") && it.endsWith("\"") })
        assertEquals(tags, listOf("br", "gzip", "identity").map { tagOf(it) })
    }

    @Test
    fun aBrowserThatHoldsTheCopyIsNotSentItAgain() = site {
        val kept = ask("/long.js", "br", tagOf("br"))
        assertEquals(HttpStatusCode.NotModified, kept.status)
        assertEquals(tagOf("br"), kept.headers[HttpHeaders.ETag])
        assertEquals(0, kept.bodyAsBytes().size)
    }

    @Test
    fun theTagOfAnotherCopyIsNoAnswer() = site {
        ask("/long.js", "gzip", tagOf("br")).assertIs("long.js.gz", "gzip")
    }

    /** Its name says what is in it: another content has another name. */
    @Test
    fun aFileNamedAfterItsContentIsKeptForGoodAndAnyOtherIsAskedForEachTime() = site {
        val kept = "public, max-age=31536000, immutable"
        listOf(null, "br").forEach { encoding ->
            assertEquals(kept, ask("/assets/named-gw-SlnET.js", encoding).headers[HttpHeaders.CacheControl])
            listOf("/", "/index.html", "/app.js", "/long.js", "/assets/other.js").forEach { path ->
                assertEquals(path, "no-cache", ask(path, encoding).headers[HttpHeaders.CacheControl])
            }
        }
        assertEquals("no-cache", ask("/long.js", "br", tagOf("br")).headers[HttpHeaders.CacheControl])
        assertNull("what is not there is not kept", ask("/assets/gone-12345678.js", null).headers[HttpHeaders.CacheControl])
    }

    /** That of the build, or the one that every file has in a jar made to be always the same: it says nothing of the file. */
    @Test
    fun noFileIsDated() = site {
        listOf("/", "/app.js", "/long.js", "/assets/named-gw-SlnET.js").forEach { path ->
            listOf(null, "br").forEach { assertNull(path, ask(path, it).headers[HttpHeaders.LastModified]) }
        }
    }

    /** The keyring has a tag too, and the site beside it must not change a word of what comes out of a vault. */
    @Test
    fun theAnswersOfAVaultStayAsTheyAre() = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database)
            val vault = randomId()
            val token = newToken(SecureRandom())
            val keyring = fakeKeyring(vault, 1)
            assertEquals(CreateResult.Created, store.createVault(vault, randomId(), ByteArray(32), keyring, 1, sha256(token)))
            testApplication {
                application {
                    qorvelServer(setOf(ServerModule.Web, ServerModule.Sync), sync = SyncService(store, ByteArray(32), FailureLimiter(10, 60_000)))
                }
                val answer = client.get("/api/v1/vaults/$vault/keyring") {
                    header(HttpHeaders.Authorization, "Bearer ${encodeBase64Url(token)}")
                    header(HttpHeaders.AcceptEncoding, "br, gzip")
                    header(HttpHeaders.IfNoneMatch, "\"1\"")
                }
                assertEquals(HttpStatusCode.OK, answer.status)
                assertNull(answer.headers[HttpHeaders.ContentEncoding])
                assertNull(answer.headers[HttpHeaders.Vary])
                assertEquals("\"1\"", answer.headers[HttpHeaders.ETag])
                assertArrayEquals(keyring, answer.bodyAsBytes())
            }
        }
    }
}
