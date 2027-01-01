package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.reminders.REMINDER_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The profile of the child who watches is deleted on another device, over the whole app: the stream comes through a relay that sees its connections. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class ProfileGoneTest : ProfilesAppTest() {
    private val key = AesGcmCipher.sessionKey()
    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)
    private lateinit var parent: String
    private lateinit var child: String

    @After
    fun closeRelay() {
        connections?.close()
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** Alpha plays, in the profile of the child; that of the parent has a PIN. */
    private fun aChildWatches() = watches { child() }

    /** The same in the profile that [other] adds. */
    private fun watches(other: () -> String) {
        graph = app.start(key)
        connections = WatchedConnections(app.server.port)
        listOf("/alpha.ts", "/beta.ts").forEach { app.answer(it) { app.heldStream() } }
        app.answer("/list.m3u", "#EXTM3U\n#EXTINF:-1,Alpha\n${relay.url("/alpha.ts")}\n#EXTINF:-1,Beta\n${relay.url("/beta.ts")}\n")
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        parent = inUse()
        child = other()
        runBlocking {
            assertNotNull(graph.createPin(parent, Pin.of(CODE)!!).await())
            graph.watched(child, alpha(), 10.seconds).join()
            assertTrue(graph.useProfile(child).await())
        }
        launchAgain()
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) }
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        // The exchanges with the storage of the vault open it.
        runBlocking { graph.deviceSettings.await() }
    }

    private suspend fun alpha() = graph.channelLists().filterNotNull().first().channels.entries.first { it.value.name == "Alpha" }.key

    private fun launchAgain() {
        close()
        graph = app.start(key)
        app.routes()
        show()
    }

    /** As the merge of what another device says leaves the database. */
    private fun theProfileIsDeletedElsewhere(isChilds: Boolean = true) = runBlocking {
        val database = graph.database.await()
        database.transaction {
            database.historyQueries.deleteByProfile(child)
            database.effectiveListQueries.deleteByProfile(child)
            if (isChilds) database.deviceSettingQueries.replace("profile_in_use", "@choose", Clock.System.now().toEpochMilliseconds())
            database.profileQueries.deleteById(child)
        }
    }

    private fun aChildIsLeftWithoutItsProfile() {
        aChildWatches()
        theProfileIsDeletedElsewhere()
        await(QUESTION)
        awaitFocus("Profil principal")
    }

    private fun assertNothingShowsNorPlays() {
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        val before = relay.openedSoFar()
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("a stream asked for behind the question", before, relay.openedSoFar())
        assertFalse(has(PLAYER_TAG) || has(CHANNEL_LIST_TAG))
        assertNull(graph.profile.value)
        assertFalse("a provider may be asked", graph.inFront.value)
    }

    @Test
    fun whatPlaysStopsAndWhoWatchesIsAsked() {
        aChildIsLeftWithoutItsProfile()
        assertNothingShowsNorPlays()
        runBlocking { assertEquals("nothing is kept for it", emptyList<Any>(), graph.latestWatched(child).first()) }
    }

    /** That of an adult leads to the first one: its screens are left all the same. */
    @Test
    fun theProfileOfAnAdultIsLeftAtOnceForTheFirstOne() {
        watches {
            runBlocking {
                assertTrue(graph.createProfile("Lou").await().isMade)
                graph.profiles().first { it.size == 2 }.last().id
            }
        }
        theProfileIsDeletedElsewhere(isChilds = false)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == parent }
        awaitCursor("Alpha")
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        val before = relay.openedSoFar()
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("what the other one watched does not play on", before, relay.openedSoFar())
        assertFalse(has(PLAYER_TAG))
        assertEquals(0, compose.onAllNodes(hasText(QUESTION)).fetchSemanticsNodes().size)
        runBlocking { assertEquals("nothing is kept for it", emptyList<Any>(), graph.latestWatched(child).first()) }
        launchAgain()
        awaitCursor("Alpha")
        assertEquals(parent, inUse())
    }

    @Test
    fun backAsksWhetherToLeaveTheAppAndNeverLeadsToTheList() {
        aChildIsLeftWithoutItsProfile()
        for (press in listOf<() -> Unit>({ back() }, { holdBack() })) {
            press()
            compose.waitUntil(TIMEOUT_MS) { has(QUIT_DIALOG_TAG) }
            awaitFocus("Annuler")
            press(Remote.OK)
            awaitNoDialog()
            await(QUESTION)
        }
        assertNothingShowsNorPlays()
        back()
        compose.waitUntil(TIMEOUT_MS) { has(QUIT_DIALOG_TAG) }
        awaitFocus("Annuler")
        press(Remote.RIGHT, Remote.OK)
        assertTrue(isFinishing())
    }

    @Test
    fun theAdultsPinOpensItsList() {
        aChildIsLeftWithoutItsProfile()
        press(Remote.OK)
        awaitPin()
        pin("0000")
        await("Ce n’est pas le bon code.")
        assertNull(graph.profile.value)
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == parent }
        awaitCursor("Alpha")
        assertNull("its adult channels stay hidden", graph.adults.value)
        assertEquals(0, compose.onAllNodes(hasText(QUESTION)).fetchSemanticsNodes().size)
        launchAgain()
        awaitCursor("Alpha")
        assertEquals("not asked again", parent, inUse())
    }

    @Test
    fun theAppStartedAgainAsksAgain() {
        aChildIsLeftWithoutItsProfile()
        launchAgain()
        await(QUESTION)
        awaitFocus("Profil principal")
        assertNothingShowsNorPlays()
    }

    @Test
    fun noReminderShowsMeanwhile() {
        aChildWatches()
        val now = Clock.System.now()
        runBlocking {
            val on = ListedProgramme(now - 5.minutes, now + 60.minutes, "Grand film")
            assertEquals(ReminderEnd.DONE, graph.reminders(parent).set(alpha(), on).await())
        }
        theProfileIsDeletedElsewhere()
        await(QUESTION)
        compose.mainClock.advanceTimeBy(5_000)
        assertNothingShowsNorPlays()
        assertFalse(has(REMINDER_TAG))
    }

    private companion object {
        const val QUESTION = "Ce profil a été supprimé depuis un autre appareil. Qui regarde ?"
    }
}
