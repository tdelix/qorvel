package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.TwinMerge
import io.github.zimbrel.qorvel.core.sync.TwinStore
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import io.github.zimbrel.qorvel.tv.vault.DeviceTwins
import io.github.zimbrel.qorvel.tv.vault.HouseholdStorage
import io.github.zimbrel.qorvel.tv.vault.TWINS_NOTICE_TAG
import io.github.zimbrel.qorvel.tv.vault.TwinParts
import io.github.zimbrel.qorvel.tv.vault.TwinsInTheApp
import io.github.zimbrel.qorvel.tv.vault.VAULT_TAG
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a household has twice, from its sources, with the remote alone over the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class TwinsAppTest : ProfilesAppTest() {
    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)

    @After
    fun letGo() {
        connections?.close()
    }

    private fun openVault() = runBlocking { graph.database.await().vaultQueries.insert(ByteArray(16), ByteArray(32), ByteArray(32), 1L) }

    private fun openSources() {
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
    }

    private fun isThere(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    /** What [block] gives, the screens going on meanwhile as in the app: one of them may be opening a source, and nothing else opens one before it is done. */
    private fun <T> away(block: suspend CoroutineScope.() -> T): T {
        val given = CoroutineScope(Dispatchers.IO).async(block = block)
        compose.waitUntil(TIMEOUT_MS) { given.isCompleted }
        return runBlocking { given.await() }
    }

    private fun sources() = runBlocking { graph.sources.await().all() }

    /** As another device brought it: its list was read. */
    private fun addPanel(name: String, password: String): String = away {
        app.answer("/panel/live/$USER/$password/7.ts") { app.heldStream() }
        val entry = SourceEntry.Xtream(relay.url("/panel"), USER, password).resolve()
        graph.sources.await().add(name, entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
    }

    /** How the exchange with the other devices goes. */
    private val exchange = MutableStateFlow(SyncState.EXCHANGING)

    /** The app on the first source, a vault in it, once [before] is done. */
    private fun startOnPanel(before: () -> Unit = {}) {
        graph = app.start(offersVault = true, vaultOf = { real ->
            object : VaultAccess by real {
                // The one that is written here has no key that opens it.
                override suspend fun state() = VaultState.OPEN

                override val storage = real.storage?.run { HouseholdStorage(storages, origin, this@TwinsAppTest.exchange, warnings) }
            }
        })
        connections = WatchedConnections(app.server.port)
        app.serveXtream()
        source = addPanel("Panneau", PASSWORD)
        openVault()
        before()
        show()
        awaitCursor("Gamma")
    }

    private fun openTwins(first: String = "Panneau") {
        openSources()
        awaitFocus(first)
        await(ENTRY)
        downTo(ENTRY)
        press(Remote.OK)
        awaitFocus(KEEP)
    }

    private fun merge() {
        awaitFocus(KEEP)
        press(Remote.RIGHT)
        awaitFocus(MERGE)
        press(Remote.OK)
    }

    /**
     * What the panel sees open each time that a merge reads something, but for what only waits for the next request: a programme may have been asked for as
     * the channel started, and answered once it was stopped. Closed connections take a moment to be seen so, which is waited for once: the database is held meanwhile.
     */
    private fun watchMerges() = CopyOnWriteArrayList<Int>().also { open ->
        app.beforeQuery = {
            if (Throwable().stackTrace.any { it.className.startsWith(TwinStore::class.java.name) && "merge" in it.className + it.methodName }) {
                val until = System.nanoTime() + 1_000_000_000
                var now = openButIdle()
                while (now > 0 && open.all { it == 0 } && System.nanoTime() < until) {
                    Thread.sleep(5)
                    now = openButIdle()
                }
                open += now
            }
        }
    }

    /** Though a vault may have been there. */
    @Test
    fun nothingOfItShowsWhileTheVaultIsNotOffered() {
        graph = app.start(offersVault = false)
        connections = WatchedConnections(app.server.port)
        app.serveXtream()
        source = addPanel("Panneau", PASSWORD)
        addPanel("Panneau du salon", PASSWORD)
        openVault()
        show()
        awaitCursor("Gamma")
        assertNull(graph.twins)
        openSources()
        awaitFocus("Panneau")
        app.awaitIdle()
        compose.waitForIdle()
        assertFalse(isThere(ENTRY))
    }

    /** The remote stays on what it was on as the line comes. */
    @Test
    fun theLineComesWithTheSecondSourceAndGoesWithTheLastProposal() {
        startOnPanel()
        openSources()
        awaitFocus("Panneau")
        downTo("Ajouter une source")
        app.awaitIdle()
        assertFalse(isThere(ENTRY))
        addPanel("Panneau du salon", PASSWORD)
        await(ENTRY)
        awaitFocus("Ajouter une source")
        downTo(ENTRY)
        press(Remote.OK)
        awaitFocus(KEEP)
        back()
        awaitFocus(ENTRY)
        press(Remote.OK)
        awaitFocus(KEEP)
        press(Remote.OK)
        await("Aucun doublon.")
        assertEquals("both are kept", 2, sources().size)
        back()
        awaitFocus("Panneau")
        compose.waitUntil(TIMEOUT_MS) { !isThere(ENTRY) }
        assertEquals(false, away { graph.twins!!.isThere.first() })
    }

    /** What the panel sees open, those that only wait for the next request being closed first: a guide may have been asked for once nothing played. */
    private fun openButIdle(): Int {
        graph.okHttp.connectionPool.evictAll()
        return relay.openNow()
    }

    private fun awaitNoStream() = compose.waitUntil(TIMEOUT_MS) { openButIdle() == 0 }

    /**
     * What plays has the only connection that stays. What is on is asked of the panel beside it, by one that ends with the answer: it is waited for, and adds to
     * [asked] as all that is.
     */
    private fun awaitTheStreamAlone(asked: MutableList<String>) = compose.waitUntil(TIMEOUT_MS) {
        asked += app.routes()
        ON_AIR in asked && openButIdle() == 1
    }

    /** One connection is all that the account may allow: what plays of either is closed before anything of them is looked at. */
    @Test
    fun whatPlaysIsStoppedAndItsConnectionClosedBeforeTheMerge() {
        startOnPanel { addPanel("Panneau du salon", OTHER_PASSWORD) }
        // A guide without a programme is asked for whatever plays: that of each source is, first.
        val asked = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) { asked += app.routes(); asked.count { it.endsWith("/xmltv.php") } == 2 }
        awaitNoStream()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        openTwins()
        // It plays on until something is decided.
        awaitTheStreamAlone(asked)
        val open = watchMerges()
        merge()
        await("Quel mot de passe est le bon ?")
        assertEquals(2, sources().size)
        press(Remote.DOWN, Remote.DOWN)
        awaitFocus("Panneau du salon")
        press(Remote.OK)
        await("Aucun doublon.")
        assertTrue(open.isNotEmpty())
        assertEquals(setOf(0), open.toSet())
        assertEquals("Panneau", sources().single().name)
        assertEquals(OTHER_PASSWORD, away { (graph.sources.await().open(source)!!.secrets as SourceSecrets.Xtream).password })
        app.awaitIdle()
        compose.waitForIdle()
        awaitNoStream()
        asked += app.routes()
        assertEquals("nothing plays by itself", 1, asked.count { it.endsWith(".ts") })
    }

    /** Asked which password is the right one before its window is drawn gone: the channel is left for good all the same, and does not come back for that instant. */
    @Test
    fun whatPlaysIsLeftForGoodBeforeItsWindowGoes() {
        startOnPanel { addPanel("Panneau du salon", OTHER_PASSWORD) }
        val asked = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) { asked += app.routes(); asked.count { it.endsWith("/xmltv.php") } == 2 }
        awaitNoStream()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        openTwins()
        awaitTheStreamAlone(asked)
        press(Remote.RIGHT)
        awaitFocus(MERGE)
        val open = watchMerges()
        // Not by a key, which would have the screens drawn again. What runs beside them goes on, no time passing.
        compose.mainClock.autoAdvance = false
        compose.onNode(hasText(MERGE) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        fun goOn() = compose.mainClock.advanceTimeBy(0, ignoreFrameDuration = true)
        compose.waitUntil(TIMEOUT_MS) { goOn(); open.isNotEmpty() && !graph.aside.isRefreshing(source) }
        goOn()
        app.awaitIdle()
        compose.mainClock.autoAdvance = true
        await("Quel mot de passe est le bon ?")
        app.awaitIdle()
        compose.waitForIdle()
        awaitNoStream()
        asked += app.routes()
        assertEquals("it is not asked for again", 1, asked.count { it.endsWith(".ts") })
    }

    /** Another device had the same source, and tells it while a channel of the one here plays: that one goes on, by its one connection, and nothing is read of the other. */
    @Test
    fun aSourceThatComesTwiceLeavesTheChannelThatPlaysAlone() {
        startOnPanel()
        val asked = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) { asked += app.routes(); asked.any { it.endsWith("/xmltv.php") } }
        awaitNoStream()
        asked += app.routes()
        val before = asked.size
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { asked += app.routes(); asked.any { it.endsWith(".ts") } }
        away {
            val entry = SourceEntry.Xtream(relay.url("/panel"), USER, PASSWORD).resolve()
            val id = graph.sources.await().add("Panneau du salon", entry.addresses.single(), entry.secrets)
            // One that the household told of, and not one just typed here, which is taken back when its first import fails.
            Thread.sleep(5)
            graph.sources.await().setOffset(id, 60)
            val work = graph.exchangeParts().sources!!()
            work.onChanged()
            assertFalse(work.unlessPlaying { work.importer.import(id) })
        }
        app.awaitIdle()
        compose.waitForIdle()
        assertEquals(2, sources().size)
        openTwins()
        awaitTheStreamAlone(asked)
        assertEquals("it is for the user to say", 2, sources().size)
        assertEquals("it was never stopped", 1, asked.count { it.endsWith(".ts") })
        assertEquals("nothing is read of the other", setOf("/panel/live/$USER/$PASSWORD/7.ts"), asked.drop(before).toSet() - ON_AIR)
    }

    /** Something is played as the merge ends, which gives up what waited for silence: the merge is done all the same, and the app knows of it before anything plays. */
    @Test
    fun aMergeThatIsGivenUpOnceBegunIsDoneAndSaidSo() {
        startOnPanel { addPanel("Panneau du salon", PASSWORD) }
        val told = CopyOnWriteArrayList<String>()
        val here = object : TwinsInTheApp {
            override fun pin(profileId: String) = error("nobody is asked")
            override suspend fun aside(sources: Set<String>, merge: suspend () -> Unit) {
                coroutineScope { launch(start = CoroutineStart.UNDISPATCHED) { merge() }.cancelAndJoin() }
                told += "free"
                throw CancellationException("something plays")
            }
            override suspend fun merged(keptId: String, goneId: String) { told += "merged" }
            override suspend fun mergingProfiles(goneId: String, merge: suspend () -> Boolean) = error("no profile")
        }
        away {
            val parts = graph.exchangeParts()
            val twins = DeviceTwins(this, here, { null }, graph.clock, Dispatchers.IO) { TwinParts(parts.database, parts.secrets, parts.registry, parts.matcher, parts.records, parts.guard) }
            assertEquals(TwinMerge.DONE, twins.merge(checkNotNull(twins.find()).pairs.single().twins, null, emptyList()).await())
        }
        assertEquals(listOf("merged", "free"), told.toList())
        assertEquals(1, sources().size)
    }

    /** The one that goes is the one the screens are on: they go to the one that has all of it now. */
    @Test
    fun theScreensGoFromTheSourceThatGoesToTheOneThatStays() {
        startOnPanel()
        val older = addPanel("Panneau du salon", PASSWORD)
        app.write("UPDATE source SET created_at = 1 WHERE id = '$older'")
        // Not the first of all, which is where the deletion of a source leads.
        app.serveList()
        val first = away {
            val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
            graph.sources.await().add("Liste", entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
        }
        app.write("UPDATE source SET created_at = 0 WHERE id = '$first'")
        openTwins(first = "Liste")
        merge()
        compose.waitUntil(TIMEOUT_MS) { sources().map { it.id } == listOf(first, older) }
        await("Les deux sources n’en font plus qu’une.")
        awaitCursor("Gamma")
        assertEquals(older, away { (graph.sourceFlow.state.first { it is SourceState.Watching } as SourceState.Watching).source.id })
    }

    private fun noticeShows() = compose.onAllNodes(hasTestTag(TWINS_NOTICE_TAG)).fetchSemanticsNodes().isNotEmpty()

    /** What the others had is there once the exchange is over, and not before: it is told then, once, and leads where it is decided of. */
    @Test
    fun whatIsThereTwiceIsToldOnceTheExchangeIsOver() {
        startOnPanel { addPanel("Panneau du salon", PASSWORD) }
        app.awaitIdle()
        compose.waitForIdle()
        assertFalse(noticeShows())
        exchange.value = SyncState.UP_TO_DATE
        compose.waitUntil(TIMEOUT_MS) { noticeShows() }
        // A press that was meant for the list leaves all as it is.
        awaitFocus("Plus tard")
        press(Remote.RIGHT)
        awaitFocus("Voir")
        press(Remote.OK)
        awaitFocus(KEEP)
        assertFalse(noticeShows())
        assertEquals(2, sources().size)
        back()
        awaitFocus(ENTRY)
        compose.waitUntil(TIMEOUT_MS) { !away { graph.householdTwins!!.toTell.first() } }
    }

    private fun isAtTheVault() = compose.onAllNodes(hasTestTag(VAULT_TAG)).fetchSemanticsNodes().isNotEmpty()

    /** The exchange ends while its words may be read there: they are left as they are, and what was to be told is once they are gone. */
    @Test
    fun nothingIsToldOverTheVaultUntilItIsLeft() {
        startOnPanel { addPanel("Panneau du salon", PASSWORD) }
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        downTo("Coffre")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isAtTheVault() }
        exchange.value = SyncState.UP_TO_DATE
        // What would show it is there: the vault alone holds it.
        compose.waitUntil(TIMEOUT_MS) { away { graph.householdTwins!!.toTell.first() } }
        app.awaitIdle()
        compose.waitForIdle()
        assertTrue(isAtTheVault())
        assertFalse(noticeShows())
        back()
        compose.waitUntil(TIMEOUT_MS) { noticeShows() }
        assertFalse(isAtTheVault())
        awaitFocus("Plus tard")
    }

    @Test
    fun whatWasLeftForLaterIsNotToldAgain() {
        startOnPanel { addPanel("Panneau du salon", PASSWORD) }
        exchange.value = SyncState.UP_TO_DATE
        compose.waitUntil(TIMEOUT_MS) { noticeShows() }
        awaitFocus("Plus tard")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { !noticeShows() }
        awaitCursor("Gamma")
        compose.waitUntil(TIMEOUT_MS) { !away { graph.householdTwins!!.toTell.first() } }
        exchange.value = SyncState.EXCHANGING
        exchange.value = SyncState.UP_TO_DATE
        leaveAndComeBack()
        app.awaitIdle()
        compose.waitForIdle()
        assertFalse(noticeShows())
        // Those of another vault are others.
        app.write("UPDATE vault SET vault_id = x'01010101010101010101010101010101'")
        assertTrue(away { graph.householdTwins!!.toTell.first() })
    }

    /** Who could decide nothing of it. It is for the adult who comes next. */
    @Test
    fun aChildIsToldNothingOfIt() {
        startOnPanel {
            addPanel("Panneau du salon", PASSWORD)
            away {
                assertTrue(graph.createProfile("Zoé", Pin.of(CODE)).await().isMade)
                assertTrue(graph.useProfile(graph.profiles().first { all -> all.any { it.isChild } }.first { it.isChild }.id).await())
            }
        }
        exchange.value = SyncState.UP_TO_DATE
        app.awaitIdle()
        compose.waitForIdle()
        assertFalse(noticeShows())
        assertTrue(away { graph.householdTwins!!.toTell.first() })
    }

    /** As to open the sources from a child's profile: an adult who has a PIN gives it, one who has none does not. */
    @Test
    fun whereThereIsAChildAnAdultGivesThePin() {
        startOnPanel {
            addPanel("Panneau du salon", PASSWORD)
            away {
                assertTrue(graph.createProfile("Zoé", Pin.of("1234")).await().isMade)
                checkNotNull(graph.createPin(inUse(), Pin.of(CODE)!!).await())
            }
        }
        openTwins()
        merge()
        awaitPin()
        // Whoever comes back may be somebody else: nothing goes on by itself.
        leaveAndComeBack()
        assertFalse(compose.onAllNodes(hasTestTag(PIN_FIELD_TAG)).fetchSemanticsNodes().isNotEmpty())
        assertEquals(2, sources().size)
        awaitFocus(MERGE)
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        await("Aucun doublon.")
        assertEquals(source, sources().single().id)
    }

    @Test
    fun aChildWhoseCodeOpenedTheSourcesIsNotAskedForItAgain() {
        startOnPanel { addPanel("Panneau du salon", PASSWORD) }
        val child = away {
            assertTrue(graph.createProfile("Zoé", Pin.of(CODE)).await().isMade)
            graph.profiles().first { all -> all.any { it.isChild } }.first { it.isChild }.id.also { assertTrue(graph.useProfile(it).await()) }
        }
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == child }
        awaitCursor("Gamma")
        openSources()
        awaitPin()
        pin(CODE)
        awaitFocus("Panneau")
        downTo(ENTRY)
        press(Remote.OK)
        merge()
        await("Aucun doublon.")
        assertFalse(compose.onAllNodes(hasTestTag(PIN_FIELD_TAG)).fetchSemanticsNodes().isNotEmpty())
        assertEquals(1, sources().size)
    }

    /** The profile that goes is in use, and each has its PIN: both are asked for, told apart by their dates. */
    @Test
    fun twoProfilesOfOneNameAreOneOnceTheirPinsAreGiven() {
        var kept = ""
        startOnPanel {
            kept = inUse()
            away {
                assertTrue(graph.renameProfile(kept, "Léa").await())
                assertTrue(graph.createProfile("Léa").await().isMade)
                val gone = graph.profiles().first { it.size == 2 }.first { it.id != kept }.id
                // Each its own, while it is in use.
                val its = checkNotNull(graph.createPin(kept, Pin.of(CODE)!!).await())
                assertTrue(graph.useProfile(gone).await())
                checkNotNull(graph.createPin(gone, Pin.of("2580")!!, listOf(its)).await())
            }
        }
        app.write("UPDATE profile SET created_at = 1000000000000 WHERE id = '$kept'")
        openTwins()
        merge()
        await("Code PIN de « Léa », créé le 9 sept. 2001")
        pin(CODE)
        // The code is looked at behind the screen: the first question is there until then.
        compose.waitUntil(TIMEOUT_MS) { isThere("Code PIN de « Léa », créé le") && !isThere("9 sept. 2001") }
        pin("2580")
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == kept }
        await("Les deux profils n’en font plus qu’un.")
        assertEquals(listOf(kept), away { graph.profiles().first { it.size == 1 } }.map { it.id })
        assertFalse(compose.onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty())
    }

    private companion object {
        const val ENTRY = "Doublons"
        const val ON_AIR = "/panel/player_api.php#get_short_epg"
        const val KEEP = "Garder les deux"
        const val MERGE = "Réunir"
        const val OTHER_PASSWORD = "fictive-other"
    }
}
