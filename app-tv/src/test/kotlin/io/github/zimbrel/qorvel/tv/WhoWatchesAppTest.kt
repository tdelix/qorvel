package io.github.zimbrel.qorvel.tv

import android.os.Process
import androidx.activity.ComponentDialog
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.update.FakeInstaller
import io.github.zimbrel.qorvel.tv.update.FakePermission
import io.github.zimbrel.qorvel.tv.update.FakeUpdateFiles
import io.github.zimbrel.qorvel.tv.update.InstallOutcome
import io.github.zimbrel.qorvel.tv.update.OFFER
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.UpdateState
import io.github.zimbrel.qorvel.tv.update.verified
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.robolectric.shadows.ShadowProcess

/**
 * Who watches, asked as the app opens and as it comes back after a long absence, over the whole app: the stream comes through a relay that sees its
 * connections as a provider would. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class WhoWatchesAppTest : ProfilesAppTest() {

    private val key = AesGcmCipher.sessionKey()
    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)
    private var elapsedNow = 10.hours

    @After
    fun closeRelay() {
        connections?.close()
    }

    /** Alpha and Beta, Alpha being the last channel the first profile watched: the one the app opens on. */
    private fun opened() {
        app.elapsed = { elapsedNow }
        graph = app.start(key)
        connections = WatchedConnections(app.server.port)
        listOf("/alpha.ts", "/beta.ts").forEach { app.answer(it) { app.heldStream() } }
        app.answer("/list.m3u", "#EXTM3U\n#EXTINF:-1,Alpha\n${relay.url("/alpha.ts")}\n#EXTINF:-1,Beta\n${relay.url("/beta.ts")}\n")
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        runBlocking {
            val alpha = graph.channelLists().filterNotNull().first().channels.entries.first { it.value.name == "Alpha" }.key
            graph.watched(inUse(), alpha, 10.seconds).join()
        }
    }

    private fun ask() = runBlocking { DeviceSettingStore(graph.database.await(), Clock.System).put("ask_who_watches", "on") }

    /** The app launched anew, with the database it left. */
    private fun launchAgain() {
        close()
        graph = app.start(key)
        app.routes()
        show()
    }

    private fun givePin(profile: String) = runBlocking { assertNotNull(graph.createPin(profile, Pin.of(CODE)!!).await()) }

    /** The profiles the question shows are not read until what this gives is down. */
    private fun holdTheCards() = CountDownLatch(1).also { read ->
        app.beforeQuery = { if (Throwable().stackTrace.any { call -> FOLLOWED in call.className }) read.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
    }

    private fun awayFor(time: Duration) = leaveAndComeBack { elapsedNow += time }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun isAsked() = compose.onAllNodes(hasText(QUESTION)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitPlaying() {
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) }
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
    }

    /** What is asked of a provider would have been by then. */
    private fun assertNothingAsked(streams: Int = 0) {
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("asked behind the question", emptyList<String>(), app.routes())
        assertEquals("streams", streams to 0, relay.openedSoFar() to relay.openNow())
        assertFalse(has(PLAYER_TAG) || has(CHANNEL_LIST_TAG))
    }

    private fun backFromTheDialog() {
        compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        awaitNoDialog()
    }

    @Test
    fun nobodyAsksUntilTheOptionIsOn() {
        opened()
        create("Léa")
        launchAgain()
        awaitPlaying()
        assertFalse(isAsked())
    }

    @Test
    fun aSingleProfileIsNeverAskedAbout() {
        opened()
        ask()
        launchAgain()
        awaitPlaying()
        assertFalse(isAsked())
    }

    @Test
    fun theQuestionComesBeforeAnythingPlaysOrIsAskedOfAProvider() {
        opened()
        create("Léa")
        ask()
        launchAgain()
        await(QUESTION)
        awaitFocus("Profil principal")
        assertNothingAsked()
        press(Remote.OK)
        awaitPlaying()
        assertFalse(isAsked())
    }

    @Test
    fun theOneChosenFindsItsOwnScreens() {
        opened()
        val other = create("Léa")
        ask()
        launchAgain()
        await(QUESTION)
        awaitFocus("Profil principal")
        press(Remote.DOWN)
        awaitFocus("Léa")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { inUse() == other }
        awaitCursor("Alpha")
        assertEquals("it watched nothing yet", 0, relay.openedSoFar())
    }

    @Test
    fun aChildIsLeftWithAPinAndKeptByBackWithoutOne() {
        opened()
        val main = inUse()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        ask()
        launchAgain()
        await(QUESTION)
        awaitFocus("Léa")
        press(Remote.UP)
        awaitFocus("Profil principal")
        press(Remote.OK)
        awaitPin()
        backFromTheDialog()
        assertTrue("still asked", isAsked())
        assertEquals(child, inUse())

        back()
        awaitCursor("Alpha")
        assertEquals(child, inUse())
        assertEquals(0, relay.openedSoFar())

        launchAgain()
        await(QUESTION)
        awaitFocus("Léa")
        press(Remote.UP, Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { inUse() == main }
        awaitPlaying()
    }

    /** By Back as by OK. */
    @Test
    fun anAdultWithAPinIsNotKeptWithoutIt() {
        opened()
        create("Léa")
        givePin(inUse())
        ask()
        launchAgain()
        await(QUESTION)
        // The cards come after the question, once they are read.
        compose.waitUntilExactlyOneExists(hasText("Profil principal") and hasText("Code demandé", substring = true), TIMEOUT_MS)
        listOf(::back, { press(Remote.OK) }).forEach { keep ->
            keep()
            awaitPin()
            backFromTheDialog()
            assertTrue("still asked", isAsked())
        }
        assertNothingAsked()
        back()
        awaitPin()
        pin("0000")
        await("Ce n’est pas le bon code.")
        assertTrue(isAsked())
        pin(CODE)
        awaitPlaying()
        assertFalse(isAsked())
    }

    /** Given since the app started, by who left it to somebody else: the cards, still being read, are not what tells of it. */
    @Test
    fun aPinJustGivenIsAskedForByBackBeforeTheCardsAreThere() {
        opened()
        create("Léa")
        givePin(inUse())
        runBlocking { assertEquals(SettingEnd.DONE, graph.askWhoWatches(true).await()) }
        val read = holdTheCards()
        try {
            awayFor(6.minutes)
            await(QUESTION)
            assertTrue("no card yet", compose.onAllNodes(hasText("Léa")).fetchSemanticsNodes().isEmpty())
            back()
            assertTrue("still asked", isAsked())
            awaitPin()
        } finally {
            read.countDown()
        }
        pin(CODE)
        awaitPlaying()
        assertFalse(isAsked())
    }

    @Test
    fun anAdultWithAPinIsChosenWithIt() {
        opened()
        val main = inUse()
        givePin(main)
        val other = create("Léa")
        runBlocking { assertTrue(graph.useProfile(other).await()) }
        ask()
        launchAgain()
        await(QUESTION)
        awaitFocus("Léa")
        press(Remote.UP, Remote.OK)
        awaitPin()
        assertEquals(other, inUse())
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { inUse() == main }
        awaitPlaying()
    }

    /** A stream nobody could close ends the process once the viewer quit: not under the eyes of who opened the app again, asked who watches. */
    @Test
    fun theProcessThatWasQuitDoesNotEndBehindTheQuestion() {
        opened()
        create("Léa")
        ask()
        launchAgain()
        await(QUESTION)
        graph.streamGate.run {
            val stuck = ticket()
            enter(stuck)
            holdUnknown(stuck)
        }
        graph.setInFront(false)
        graph.quitProcess()
        graph.setInFront(true)
        assertFalse("a provider may be asked", graph.inFront.value)
        Thread.sleep(2_000)
        compose.waitForIdle()
        assertFalse(ShadowProcess.wasKilled(Process.myPid()))
    }

    /** What played is not asked for again behind the question. */
    @Test
    fun itIsAskedAgainAfterFiveMinutesAwayAndNotBefore() {
        opened()
        create("Léa")
        ask()
        launchAgain()
        await(QUESTION)
        awaitFocus("Profil principal")
        press(Remote.OK)
        awaitPlaying()

        awayFor(4.minutes)
        awaitPlaying()
        assertFalse(isAsked())
        val before = relay.openedSoFar()

        awayFor(6.minutes)
        await(QUESTION)
        app.routes()
        assertNothingAsked(before)
        // Not taken for an answer.
        awayFor(1.minutes)
        assertTrue(isAsked())
        assertNothingAsked(before)
        press(Remote.OK)
        awaitPlaying()
        assertEquals(before + 1, relay.openedSoFar())
    }

    /** Whoever is back finds the update where it was left, and may be the child once it is over. */
    @Test
    fun anUpdateUnderWayPutsTheQuestionOffUntilItIsOver() {
        opened()
        create("Léa")
        ask()
        val update = UpdateFlow(
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), FakeUpdateFiles(verified()), FakeInstaller(InstallOutcome.CANCELLED),
            FakePermission(allowed = false), { elapsedNow },
        ) { UpdateCheck.Offer(OFFER) }
        close()
        graph = app.start(key)
        graph.updatesIn = update
        app.routes()
        show()
        await(QUESTION)
        awaitFocus("Profil principal")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { update.state.value is UpdateState.Offered }
        update.install()

        awayFor(6.minutes)
        assertTrue(update.state.value is UpdateState.NeedsPermission)
        assertFalse(isAsked())
        compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        await(QUESTION)
        awaitFocus("Profil principal")
        press(Remote.OK)
        awaitPlaying()
        assertFalse(isAsked())
    }

    @Test
    fun theOptionIsInTheSettingsOnceThereAreTwoProfiles() {
        opened()
        openSettings("Profils et sources")
        await("Sources et guides")
        assertTrue(compose.onAllNodes(hasText(OPTION)).fetchSemanticsNodes().isEmpty())
        create("Léa")
        await(OPTION)
        press(Remote.RIGHT)
        downTo(OPTION)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(OPTION) and hasText("Activé")).fetchSemanticsNodes().isNotEmpty() }
        launchAgain()
        await(QUESTION)
    }

    @Test
    fun aChildDoesNotChangeTheOptionWithoutItsPin() {
        opened()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Alpha")
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        downTo(OPTION)
        press(Remote.OK)
        awaitPin()
        compose.onNode(hasText(OPTION) and hasText("Désactivé")).assertExists()
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(OPTION) and hasText("Activé")).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(has(PIN_FIELD_TAG))
    }

    private companion object {
        const val FOLLOWED = "ProfileStore\$follow"
        const val QUESTION = "Qui regarde ?"
        const val OPTION = "Demander qui regarde"
    }
}
