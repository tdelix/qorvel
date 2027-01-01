package io.github.zimbrel.qorvel.tv

import android.os.Looper
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.device.ResumeLine
import io.github.zimbrel.qorvel.core.device.ResumePlace
import io.github.zimbrel.qorvel.core.device.ResumeScreen
import io.github.zimbrel.qorvel.core.device.ResumeStore
import io.github.zimbrel.qorvel.core.device.ShownSourceStore
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.profile.ChildAnswer
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.live.LivePlayer
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.over
import io.github.zimbrel.qorvel.tv.reminders.REMINDER_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.deleteSource
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * What the app opens on, what is typed and what is reminded of with a list for each of two sources, over the whole app: Alpha and Beta are of the first one, which shows at first, Gamma and
 * Delta of the other. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class TwoSourcesAppTest : ProfilesAppTest() {

    private val key = AesGcmCipher.sessionKey()
    private lateinit var first: String
    private lateinit var second: String

    private fun added(name: String, vararg channels: String): String = runBlocking {
        app.answer("/$name.m3u", "#EXTM3U\n" + channels.joinToString("") { "#EXTINF:-1,$it\n${app.address("/${it.lowercase()}.ts")}\n" })
        channels.forEach { app.answer("/${it.lowercase()}.ts") { app.heldStream() } }
        val entry = SourceEntry.M3u(app.address("/$name.m3u")).resolve()
        graph.sources.await().add(name, entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
    }

    /** Both are there, and the app opened on the list of the first one. */
    private fun opened() {
        graph = app.start(key, isListPerSource = true)
        first = added("First", "Alpha", "Beta")
        second = added("Second", "Gamma", "Delta")
        show()
        awaitCursor("Alpha")
        lists()
    }

    /** Once all of them are made. */
    private fun lists(): ChannelLists = runBlocking { graph.channelLists().filterNotNull().first { its -> its.others.isNotEmpty() && its.ofEverySource.all { it.isCurrent && it.channels.isNotEmpty() } } }

    private fun channel(name: String): Channel = lists().everywhere.entries.single { it.value.name == name }.key

    private fun launchAgain() {
        close()
        graph = app.start(key, isListPerSource = true)
        app.routes()
        show()
    }

    private fun choose(choice: StartScreen) = runBlocking { assertEquals(SettingEnd.DONE, graph.chooseStartScreen(choice).await()) }

    private fun chooseSource(id: String) = runBlocking { assertEquals(SettingEnd.DONE, graph.chooseSource(id).await()) }

    private fun chosen() = runBlocking { graph.shownSource().filterNotNull().first().sourceId }

    private fun seen(vararg names: String) = names.forEach { name ->
        runBlocking { graph.watched(inUse(), channel(name), 10.seconds).join() }
        Thread.sleep(5)
    }

    private fun remindOf(name: String, title: String) = runBlocking {
        val now = Clock.System.now()
        assertEquals(ReminderEnd.DONE, graph.reminders(inUse()).set(channel(name), ListedProgramme(now - 10.minutes, now + 1.hours, title)).await())
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT_MS) { has(tag) }

    private val requested = mutableListOf<String>()

    /** The streams asked for since the app was launched. */
    private fun asked(): List<String> {
        requested += app.routes().filter { it.endsWith(".ts") }
        return requested.distinct()
    }

    /** How many times the stream of [name] was asked for since the app was launched. */
    private fun times(name: String): Int {
        asked()
        return requested.count { it == "/$name.ts" }
    }

    private fun awaitStream(name: String) = compose.waitUntil(TIMEOUT_MS) {
        // What is on its way to the main thread is let through.
        compose.waitForIdle()
        "/$name.ts" in asked()
    }

    private fun awaitTold(title: String) = compose.waitUntil(TIMEOUT_MS) { isTold(title) }

    private fun isTold(title: String) = compose.onAllNodes(hasText(title) and hasAnyAncestor(hasTestTag(REMINDER_TAG))).fetchSemanticsNodes().isNotEmpty()

    /** Past the moment when it takes no key. */
    private fun answer(first: Key, then: Key? = null) {
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        listOfNotNull(first, then).forEach { key ->
            compose.onNode(isFocused() and hasAnyAncestor(hasTestTag(REMINDER_TAG))).performKeyInput { pressKey(key) }
            compose.waitForIdle()
        }
    }

    private fun answer(kid: String, source: String, isAllowed: Boolean) = runBlocking {
        val pass = (graph.pin(kid).attempt(Pin.of(CODE)!!) as PinAttempt.Right).pass
        assertEquals(ChildAnswer.DONE, graph.childSources.await().answer(kid, source, isAllowed, pass))
    }

    private fun settled() {
        Thread.sleep(500)
        compose.waitForIdle()
    }

    /** The list of the second source is taken off the database, the app launched again, and nothing makes that list until [body] calls what it is given. */
    private fun withoutTheSecondList(body: (made: () -> Unit) -> Unit) = withNothingMade {
        app.write("DELETE FROM effective_list WHERE source_id = '$second'")
        launchAgain()
        val there = runBlocking { graph.channelLists().filterNotNull().first() }
        assertEquals("the other one is there", setOf("Alpha", "Beta"), there.channels.values.mapTo(HashSet()) { it.name })
        // Asked of the database: what is read of it may only be late.
        val kept = runBlocking { graph.database.await().effectiveListQueries.selectList(graph.profile.filterNotNull().first().id, second).executeAsOneOrNull() }
        assertNull("that of the second source", kept?.list_id)
        body(it)
    }

    /** No list is made until [body] calls what it is given. */
    private fun withNothingMade(body: (made: () -> Unit) -> Unit) {
        val made = CountDownLatch(1)
        app.beforeQuery = { sql -> if (ASKS_WHAT_TO_MAKE in sql) made.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        try {
            body(made::countDown)
        } finally {
            made.countDown()
            app.beforeQuery = {}
        }
    }

    // ---- the start ----

    /** The app is launched again, and no list is read whole but the first one until [body] calls what it is given; a list is read in one transaction, which others wait for. */
    private fun withTheFirstListAlone(body: (read: () -> Unit) -> Unit) {
        val others = CountDownLatch(1)
        val reads = AtomicInteger()
        val isLate = AtomicBoolean()
        app.beforeQuery = { sql -> if (READS_A_LIST.all { it in sql } && reads.incrementAndGet() > 1 && !others.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) isLate.set(true) }
        try {
            launchAgain()
            body {
                assertFalse("it was not waited for", isLate.get())
                others.countDown()
            }
        } finally {
            others.countDown()
            app.beforeQuery = {}
        }
    }

    @Test
    fun theFirstListShowsBeforeThatOfAnotherSourceIsRead() {
        openedOnTheList()
        withTheFirstListAlone { read ->
            awaitCursor("Alpha")
            read()
        }
        assertEquals(setOf("Alpha", "Beta", "Gamma", "Delta"), lists().everywhere.values.mapTo(HashSet()) { it.name })
    }

    @Test
    fun theLastChannelOpensTheListOfItsSource() {
        opened()
        seen("Alpha", "Gamma")
        launchAgain()
        awaitTag(PLAYER_TAG)
        awaitStream("gamma")
        settled()
        assertEquals(listOf("/gamma.ts"), asked())
        assertEquals(second, chosen())
        leaveLive(compose, ::back)
        press(Remote.RIGHT)
        awaitCursor("Gamma")
    }

    @Test
    fun whereIWasOpensTheListOfItsSourceOnItsLine() {
        opened()
        choose(StartScreen.WHERE_I_WAS)
        val delta = channel("Delta")
        runBlocking { ResumeStore(DeviceSettingStore(graph.database.await(), app.clock)).save(ResumePlace(inUse(), ResumeScreen.LIST, ResumeLine(second, delta.key))) }
        launchAgain()
        awaitCursor("Delta")
        assertEquals(second, chosen())
    }

    /** It is that of a source, which a channel watched in another one does not change. */
    @Test
    fun theGuideOpensOnTheSourceThatIsChosen() {
        opened()
        seen("Gamma")
        choose(StartScreen.GUIDE)
        launchAgain()
        awaitTag(GUIDE_TAG)
        await("Alpha")
        assertEquals(first, chosen())
    }

    @Test
    fun theLastChannelIsWaitedForUntilTheListOfItsSourceIsThere() {
        opened()
        seen("Alpha", "Gamma")
        withoutTheSecondList { made ->
            settled()
            assertFalse("neither another channel nor the list", has(PLAYER_TAG) || has(CHANNEL_LIST_TAG))
            assertEquals(emptyList<String>(), asked())
            made()
            awaitStream("gamma")
        }
        assertEquals(listOf("/gamma.ts"), asked())
        assertEquals(second, chosen())
    }

    /** The list there is still has it, and that of the source that shows says nothing of it. */
    @Test
    fun aChannelBeingHiddenInTheOtherSourceIsNotOpened() {
        opened()
        seen("Alpha", "Gamma")
        val gamma = channel("Gamma")
        chooseSource(second)
        withNothingMade { made ->
            runBlocking { assertEquals(GestureEnd.Done, graph.organizer.write(OrganizeGesture.HideChannel(gamma).over(second)).await()) }
            chooseSource(first)
            launchAgain()
            val there = runBlocking { graph.channelLists().filterNotNull().first { it.others.isNotEmpty() } }
            assertTrue("the one there is still has it", gamma in there.everywhere && there.isAwaited(gamma))
            settled()
            assertFalse(has(PLAYER_TAG))
            made()
            awaitStream("alpha")
        }
        assertEquals(listOf("/alpha.ts"), asked())
        assertEquals(first, chosen())
    }

    // ---- what is of the source chosen alone ----

    @Test
    fun aNumberTypedIsOneOfTheSourceChosenWhateverPlays() {
        opened()
        seen("Gamma")
        launchAgain()
        awaitStream("gamma")
        chooseSource(first)
        settled()
        assertEquals("what plays goes on", listOf("/gamma.ts"), asked())
        assertTrue(has(PLAYER_TAG))
        compose.onAllNodes(isFocused() and inFront()).onLast().performKeyInput { pressKey(Key(RemoteKeys.DIGITS[2])) }
        awaitStream("beta")
        assertEquals(listOf("/gamma.ts", "/beta.ts"), asked())
    }

    @Test
    fun theChannelsWatchedLastAreThoseOfTheSourceChosen() {
        opened()
        seen("Beta", "Gamma")
        choose(StartScreen.LIST)
        launchAgain()
        awaitCursor("Alpha")
        press(Remote.LEFT)
        repeat(4) { if (compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG) and hasText("Récent")).fetchSemanticsNodes().isEmpty()) press(Remote.UP) }
        awaitCursor("Récent")
        press(Remote.RIGHT)
        awaitCursor("Beta")
        await("1 chaîne")
    }

    // ---- the reminders ----

    private fun openedOnTheList() {
        opened()
        choose(StartScreen.LIST)
    }

    @Test
    fun aReminderSaidYesToOpensItsChannelAndTheListOfItsSource() {
        openedOnTheList()
        remindOf("Gamma", "Grand film")
        launchAgain()
        awaitTold("Grand film")
        assertEquals("it is only told", first, chosen())
        answer(Key.DirectionCenter)
        awaitStream("gamma")
        compose.waitUntil(TIMEOUT_MS) { chosen() == second }
        leaveLive(compose, ::back)
        press(Remote.RIGHT)
        awaitCursor("Gamma")
        assertEquals(listOf("/gamma.ts"), asked())
    }

    @Test
    fun aReminderIgnoredOrLeftWithoutAnAnswerChangesNothing() {
        openedOnTheList()
        remindOf("Gamma", "Grand film")
        remindOf("Delta", "Le Journal")
        launchAgain()
        compose.waitUntil(TIMEOUT_MS) { isTold("Grand film") || isTold("Le Journal") }
        val (ignored, left) = if (isTold("Grand film")) "Grand film" to "Le Journal" else "Le Journal" to "Grand film"
        answer(Key.DirectionRight, Key.DirectionCenter)
        awaitTold(left)
        assertFalse(isTold(ignored))
        compose.mainClock.advanceTimeBy(61_000)
        compose.waitUntil(TIMEOUT_MS) { !has(REMINDER_TAG) }
        settled()
        awaitCursor("Alpha")
        assertEquals(first to emptyList<String>(), chosen() to asked())
    }

    @Test
    fun aReminderIsToldOnceTheListOfItsSourceIsThere() {
        openedOnTheList()
        remindOf("Gamma", "Grand film")
        withoutTheSecondList { made ->
            awaitCursor("Alpha")
            settled()
            assertFalse(has(REMINDER_TAG))
            made()
            awaitTold("Grand film")
        }
        answer(Key.DirectionCenter)
        awaitStream("gamma")
        compose.waitUntil(TIMEOUT_MS) { chosen() == second }
    }

    @Test
    fun aChildIsToldNothingOfASourceThatIsNoLongerAllowed() {
        openedOnTheList()
        val kid = child()
        runBlocking { assertTrue(graph.useProfile(kid).await()) }
        remindOf("Gamma", "Grand film")
        remindOf("Beta", "Le Journal")
        answer(kid, second, isAllowed = false)
        launchAgain()
        awaitTold("Le Journal")
        assertFalse(isTold("Grand film"))
        answer(Key.DirectionRight, Key.DirectionCenter)
        compose.waitUntil(TIMEOUT_MS) { !has(REMINDER_TAG) }
        settled()
        assertFalse(has(REMINDER_TAG))
        assertEquals(first to emptyList<String>(), chosen() to asked())
    }

    /** It is told as a parent refuses its source, before anyone answers. */
    @Test
    fun aReminderBeingToldGoesWithItsSourceOnceItIsRefused() {
        openedOnTheList()
        val kid = child()
        runBlocking { assertTrue(graph.useProfile(kid).await()) }
        remindOf("Gamma", "Grand film")
        launchAgain()
        awaitTold("Grand film")
        answer(kid, second, isAllowed = false)
        compose.waitUntil(TIMEOUT_MS) { !has(REMINDER_TAG) }
        awaitCursor("Alpha")
        settled()
        assertEquals(first to emptyList<String>(), chosen() to asked())
    }

    // ---- a source that goes while the app is open ----

    private fun isShown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** The app is open on the list of the second source, a child watching. */
    private fun openedByAChild(): String {
        openedOnTheList()
        val kid = child()
        runBlocking { assertTrue(graph.useProfile(kid).await()) }
        lists()
        chooseSource(second)
        launchAgain()
        awaitCursor("Gamma")
        lists()
        return kid
    }

    @Test
    fun aSourceRefusedAsItsListIsOpenGivesWayToAnotherOneWithoutAWord() {
        val kid = openedByAChild()
        answer(kid, second, isAllowed = false)
        awaitCursor("Alpha")
        settled()
        assertFalse(isShown("Gamma") || isShown("Delta"))
        assertFalse(isShown(STOPPED))
        assertEquals(emptyList<String>(), asked())
    }

    /** With no list left to show, that which was there does not stay. */
    @Test
    fun nothingOfTheListStaysOnceEverySourceIsRefusedAndItComesBackOnceOneIsAllowed() {
        val kid = openedByAChild()
        answer(kid, first, isAllowed = false)
        answer(kid, second, isAllowed = false)
        await(PREPARING)
        compose.waitForIdle()
        assertFalse(has(CHANNEL_LIST_TAG) || isShown("Gamma"))
        answer(kid, first, isAllowed = true)
        awaitCursor("Alpha")
        assertFalse("nothing plays by itself", has(PLAYER_TAG))
    }

    /** What opened with the app is not to open again by itself, nor is the list to show before it is made again. */
    @Test
    fun theOnlySourceLeftRefusedThenAllowedAgainOpensOnItsListWithNothingPlaying() {
        opened()
        val kid = child()
        runBlocking { assertTrue(graph.useProfile(kid).await()) }
        seen("Gamma")
        launchAgain()
        awaitStream("gamma")
        awaitTag(PLAYER_TAG)
        lists()
        answer(kid, first, isAllowed = false)
        answer(kid, second, isAllowed = false)
        await(STOPPED)
        await(PREPARING)
        settled()
        val before = times("gamma")
        withNothingMade { made ->
            answer(kid, second, isAllowed = true)
            settled()
            assertTrue(isShown(PREPARING))
            assertFalse(has(CHANNEL_LIST_TAG) || has(PLAYER_TAG) || isShown("Gamma"))
            made()
            awaitCursor("Gamma")
        }
        settled()
        assertFalse(has(PLAYER_TAG))
        assertEquals(before, times("gamma"))
    }

    /** That neither the list nor the sources allowed can be read is not that they are refused; nor is it that they are allowed. */
    @Test
    fun whatIsAllowedThatCannotBeReadStopsNothingAndOpensNothing() {
        openedByAChild()
        watchesGamma()
        settled()
        val failures = AtomicInteger()
        app.beforeQuery = {
            if (Throwable().stackTrace.any { it.className == ShownSourceStore::class.java.name }) {
                failures.incrementAndGet()
                error("busy")
            }
        }
        try {
            // Any setting has it read again, by all those who follow it: what may be shown, the lists, and what tells of a source deleted.
            runBlocking { DeviceSettingStore(graph.database.await(), app.clock).put("nothing", "1") }
            compose.waitUntil(TIMEOUT_MS) { failures.get() >= 3 }
            settled()
            assertTrue("it plays on", has(PLAYER_TAG))
            assertFalse(isShown(STOPPED) || isShown(PREPARING))
            compose.onAllNodes(isFocused() and inFront()).onLast().performKeyInput { pressKey(Key(RemoteKeys.DIGITS[2])) }
            compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Delta", substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(5_000)
            settled()
            assertEquals("no other stream", listOf("/gamma.ts"), asked())
            assertFalse(isShown(STOPPED))
        } finally {
            app.beforeQuery = {}
        }
    }

    /** Alpha is the one asked for, Gamma plays in its place: the line goes back to what it has left, without a word. */
    @Test
    fun whatStandsInStopsOnceItsSourceIsRefusedAndTheLineItselfIsAskedForAgain() {
        openedOnTheList()
        val kid = child()
        runBlocking {
            // By an adult: a child needs the PIN for it.
            val same = listOf(Delivered(channel("Alpha"), "Alpha"), Delivered(channel("Gamma"), "Gamma"))
            assertTrue(graph.overlayEditor.await().profile(inUse()).variants.accept(same) is HlcResult.Issued)
            assertTrue(graph.useProfile(kid).await())
        }
        // Not a refusal, after which the line is asked for again by the viewer alone.
        app.answer("/alpha.ts", "This is no stream")
        launchAgain()
        awaitCursor("Alpha")
        lists()
        press(Remote.OK, Remote.OK)
        awaitStream("gamma")
        // A stream that gives nothing is left by itself after a time, and the line would come back all the same: by the clock of the screens, which goes no further than that here,
        // however long the machine takes.
        compose.mainClock.autoAdvance = false
        val opened = compose.mainClock.currentTime
        assertTrue(has(PLAYER_TAG))
        app.answer("/alpha.ts") { app.heldStream() }
        val before = times("alpha")
        answer(kid, second, isAllowed = false)
        val until = System.nanoTime() + TIMEOUT_MS * 1_000_000
        while (times("alpha") == before && System.nanoTime() < until) {
            if (compose.mainClock.currentTime - opened < LivePlayer.STALLED_AFTER.inWholeMilliseconds / 2) compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            compose.runOnUiThread { compose.mainClock.scheduler.runCurrent() }
            Thread.sleep(10)
        }
        assertTrue("the line is asked for again", times("alpha") > before)
        compose.mainClock.autoAdvance = true
        settled()
        assertTrue(has(PLAYER_TAG))
        assertFalse(isShown(STOPPED))
        assertEquals(first, chosen())
    }

    private fun watchesGamma() {
        awaitCursor("Gamma")
        press(Remote.OK, Remote.OK)
        awaitStream("gamma")
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) && !has(CHANNEL_LIST_TAG) }
    }

    @Test
    fun aChannelThatPlaysStopsWithAWordOnceItsSourceIsRefused() {
        val kid = openedByAChild()
        watchesGamma()
        answer(kid, second, isAllowed = false)
        await(STOPPED)
        awaitCursor("Alpha")
        assertFalse(has(PLAYER_TAG))
        settled()
        assertEquals("nothing else is asked for", listOf("/gamma.ts"), asked())
    }

    @Test
    fun aChannelOfAnotherSourceThanTheListStopsToo() {
        val kid = openedByAChild()
        watchesGamma()
        chooseSource(first)
        settled()
        assertTrue("it plays on", has(PLAYER_TAG))
        answer(kid, second, isAllowed = false)
        await(STOPPED)
        awaitCursor("Alpha")
        assertFalse(has(PLAYER_TAG))
    }

    @Test
    fun whatPlaysOfTheSourceThatIsStillAllowedGoesOn() {
        val kid = openedByAChild()
        watchesGamma()
        answer(kid, first, isAllowed = false)
        settled()
        assertTrue(has(PLAYER_TAG))
        assertFalse(isShown(STOPPED))
        assertEquals(listOf("/gamma.ts"), asked())
    }

    @Test
    fun whatPlaysStopsWhenNoSourceIsLeft() {
        val kid = openedByAChild()
        watchesGamma()
        answer(kid, first, isAllowed = false)
        answer(kid, second, isAllowed = false)
        await(STOPPED)
        await(PREPARING)
        assertFalse(has(PLAYER_TAG))
    }

    /** The screens that come after ask again what is shown: they are not told again. */
    @Test
    fun aSourceDeletedIsSaidToBeOnce() {
        openedOnTheList()
        chooseSource(second)
        awaitCursor("Gamma")
        assertEquals(SettingEnd.DONE, runBlocking { graph.deleteSource(second) })
        await(DELETED)
        awaitCursor("Alpha")
        compose.mainClock.advanceTimeBy(7_000)
        compose.waitUntil(TIMEOUT_MS) { !isShown(DELETED) }
        close()
        show()
        awaitCursor("Alpha")
        settled()
        assertFalse(isShown(DELETED))
    }

    private companion object {
        const val PREPARING = "Préparation de la liste des chaînes…"
        const val STOPPED = "Cette chaîne n’est plus permise dans ce profil."
        const val DELETED = "«\u00A0Second\u00A0» a été supprimée. Voici «\u00A0First\u00A0»."

        /** Of the query that alone asks which lists are to be made. */
        const val ASKS_WHAT_TO_MAKE = "CROSS JOIN source"

        /** What a list is read whole with, when there is one for each source. */
        val READS_A_LIST = listOf("channel.has_catchup", "effective_list.source_id = ?")
    }
}
