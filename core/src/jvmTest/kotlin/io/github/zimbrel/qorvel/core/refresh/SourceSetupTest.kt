package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.model.Subscription
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.EntryError
import io.github.zimbrel.qorvel.core.sources.InvalidEntry
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.stalker.StalkerException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Connection test, then storage, from a local server to a real vault. Fictive values only. */
class SourceSetupTest {

    private val server = MockWebServer()
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
    private val driver = inMemoryDriver()
    private val clock = FixedClock(FIXED_INSTANT)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val registry = SourceRegistry(SourceStore(createDatabase(driver), clock), vault, io)
    private val setup = SourceSetup(registry, SourceReaders(net, Path("unused"), clock, io))

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
        driver.close()
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60.seconds) { body() } }

    /** Answers by path; 404 for the paths that are not given. */
    private fun serve(vararg answers: Pair<String, () -> MockResponse>) {
        val byPath = answers.toMap()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = byPath[request.url.encodedPath]?.invoke() ?: MockResponse(code = 404)
        }
    }

    private fun text(body: String): () -> MockResponse = { MockResponse(body = body) }
    private fun status(code: Int): () -> MockResponse = { MockResponse(code = code) }
    private fun resource(name: String) = text(checkNotNull(javaClass.getResource("/$name")) { name }.readText())

    /** A portal that opens its session, unless [refuses]. */
    private fun portal(refuses: Boolean = false): () -> MockResponse {
        var asked = 0
        return {
            val name = if (refuses) "handshake_without_token.json" else if (asked++ == 0) "handshake.json" else "profile.json"
            resource("stalker/$name")()
        }
    }

    private fun address(path: String) = server.url(path).toString()
    private fun xtream() = SourceEntry.Xtream(address("/panel/"), "fictuser", "fictpass")
    private fun link() = SourceEntry.M3u(address("/panel/get.php?username=fictuser&password=fictpass"))
    private fun stalker() = SourceEntry.Stalker(address("/"), MAC, "")

    private suspend fun secretsOf(id: String) = checkNotNull(registry.open(id)).secrets?.fields()
    private suspend fun assertNothingStored() {
        assertEquals(emptyList(), registry.all())
        assertEquals(emptySet(), vault.knownValues())
    }

    private fun paths() = List(server.requestCount) { server.takeRequest().url.encodedPath }

    // --- Xtream

    @Test
    fun anAcceptedXtreamAccountIsStoredWithItsPrefixAndItsSecretsByField() = test {
        serve("/panel/player_api.php" to resource("xtream/user_info_active.json"))

        val id = setup.add(xtream())

        val source = registry.all().single()
        assertEquals(id, source.id)
        assertEquals(SourceType.XTREAM, source.type)
        assertEquals(server.hostName, source.name)
        assertEquals(address("/panel"), source.address()?.url)
        assertEquals("fictuser", vault.get(SecretField.USERNAME.keyOf(id)))
        assertEquals("fictpass", vault.get(SecretField.PASSWORD.keyOf(id)))
    }

    @Test
    fun aRefusedOrExpiredXtreamAccountIsNotStored() = test {
        serve("/panel/player_api.php" to resource("xtream/user_info_refused.json"))
        assertFailsWith<XtreamException.AuthRefused> { setup.add(xtream()) }
        serve("/panel/player_api.php" to resource("xtream/user_info_expired_status.json"))
        assertFailsWith<XtreamException.AccountExpired> { setup.add(xtream()) }
        assertNothingStored()
    }

    /** The account is read before a list is asked again: what it tells of its end is kept, an expiry too. */
    @Test
    fun checkingAnAccountKeepsTheEndOfItsSubscription() = test {
        serve("/panel/player_api.php" to resource("xtream/user_info_active.json"))
        val id = setup.add(xtream())

        setup.checkAccount(registry.open(id)!!)
        assertEquals(Subscription.ENDS to 1_830_297_600_000L, subscriptionOf(id))

        serve("/panel/player_api.php" to resource("xtream/user_info_expired_status.json"))
        assertFailsWith<XtreamException.AccountExpired> { setup.checkAccount(registry.open(id)!!) }
        assertEquals(Subscription.EXPIRED to 1_767_225_600_000L, subscriptionOf(id))

        // Not read: what was known stays.
        serve("/panel/player_api.php" to status(500))
        assertFailsWith<NetException.HttpStatus> { setup.checkAccount(registry.open(id)!!) }
        assertEquals(Subscription.EXPIRED to 1_767_225_600_000L, subscriptionOf(id))
    }

    private suspend fun subscriptionOf(id: String) = registry.open(id)!!.source.let { it.subscription to it.subscription_end }

    @Test
    fun theSameSourceAddedTwiceMakesTwoSources() = test {
        serve("/panel/player_api.php" to resource("xtream/user_info_active.json"))
        assertNotEquals(setup.add(xtream()), setup.add(xtream()))
        assertEquals(2, registry.all().size)
    }

    // --- get.php link

    @Test
    fun aLinkWhoseProviderHasNoXtreamApiIsKeptAsAList() = test {
        listOf(status(404), text("<html>not here</html>"), text("{}")).forEach { answer ->
            serve("/panel/player_api.php" to answer)
            val id = setup.add(link())

            val source = checkNotNull(registry.open(id))
            assertEquals(SourceType.M3U, source.source.type)
            assertEquals(address("/").removeSuffix("/"), source.source.address()?.url)
            assertEquals(mapOf(SecretField.LIST_URL to link().url), source.secrets?.fields())
        }
    }

    @Test
    fun aLinkRefusedExpiredOrUnreachableIsNotKeptAsAList() = test {
        serve("/panel/player_api.php" to status(403))
        assertFailsWith<XtreamException.AuthRefused> { setup.add(link()) }
        serve("/panel/player_api.php" to resource("xtream/user_info_expired_date.json"))
        assertFailsWith<XtreamException.AccountExpired> { setup.add(link()) }
        serve("/panel/player_api.php" to status(500))
        assertFailsWith<NetException.HttpStatus> { setup.add(link()) }
        server.close()
        assertFailsWith<NetException.Transport> { setup.add(link()) }
        assertNothingStored()
    }

    @Test
    fun anXtreamEntryWithoutALinkNeverBecomesAList() = test {
        serve()
        assertEquals(404, assertFailsWith<NetException.HttpStatus> { setup.add(xtream()) }.code)
        assertNothingStored()
    }

    // --- M3U

    @Test
    fun aListIsStoredWithoutAnyRequest() = test {
        val entry = SourceEntry.M3u(address("/secret/list.m3u"))
        val id = setup.add(entry)
        assertEquals(0, server.requestCount)
        assertEquals("", registry.all().single().base_path)
        assertEquals(mapOf(SecretField.LIST_URL to entry.url), secretsOf(id))
    }

    @Test
    fun theDebugExtraFindsTheSourceOfTheSameAddressAgain() = test {
        val first = setup.addOrReuse(SourceEntry.M3u(address("/a.m3u")))
        assertEquals(AddedSource(first.id, isNew = true), first)
        assertEquals(AddedSource(first.id, isNew = false), setup.addOrReuse(SourceEntry.M3u(address("/a.m3u"))))
        assertTrue(setup.addOrReuse(SourceEntry.M3u(address("/b.m3u"))).isNew)
    }

    // --- Stalker

    @Test
    fun theFirstPortalAddressThatGivesATokenIsStored() = test {
        serve("/portal.php" to portal())

        val id = setup.add(stalker())

        assertEquals(address("/portal.php"), registry.all().single().address()?.url)
        assertEquals(mapOf(SecretField.MAC to MAC, SecretField.SERIAL_NUMBER to ""), secretsOf(id))
        assertEquals(listOf("/stalker_portal/server/load.php", "/portal.php", "/portal.php"), paths())
    }

    @Test
    fun theMostTellingFailureOfThePortalAddressesComesOut() = test {
        val html = text("<html>home</html>")
        serve("/portal.php" to portal(refuses = true))
        assertFailsWith<StalkerException.AuthRefused> { setup.add(stalker()) }
        serve("/stalker_portal/server/load.php" to portal(refuses = true))
        assertFailsWith<StalkerException.AuthRefused> { setup.add(stalker()) }
        serve("/stalker_portal/server/load.php" to portal(refuses = true), "/portal.php" to html)
        assertFailsWith<StalkerException.AuthRefused> { setup.add(stalker()) }
        serve("/stalker_portal/server/load.php" to html)
        assertFailsWith<StalkerException.InvalidResponse> { setup.add(stalker()) }
        serve("/portal.php" to html)
        assertFailsWith<StalkerException.InvalidResponse> { setup.add(stalker()) }
        serve()
        assertFailsWith<NetException.HttpStatus> { setup.add(stalker()) }
        assertNothingStored()
    }

    @Test
    fun anUnreachablePortalIsAskedOnce() = test {
        serve(
            "/stalker_portal/server/load.php" to { MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() },
            "/portal.php" to portal(),
        )
        assertFailsWith<NetException.Transport> { setup.add(stalker()) }
        assertTrue("/portal.php" !in paths())
        assertNothingStored()
    }

    @Test
    fun aPortalTooSlowToAnswerIsAskedOnce() = test {
        serve(
            "/stalker_portal/server/load.php" to { MockResponse.Builder().headersDelay(5, TimeUnit.SECONDS).build() },
            "/portal.php" to portal(),
        )
        val hurried = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0", readTimeout = 500.milliseconds), Dispatchers.IO)
        try {
            assertFailsWith<NetException> { SourceSetup(registry, SourceReaders(hurried, Path("unused"), clock, io)).add(stalker()) }
        } finally {
            hurried.close()
        }
        assertTrue("/portal.php" !in paths())
        assertNothingStored()
    }

    // --- secrets asked again

    @Test
    fun newSecretsAreTriedBeforeTheyReplaceTheOldOnes() = test {
        serve("/panel/player_api.php" to resource("xtream/user_info_active.json"))
        val id = setup.add(xtream())
        val again = SourceEntry.Xtream("", "fictuser2", "fictpass2")

        serve("/panel/player_api.php" to resource("xtream/user_info_refused.json"))
        assertFailsWith<XtreamException.AuthRefused> { setup.renewSecrets(id, again) }
        assertEquals("fictuser", secretsOf(id)?.get(SecretField.USERNAME))

        serve("/panel/player_api.php" to resource("xtream/user_info_active.json"))
        setup.renewSecrets(id, again)
        assertEquals("fictuser2", secretsOf(id)?.get(SecretField.USERNAME))
        assertEquals(address("/panel"), registry.all().single().address()?.url)
    }

    @Test
    fun theNewAddressOfAListMovesItsHostAndALinkStaysAList() = test {
        val id = setup.add(SourceEntry.M3u(address("/a.m3u")))
        val link = "http://moved.invalid/get.php?username=fictuser&password=fictpass"

        setup.renewSecrets(id, SourceEntry.M3u(link))

        val source = checkNotNull(registry.open(id))
        assertEquals("moved.invalid", source.source.host)
        assertEquals("moved.invalid", source.source.name, "named after its host, it follows it")
        assertEquals(mapOf(SecretField.LIST_URL to link), source.secrets?.fields())
    }

    /** Its server and its account at once, tried first; a source of another type is another source. */
    @Test
    fun aSourceMovesToAnotherServerOnceItAccepted() = test {
        serve("/panel/player_api.php" to resource("xtream/user_info_active.json"), "/new/player_api.php" to text("""{"user_info":{"auth":0}}"""))
        val id = setup.add(xtream())
        registry.update(id, "Mine", checkNotNull(registry.open(id)).source.address(), null)
        val before = checkNotNull(registry.open(id)).source
        val moved = SourceEntry.Xtream(address("/new"), "otheruser", "otherpass")
        assertFailsWith<XtreamException.AuthRefused> { setup.move(id, moved) }
        assertEquals(before, checkNotNull(registry.open(id)).source)

        serve("/new/player_api.php" to resource("xtream/user_info_active.json"))
        setup.move(id, moved)
        val after = checkNotNull(registry.open(id)).source
        assertEquals("Mine" to "/new", after.name to after.base_path)
        assertEquals(setOf("otheruser", "otherpass"), secretsOf(id)?.values?.toSet())
        assertEquals(1, registry.all().size)

        serve("/list/get.php" to text("#EXTM3U"))
        assertFailsWith<XtreamException.InvalidResponse> { setup.move(id, SourceEntry.Xtream(address("/list/get.php?username=fictuser&password=fictpass"), "", "")) }
        assertEquals(after, checkNotNull(registry.open(id)).source)
    }

    @Test
    fun renewingAStalkerPortalKeepsItsApiAddress() = test {
        serve("/portal.php" to portal())
        val id = setup.add(stalker())
        serve("/portal.php" to portal())
        setup.renewSecrets(id, SourceEntry.Stalker("", MAC, "fictserial"))
        assertEquals("fictserial", secretsOf(id)?.get(SecretField.SERIAL_NUMBER))
        assertEquals(address("/portal.php"), registry.all().single().address()?.url)

        assertEquals(EntryError.MAC, assertFailsWith<InvalidEntry> { setup.renewSecrets(id, SourceEntry.Stalker("", "zz", "")) }.error)
    }

    // --- the name the user gives

    @Test
    fun aGivenNameIsStoredTrimmedAndCutAndAnEmptyOneGivesTheHost() = test {
        fun nameOf(name: String?) = suspend { checkNotNull(registry.open(setup.add(SourceEntry.M3u(address("/a.m3u")), name))).source.name }
        assertEquals("Salon", nameOf("  Salon  ")())
        assertEquals("x".repeat(100), nameOf("x".repeat(120))())
        listOf(null, "", "   ").forEach { assertEquals(server.hostName, nameOf(it)()) }
    }

    @Test
    fun aNameGivenByTheUserStaysWhenItsSourceMovesAndTheHostsNameFollows() = test {
        val named = setup.add(SourceEntry.M3u(address("/a.m3u")), "Salon")
        val unnamed = setup.add(SourceEntry.M3u(address("/b.m3u")))
        setup.move(named, SourceEntry.M3u("http://moved.invalid/a.m3u"))
        setup.move(unnamed, SourceEntry.M3u("http://moved.invalid/b.m3u"))
        assertEquals("Salon", checkNotNull(registry.open(named)).source.name)
        assertEquals("moved.invalid", checkNotNull(registry.open(unnamed)).source.name)
    }

    @Test
    fun aSourceFoundAgainKeepsItsName() = test {
        val first = setup.addOrReuse(SourceEntry.M3u(address("/a.m3u")), "Salon")
        assertEquals(AddedSource(first.id, isNew = false), setup.addOrReuse(SourceEntry.M3u(address("/a.m3u")), "Autre"))
        assertEquals(listOf("Salon"), registry.all().map { it.name })
    }

    /** It is shown in clear: neither kept with the secrets nor sent anywhere. */
    @Test
    fun theNameStaysOutOfTheVaultAndAsksNothing() = test {
        setup.add(SourceEntry.M3u(address("/a.m3u")), "Salon")
        assertTrue("Salon" !in vault.knownValues())
        assertEquals(0, server.requestCount)
    }

    private companion object {
        const val MAC = "00:1A:79:0F:1C:7E"
    }
}
