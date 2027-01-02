package io.github.zimbrel.qorvel.tv

import android.view.Surface
import androidx.activity.ComponentDialog
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.device.ResumeLine
import io.github.zimbrel.qorvel.core.device.ResumePlace
import io.github.zimbrel.qorvel.core.device.ResumeReplay
import io.github.zimbrel.qorvel.core.device.ResumeStore
import io.github.zimbrel.qorvel.core.device.ResumeScreen
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.device.StartScreenStore
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.db.damage
import io.github.zimbrel.qorvel.tv.guide.GUIDE_GROUPS_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TITLE_TAG
import io.github.zimbrel.qorvel.tv.live.BLOCKED_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_PLACEHOLDER_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.menu.SHORT_MENU_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_TAG
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.reminders.REMINDER_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.deleteSource
import io.github.zimbrel.qorvel.tv.sources.tag
import io.github.zimbrel.qorvel.tv.update.FakeInstaller
import io.github.zimbrel.qorvel.tv.update.FakePermission
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.update.FakeUpdateFiles
import io.github.zimbrel.qorvel.tv.update.InstallOutcome
import io.github.zimbrel.qorvel.tv.update.OFFER
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.UpdateState
import io.github.zimbrel.qorvel.tv.update.verified
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/**
 * What the app opens on when it is launched, over the whole app: the stream comes through a relay that sees its connections as a provider
 * would. The app is opened once for the channels to be watched, closed, then launched again. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class StartScreenAppTest : ProfilesAppTest() {

    private val key = AesGcmCipher.sessionKey()
    private val now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES)
    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)

    @After
    fun closeRelay() {
        connections?.close()
    }

    private fun programme(channel: String, title: String, rating: String?) =
        """<programme start="${now.minusMinutes(90).format(XMLTV)}" stop="${now.plusMinutes(60).format(XMLTV)}" channel="$channel"><title>$title</title>""" +
            (rating?.let { """<rating system="CSA"><value>$it</value></rating>""" } ?: "") + "</programme>"

    /** Alpha and Beta, their streams held open through the relay; the app opened on the list, then closed. */
    private fun opened(rating: String? = null) {
        graph = app.start(key)
        connections = WatchedConnections(app.server.port)
        listOf("/alpha.ts", "/beta.ts").forEach { app.answer(it) { app.heldStream() } }
        app.answer(
            "/list.m3u",
            "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\",Alpha\n${relay.url("/alpha.ts")}\n#EXTINF:-1 tvg-id=\"two.fr\",Beta\n${relay.url("/beta.ts")}\n",
        )
        app.answer(
            "/guide.xml",
            """<tv><channel id="one.fr"/><channel id="two.fr"/>${programme("one.fr", "Journal", rating)}${programme("two.fr", "Grand film", null)}</tv>""",
        )
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        await("Journal")
    }

    private fun channels() = runBlocking { graph.channelLists().filterNotNull().first().channels }

    private fun seen(vararg names: String) = runBlocking {
        names.forEach { name ->
            graph.watched(inUse(), channels().entries.first { it.value.name == name }.key, 10.seconds).join()
            Thread.sleep(5)
        }
    }

    /** The app launched anew, with the database it left. */
    private fun launchAgain() {
        close()
        graph = app.start(key)
        app.routes()
        show()
    }

    private fun choose(choice: StartScreen) = runBlocking { assertEquals(SettingEnd.DONE, graph.chooseStartScreen(choice).await()) }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT_MS) { has(tag) }

    /** What is under a dialog keeps its focus: the row the choice is made for says the same as the choice that is on. */
    private fun awaitInDialog(text: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(text) and hasAnyAncestor(isDialog()), TIMEOUT_MS)

    /** From the grid of the guide, Back goes up to the column of its groups, then to the rail, which leads to the list. */
    private fun outOfTheGuide() {
        fromTheGuideToTheRail()
        fromTheRailToTheList()
    }

    private fun fromTheGuideToTheRail() {
        val before = onScreen()
        val after = List(2) { pressKey(Key.Back); onScreen() }
        try {
            awaitOnTheRail("TV")
        } catch (e: ComposeTimeoutException) {
            val end = onScreen()
            // Two presses that were lost, or a screen that no longer follows any: one more tells which.
            val later = runCatching { pressKey(Key.Back); onScreen() }
            throw AssertionError("not on the rail: $before, then after each Back $after, in the end $end, and after one more Back $later", e)
        }
    }

    /** What is there of the guide, its open column of groups, its rail and the question that leaves the app, and what has the focus. */
    private fun onScreen(): String {
        val there = listOf(GUIDE_TAG, GUIDE_GROUPS_TAG, RAIL_TAG, QUIT_DIALOG_TAG, CHANNEL_LIST_TAG).filter(::has)
        val focused = compose.onAllNodes(isFocused()).fetchSemanticsNodes().map { node ->
            listOfNotNull(node.config.getOrNull(SemanticsProperties.TestTag), node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text })
        }
        return "$there with the focus on $focused"
    }

    private fun awaitOnTheRail(entry: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(entry) and hasAnyAncestor(hasTestTag(RAIL_TAG)), TIMEOUT_MS)

    private fun awaitConnection() = compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }

    private fun pressKey(key: Key) {
        compose.onAllNodes(isFocused() and inFront()).onLast().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** The streams and the addresses asked for since the last call. */
    private fun asked() = app.routes().filter { it.endsWith(".ts") }

    @Test
    fun theLastChannelWatchedPlaysOnTheWholeScreenOnAConnectionOfItsOwnAndBackGivesTheListOnIt() {
        opened()
        seen("Beta", "Alpha")
        launchAgain()
        awaitTag(PLAYER_TAG)
        awaitConnection()
        assertFalse("the screen is its own", has(INSET_TAG) || has(CHANNEL_LIST_TAG))
        assertFalse("the app waited for the list", has(INSET_PLACEHOLDER_TAG))
        Thread.sleep(300)
        compose.waitForIdle()
        assertEquals("one stream, the channel's", listOf("/alpha.ts"), asked().distinct())
        assertEquals(1, relay.openedSoFar())
        assertEquals(1, relay.most())

        leaveLive(compose, ::back)
        awaitTag(INSET_TAG)
        press(Remote.RIGHT)
        awaitCursor("Alpha")
        assertEquals("the same connection", 1 to 1, relay.openedSoFar() to relay.openNow())
    }

    @Test
    fun theChannelWatchedBeforeOpensWhenTheLastOneIsHidden() {
        opened()
        seen("Beta", "Alpha")
        runBlocking {
            val alpha = channels().entries.first { it.value.name == "Alpha" }.key
            of(inUse()).hide(Delivered(alpha, "Alpha", null))
        }
        launchAgain()
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { asked().any { it == "/beta.ts" } }
        assertEquals(1, relay.most())
    }

    @Test
    fun withoutAChannelWatchedTheListOpensAsBefore() {
        opened()
        launchAgain()
        awaitCursor("Alpha")
        assertTrue(has(INSET_PLACEHOLDER_TAG))
        assertFalse(has(PLAYER_TAG))
        assertEquals(0, relay.openedSoFar())
    }

    @Test
    fun theListOpensWhateverWasWatchedWhenItIsTheChoice() {
        opened()
        seen("Alpha")
        choose(StartScreen.LIST)
        launchAgain()
        awaitCursor("Alpha")
        assertTrue(has(INSET_PLACEHOLDER_TAG))
        assertFalse(has(PLAYER_TAG))
        assertEquals(0, relay.openedSoFar())
    }

    @Test
    fun theGuideOpensOnNothingPlayingAndTheRailLeadsToTheList() {
        opened()
        seen("Beta")
        choose(StartScreen.GUIDE)
        launchAgain()
        awaitTag(GUIDE_TAG)
        await("Grand film")
        assertFalse(has(PLAYER_TAG))
        outOfTheGuide()
        awaitCursor("Alpha")
        assertEquals(0, relay.openedSoFar())
    }

    /** The choice is for the launch of the app: the profile that comes after, or comes back, finds its list. */
    @Test
    fun aChangeOfProfileDoesNotOpenTheChoiceAgain() {
        opened()
        seen("Alpha")
        val main = inUse()
        val other = create("Léa")
        launchAgain()
        awaitTag(PLAYER_TAG)
        awaitConnection()
        leaveLive(compose, ::back)

        runBlocking { assertTrue(graph.useProfile(other).await()) }
        awaitCursor("Alpha")
        assertFalse(has(PLAYER_TAG))
        runBlocking { assertTrue(graph.useProfile(main).await()) }
        awaitCursor("Alpha")
        compose.waitForIdle()
        assertFalse("the last channel of this profile is not played", has(PLAYER_TAG))
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        assertEquals(1, relay.openedSoFar())
    }

    @Test
    fun aReminderThatOpensAChannelGoesBeforeIt() {
        opened()
        seen("Alpha")
        runBlocking {
            val beta = channels().entries.first { it.value.name == "Beta" }.key
            val film = ListedProgramme(Instant.fromEpochSeconds(now.minusMinutes(90).toEpochSecond()), Instant.fromEpochSeconds(now.plusMinutes(60).toEpochSecond()), "Grand film")
            assertEquals(ReminderEnd.DONE, graph.reminders(inUse()).set(beta, film).await())
        }
        launchAgain()
        compose.waitUntilExactlyOneExists(hasText("Grand film") and hasAnyAncestor(hasTestTag(REMINDER_TAG)), TIMEOUT_MS)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag(REMINDER_TAG))).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/beta.ts") }
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        assertEquals("never two at once", 1, relay.most())
    }

    @Test
    fun theShortMenuOpensAsItDoesAndTheChoiceHasNoEffect() {
        opened()
        seen("Alpha")
        isMenuShort = true
        launchAgain()
        awaitFocus("Regarder")
        assertTrue(has(SHORT_MENU_TAG))
        assertFalse(has(PLAYER_TAG))
        assertEquals(0, relay.openedSoFar())
    }

    @Test
    fun theCapOfTheProfileAppliesToWhatOpens() {
        opened(rating = "-16")
        seen("Alpha")
        runBlocking {
            val pass = graph.createPin(inUse(), Pin.of(CODE)!!).await()!!
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        launchAgain()
        awaitTag(BLOCKED_TAG)
        Thread.sleep(300)
        compose.waitForIdle()
        assertEquals("nothing asked for what is blocked", emptyList<String>(), asked())
        assertEquals(0, relay.openedSoFar())
        assertTrue("the screen of the channel, locked", has(PLAYER_TAG))
        press(Remote.OK)
        awaitPin()
    }

    /** With no key that leaves the picture, a channel that opens by itself would lock the viewer in: the list opens instead. */
    @Test
    fun withoutAKeyThatLeavesThePictureTheListOpensInsteadOfTheChannel() {
        opened()
        seen("Alpha")
        val way = listOf(RemoteKeys.BACK, RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT, RemoteKeys.GUIDE, RemoteKeys.SEARCH)
        val silenced = way.flatMap { code -> listOf(Gesture.SHORT, Gesture.DOUBLE).map { KeyBinding(RemoteContext.LIVE, code, it) to RemoteAction.NONE } }.toMap()
        runBlocking { graph.changeRemote({ it.copy(mapping = RemoteMapping(silenced)) }).await() }
        launchAgain()
        awaitCursor("Alpha")
        assertFalse(has(PLAYER_TAG))
        assertEquals(0, relay.openedSoFar())
    }

    /** The first source is no opening of the choice: it has no guide to show and nothing watched. */
    @Test
    fun theFirstSourceOpensTheListWhateverTheChoice() {
        graph = app.start(key)
        choose(StartScreen.GUIDE)
        // Not before the form is on the screen, as for whoever types an address: a list this short may be imported between two frames.
        app.answer("/list.m3u") {
            imported.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            MockResponse(body = "#EXTM3U\n#EXTINF:-1,Alpha\n${app.address("/alpha.ts")}\n")
        }
        show(app.address("/list.m3u"))
        awaitTag(ADDRESS_FIELD_TAG)
        imported.countDown()
        awaitCursor("Alpha")
        compose.waitForIdle()
        assertFalse(has(GUIDE_TAG))
    }

    @Test
    fun theChoiceIsTheLastChannelUntilAnotherOneIsMadeThenItIsKeptForTheDevice() {
        graph = app.start(key)
        showPortal()
        openSettings()
        press(Remote.RIGHT)
        downTo("Écran au démarrage")
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Écran au démarrage") and hasText("Dernière chaîne regardée"), TIMEOUT_MS)
        press(Remote.OK)
        awaitInDialog("Dernière chaîne regardée")
        press(Remote.UP)
        awaitInDialog("Guide")
        press(Remote.OK)
        awaitNoDialog()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Écran au démarrage") and hasText("Guide"), TIMEOUT_MS)
        assertEquals("guide", runBlocking { DeviceSettingStore(graph.database.await(), app.clock).get(StartScreenStore.SETTING_KEY) })
        assertEquals(StartScreen.GUIDE, graph.startScreen.value)
    }

    /** It is the device's: a child's profile gives its PIN first. */
    @Test
    fun aChildAsksForThePinToChangeTheChoice() {
        graph = app.start(key)
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        showPortal()
        openSettings()
        press(Remote.RIGHT)
        downTo("Écran au démarrage")
        press(Remote.OK)
        awaitInDialog("Dernière chaîne regardée")
        press(Remote.UP, Remote.UP, Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntilExactlyOneExists(hasText("Écran au démarrage") and hasText("Liste des chaînes"), TIMEOUT_MS)
        assertEquals(StartScreen.LIST, graph.startScreen.value)
    }


    // ---- the return after an absence ----

    private var elapsedNow = 10.hours

    /** The app goes behind, [time] passes with nothing running, and it comes back in front. */
    private fun awayFor(time: Duration, meanwhile: () -> Unit = {}) = leaveAndComeBack {
        elapsedNow += time
        meanwhile()
    }

    /** Launched anew on [choice], Alpha being the last channel watched. */
    private fun launchedOn(choice: StartScreen, rating: String? = null) {
        app.elapsed = { elapsedNow }
        opened(rating)
        seen("Alpha")
        choose(choice)
        launchAgain()
    }

    /** The list on Beta, which plays in the window. */
    private fun watchBetaInTheWindow() {
        press(Remote.DOWN)
        awaitCursor("Beta")
        press(Remote.OK)
        awaitTag(INSET_TAG)
        awaitConnection()
    }

    @Test
    fun afterFiveMinutesTheListOpensAsAtLaunchAndWhatPlayedIsClosed() {
        launchedOn(StartScreen.LIST)
        awaitCursor("Alpha")
        watchBetaInTheWindow()
        val opened = relay.openedSoFar()

        awayFor(5.minutes)
        awaitCursor("Alpha")
        assertTrue("the window is empty", has(INSET_PLACEHOLDER_TAG))
        assertFalse(has(PLAYER_TAG))
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        compose.waitForIdle()
        assertEquals("nothing is opened again", opened, relay.openedSoFar())
    }

    @Test
    fun afterFiveMinutesTheGuideOpensAsAtLaunch() {
        launchedOn(StartScreen.GUIDE)
        awaitTag(GUIDE_TAG)
        outOfTheGuide()
        awaitCursor("Alpha")
        watchBetaInTheWindow()
        val opened = relay.openedSoFar()

        awayFor(5.minutes)
        awaitTag(GUIDE_TAG)
        assertFalse(has(PLAYER_TAG))
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        assertEquals(opened, relay.openedSoFar())
    }

    @Test
    fun afterFiveMinutesTheLastChannelOpensOnAConnectionOfItsOwnAtTheLiveEdge() {
        launchedOn(StartScreen.LAST_CHANNEL)
        awaitTag(PLAYER_TAG)
        awaitConnection()
        leaveLive(compose, ::back)
        press(Remote.RIGHT)
        awaitCursor("Alpha")
        press(Remote.DOWN)
        awaitCursor("Beta")
        press(Remote.OK)
        awaitTag(INSET_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && asked().contains("/beta.ts") }
        val opened = relay.openedSoFar()
        val last = runBlocking { graph.latestWatched(inUse()).first().first() }

        awayFor(5.minutes)
        awaitTag(PLAYER_TAG)
        assertFalse("the screen is its own", has(INSET_TAG))
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        Thread.sleep(300)
        compose.waitForIdle()
        assertEquals("one connection more, not a burst", opened + 1, relay.openedSoFar())
        assertEquals("never two at once", 1, relay.most())
        assertEquals("the channel watched last", listOf(if (channels()[last]?.name == "Beta") "/beta.ts" else "/alpha.ts"), asked().distinct())
    }

    @Test
    fun beforeFiveMinutesTheScreenTheLineAndTheChannelAreTheSame() {
        launchedOn(StartScreen.LIST)
        awaitCursor("Alpha")
        watchBetaInTheWindow()

        awayFor(5.minutes - 1.seconds)
        awaitCursor("Beta")
        assertTrue(has(INSET_TAG))
        assertFalse(has(INSET_PLACEHOLDER_TAG))
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        assertEquals(1, relay.most())
    }

    /** The assistant over the app is no absence, whatever the time that passes. */
    @Test
    fun aWindowOfTheSystemOverTheAppIsNoAbsence() {
        launchedOn(StartScreen.LIST)
        awaitCursor("Alpha")
        watchBetaInTheWindow()
        val opened = relay.openedSoFar()

        pauseAndResume { elapsedNow += 20.minutes }
        awaitCursor("Beta")
        assertTrue(has(INSET_TAG))
        assertEquals("the stream was not touched", opened, relay.openedSoFar())
    }

    @Test
    fun theCapOfTheProfileAppliesAgainToWhatOpensAtTheReturn() {
        launchedOn(StartScreen.LIST, rating = "-16")
        runBlocking {
            val pass = graph.createPin(inUse(), Pin.of(CODE)!!).await()!!
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        awaitCursor("Alpha")
        choose(StartScreen.LAST_CHANNEL)

        awayFor(6.minutes)
        awaitTag(BLOCKED_TAG)
        assertEquals("nothing asked for what is blocked", 0, relay.openedSoFar())
    }

    @Test
    fun aReminderThatOpensAChannelGoesBeforeTheChoiceAtTheReturnToo() {
        launchedOn(StartScreen.LIST)
        awaitCursor("Alpha")
        awayFor(6.minutes) {
            runBlocking {
                val beta = channels().entries.first { it.value.name == "Beta" }.key
                val film = ListedProgramme(Instant.fromEpochSeconds(now.minusMinutes(90).toEpochSecond()), Instant.fromEpochSeconds(now.plusMinutes(60).toEpochSecond()), "Grand film")
                assertEquals(ReminderEnd.DONE, graph.reminders(inUse()).set(beta, film).await())
            }
        }
        compose.waitUntilExactlyOneExists(hasText("Grand film") and hasAnyAncestor(hasTestTag(REMINDER_TAG)), TIMEOUT_MS)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag(REMINDER_TAG))).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/beta.ts") }
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        assertEquals(1, relay.most())
    }

    @Test
    fun aPinLeftInItsFieldDoesNotOutliveAnAbsenceOfFiveMinutes() {
        launchedOn(StartScreen.LIST)
        awaitCursor("Alpha")
        openProfiles("Profil principal")
        repeat(3) { press(Remote.DOWN) }
        awaitFocus("Afficher les chaînes adultes")
        press(Remote.OK)
        await("Créer le code PIN de ce profil")
        pin(CODE)

        awayFor(5.minutes)
        awaitCursor("Alpha")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        assertTrue(has(INSET_PLACEHOLDER_TAG))
    }

    @Test
    fun theFormOfTheSourcesIsLeftAsItIsAfterALongAbsence() {
        app.elapsed = { elapsedNow }
        graph = app.start(key)
        show()
        awaitTag(ADDRESS_FIELD_TAG)
        awayFor(30.minutes)
        compose.waitForIdle()
        assertTrue(has(ADDRESS_FIELD_TAG))
    }

    // ---- where I was ----

    private fun kept() = runBlocking { graph.resumePlace(inUse()) }

    private fun keyOf(name: String) = channels().entries.first { it.value.name == name }.key.key

    /** The app launched on "where I was", Alpha being the last channel watched: with nothing kept yet, it plays on the whole screen. */
    private fun launchedWhereIWas() {
        opened()
        seen("Alpha")
        choose(StartScreen.WHERE_I_WAS)
        launchAgain()
        awaitTag(PLAYER_TAG)
        awaitConnection()
        compose.waitUntil(TIMEOUT_MS) { kept()?.screen == ResumeScreen.PICTURE }
    }

    @Test
    fun theListOpensOnItsLineWithWhatPlayedInTheWindow() {
        launchedWhereIWas()
        leaveLive(compose, ::back)
        awaitTag(INSET_TAG)
        press(Remote.RIGHT)
        awaitCursor("Alpha")
        press(Remote.DOWN)
        awaitCursor("Beta")
        press(Remote.OK)
        awaitTag(INSET_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && asked().contains("/beta.ts") }
        compose.waitUntil(TIMEOUT_MS) { kept()?.let { it.screen == ResumeScreen.LIST && it.line?.key == keyOf("Beta") && it.playing?.key == keyOf("Beta") } == true }

        launchAgain()
        awaitCursor("Beta")
        awaitTag(INSET_TAG)
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/beta.ts") && relay.openNow() == 1 }
        assertEquals("never two at once", 1, relay.most())
    }

    @Test
    fun aChannelOnTheWholeScreenOpensOnTheWholeScreen() {
        launchedWhereIWas()
        assertEquals(keyOf("Alpha"), kept()?.playing?.key)

        launchAgain()
        awaitTag(PLAYER_TAG)
        assertFalse(has(INSET_TAG) || has(CHANNEL_LIST_TAG))
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/alpha.ts") && relay.openNow() == 1 }
        assertEquals(1, relay.most())
    }

    @Test
    fun aChannelThatIsHiddenNowIsNotOpenedAndTheListOpensInstead() {
        launchedWhereIWas()
        runBlocking {
            val alpha = channels().entries.first { it.value.name == "Alpha" }.key
            of(inUse()).hide(Delivered(alpha, "Alpha", null))
        }

        launchAgain()
        awaitCursor("Beta")
        assertFalse(has(PLAYER_TAG))
        Thread.sleep(300)
        compose.waitForIdle()
        assertFalse("nothing asked of what is hidden", asked().contains("/alpha.ts"))
    }

    @Test
    fun nothingIsKeptWhileAnotherScreenIsChosenAndWhatWasKeptGoesWithTheChoice() {
        opened()
        seen("Alpha")
        launchAgain()
        awaitTag(PLAYER_TAG)
        awaitConnection()
        Thread.sleep(300)
        compose.waitForIdle()
        assertNull(kept())

        choose(StartScreen.WHERE_I_WAS)
        launchAgain()
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { kept() != null }
        choose(StartScreen.LIST)
        assertNull(kept())
    }

    // ---- the profile, the cap and the requests ----

    private fun streamsAsked() = asked()

    private fun hideFor(profile: String, name: String) = runBlocking {
        val channel = channels().entries.first { it.value.name == name }.key
        of(profile).hide(Delivered(channel, name, null))
    }

    /** The choice of a child's profile: what it must not see is neither shown nor asked for, at the launch and on coming back. */
    private fun aChildLaunchedOn(choice: StartScreen): String {
        app.elapsed = { elapsedNow }
        opened()
        choose(choice)
        val kid = child()
        runBlocking { assertTrue(graph.useProfile(kid).await()) }
        seen("Alpha")
        launchAgain()
        assertEquals(kid, inUse())
        awaitTag(PLAYER_TAG)
        awaitConnection()
        // Seen after the connection that carries it: asked for while the channel was allowed, it is not to be counted with what comes next.
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/alpha.ts") }
        compose.waitUntil(TIMEOUT_MS) { kept() != null || choice != StartScreen.WHERE_I_WAS }
        return kid
    }

    private fun assertTheListWithNothingAskedFor() {
        awaitCursor("Beta")
        assertFalse(has(PLAYER_TAG))
        Thread.sleep(300)
        compose.waitForIdle()
        assertFalse("nothing asked of the forbidden channel", asked().contains("/alpha.ts"))
    }

    @Test
    fun aChannelHiddenFromAChildIsNotOpenedAtTheLaunchByTheLastChannel() {
        val kid = aChildLaunchedOn(StartScreen.LAST_CHANNEL)
        hideFor(kid, "Alpha")
        launchAgain()
        assertTheListWithNothingAskedFor()
    }

    @Test
    fun aChannelHiddenFromAChildIsNotOpenedAtTheLaunchByWhereIWas() {
        val kid = aChildLaunchedOn(StartScreen.WHERE_I_WAS)
        hideFor(kid, "Alpha")
        launchAgain()
        assertTheListWithNothingAskedFor()
    }

    @Test
    fun aChannelHiddenFromAChildIsNotOpenedOnComingBackByTheLastChannel() {
        val kid = aChildLaunchedOn(StartScreen.LAST_CHANNEL)
        awayFor(6.minutes) { hideFor(kid, "Alpha") }
        assertTheListWithNothingAskedFor()
    }

    @Test
    fun aChannelHiddenFromAChildIsNotOpenedOnComingBackByWhereIWas() {
        val kid = aChildLaunchedOn(StartScreen.WHERE_I_WAS)
        awayFor(6.minutes) { hideFor(kid, "Alpha") }
        assertTheListWithNothingAskedFor()
    }

    /**
     * The channel is hidden from the child, then the app opens on [choice] while the list without it is still being made: the one there is
     * still has it. Nothing opens before the other is there.
     */
    private fun hiddenWhileTheListIsMade(choice: StartScreen, open: (hide: () -> Unit) -> Unit) {
        val kid = aChildLaunchedOn(choice)
        val isMaking = CountDownLatch(1)
        val made = CountDownLatch(1)
        app.beforeQuery = {
            if (Throwable().stackTrace.any { call -> call.className == EffectiveListStore::class.java.name && call.methodName == "overlayOf" }) {
                isMaking.countDown()
                made.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }
        }
        try {
            open { hideFor(kid, "Alpha") }
            compose.waitUntil(TIMEOUT_MS) { isMaking.count == 0L }
            val former = runBlocking { graph.channelLists().filterNotNull().first() }
            assertFalse("the list is not made yet", former.isCurrent)
            assertTrue("the one there is still has it", former.channels.values.any { it.name == "Alpha" })
            Thread.sleep(500)
            compose.waitForIdle()
            assertFalse("opened from a list that is no more", has(PLAYER_TAG))
            assertFalse("nothing asked of the forbidden channel", asked().contains("/alpha.ts"))
        } finally {
            made.countDown()
            app.beforeQuery = {}
        }
        assertTheListWithNothingAskedFor()
    }

    @Test
    fun aChannelBeingHiddenFromAChildIsNotOpenedAtTheLaunchByTheLastChannel() = hiddenWhileTheListIsMade(StartScreen.LAST_CHANNEL) { hide ->
        hide()
        launchAgain()
    }

    @Test
    fun aChannelBeingHiddenFromAChildIsNotOpenedAtTheLaunchByWhereIWas() = hiddenWhileTheListIsMade(StartScreen.WHERE_I_WAS) { hide ->
        hide()
        launchAgain()
    }

    @Test
    fun aChannelBeingHiddenFromAChildIsNotOpenedOnComingBackByTheLastChannel() = hiddenWhileTheListIsMade(StartScreen.LAST_CHANNEL) { hide -> awayFor(6.minutes, hide) }

    @Test
    fun aChannelBeingHiddenFromAChildIsNotOpenedOnComingBackByWhereIWas() = hiddenWhileTheListIsMade(StartScreen.WHERE_I_WAS) { hide -> awayFor(6.minutes, hide) }

    /** A programme above the cap is locked again whenever the app opens on it, though the PIN was given before; nothing is asked for it. */
    private fun capAskedAgain(choice: StartScreen, away: Boolean) {
        app.elapsed = { elapsedNow }
        opened(rating = "-16")
        runBlocking {
            val pass = graph.createPin(inUse(), Pin.of(CODE)!!).await()!!
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        seen("Alpha")
        choose(choice)
        launchAgain()
        awaitTag(BLOCKED_TAG)
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/alpha.ts") }
        compose.waitUntil(TIMEOUT_MS) { kept() != null || choice != StartScreen.WHERE_I_WAS }
        if (away) awayFor(6.minutes) else launchAgain()
        awaitTag(BLOCKED_TAG)
        Thread.sleep(300)
        compose.waitForIdle()
        assertFalse("nothing asked for what is locked", asked().contains("/alpha.ts"))
        press(Remote.OK)
        awaitPin()
    }

    @Test
    fun theCapAsksTheLastChannelForItsPinAgainAtTheLaunch() = capAskedAgain(StartScreen.LAST_CHANNEL, away = false)

    @Test
    fun theCapAsksWhereIWasForItsPinAgainAtTheLaunch() = capAskedAgain(StartScreen.WHERE_I_WAS, away = false)

    @Test
    fun theCapAsksTheLastChannelForItsPinAgainOnComingBack() = capAskedAgain(StartScreen.LAST_CHANNEL, away = true)

    @Test
    fun theCapAsksWhereIWasForItsPinAgainOnComingBack() = capAskedAgain(StartScreen.WHERE_I_WAS, away = true)

    @Test
    fun thePlaceOfAProfileIsNeverOfferedToAnother() {
        launchedWhereIWas()
        assertEquals(keyOf("Alpha"), kept()?.playing?.key)
        val other = create("Léa")
        runBlocking { assertTrue(graph.useProfile(other).await()) }
        launchAgain()
        assertEquals(other, inUse())
        awaitCursor("Alpha")
        assertFalse(has(PLAYER_TAG))
        Thread.sleep(300)
        compose.waitForIdle()
        assertFalse("nothing opened from the place of another", asked().contains("/alpha.ts"))
        assertEquals(null, kept()?.playing)
    }

    private fun stored() = runBlocking { DeviceSettingStore(graph.database.await(), app.clock).get(ResumeStore.SETTING_KEY) }

    private fun keepForAnother(profile: String, source: String) = runBlocking {
        graph.database.await()
        ResumeStore(DeviceSettingStore(graph.database.await(), app.clock)).save(ResumePlace(profile, ResumeScreen.LIST, ResumeLine(source, "x")))
    }

    @Test
    fun thePlaceGoesWithItsProfile() {
        launchedWhereIWas()
        val other = create("Léa")
        keepForAnother(other, "s")
        assertTrue(stored()?.contains(other) == true)
        assertTrue(runBlocking { graph.deleteProfile(other).await() })
        compose.waitUntil(TIMEOUT_MS) { stored().isNullOrEmpty() }
    }

    @Test
    fun thePlaceGoesWithItsSource() {
        launchedWhereIWas()
        val source = runBlocking { graph.sources.await().all().single().id }
        keepForAnother(inUse(), source)
        assertTrue(stored()?.contains(source) == true)
        assertEquals(SettingEnd.DONE, runBlocking { graph.deleteSource(source) })
        compose.waitUntil(TIMEOUT_MS) { stored().isNullOrEmpty() }
    }

    /** One connection, and the requests that count: the channel that opens, nothing else asked of the source. */
    @Test
    fun comingBackAskesTheSourceOnceForTheLastChannelAndOpensOneConnection() {
        launchedOn(StartScreen.LAST_CHANNEL)
        awaitTag(PLAYER_TAG)
        awaitConnection()
        val opened = relay.openedSoFar()
        // The connection is seen before the request it carries: that of the launch is not to be counted with those of the return.
        compose.waitUntil(TIMEOUT_MS) { asked().isNotEmpty() }
        val before = app.routes()

        awayFor(6.minutes)
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && relay.openedSoFar() == opened + 1 }
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("one connection more", opened + 1, relay.openedSoFar())
        assertEquals("never two at once", 1, relay.most())
        assertEquals("requests to the source", listOf("/alpha.ts"), before + app.routes())
    }

    @Test
    fun comingBackOnTheListAsksTheSourceForNoStream() {
        launchedOn(StartScreen.LIST)
        awaitCursor("Alpha")
        app.routes()
        awayFor(6.minutes)
        awaitCursor("Alpha")
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("no stream", emptyList<String>(), app.routes().filter { it.endsWith(".ts") })
        assertEquals(0, relay.openNow())
    }

    /** Back leaves the locked screen that the cap leaves at the launch, for the list. */
    @Test
    fun backLeavesALockedProgrammeThatOpenedAtTheLaunchForTheList() {
        opened(rating = "-16")
        runBlocking {
            val pass = graph.createPin(inUse(), Pin.of(CODE)!!).await()!!
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        seen("Alpha")
        launchAgain()
        awaitTag(BLOCKED_TAG)
        leaveLive(compose, ::back)
        awaitTag(CHANNEL_LIST_TAG)
        // The list is over it, the programme still locked in the window, and nothing was asked of the provider.
        assertTrue(has(BLOCKED_TAG))
        assertFalse(asked().contains("/alpha.ts"))
    }

    // ---- a replay and the guide where they were ----

    private fun openedWithReplays() {
        graph = app.start(key)
        val replays = """catchup="default" catchup-days="3" catchup-source="${app.address("/replay")}/{utc}.ts""""
        app.answer("/list.m3u", "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\" $replays,Alpha\n${app.address("/alpha.ts")}\n")
        app.answer("/guide.xml", "<tv><channel id=\"one.fr\"/>${programme("one.fr", "Journal", null)}</tv>")
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        await("Journal")
    }

    @Test
    fun aReplayReopensAtItsPositionAndAsksTheProviderForThatPosition() {
        openedWithReplays()
        choose(StartScreen.WHERE_I_WAS)
        val start = now.minusMinutes(90)
        val stop = now.minusMinutes(30)
        val source = runBlocking { graph.sources.await().all().single().id }
        val position = 20.minutes
        val utc = start.toEpochSecond() + position.inWholeSeconds
        app.answer("/replay/$utc.ts") { app.heldStream() }
        runBlocking {
            ResumeStore(DeviceSettingStore(graph.database.await(), app.clock)).save(
                ResumePlace(
                    inUse(), ResumeScreen.PICTURE, null, ResumeLine(source, keyOf("Alpha")),
                    ResumeReplay(start.toInstant().toEpochMilli(), stop.toInstant().toEpochMilli(), position.inWholeMilliseconds),
                ),
            )
        }
        launchAgain()
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/replay/$utc.ts") }
        val place = checkNotNull(kept())
        assertEquals(position.inWholeMilliseconds, place.replay?.positionMs)
    }

    @Test
    fun theGuideReopensOnItsLine() {
        launchedWhereIWas()
        outOfTheList()
        pressKey(Key.Guide)
        awaitTag(GUIDE_TAG)
        pressKey(Key.DirectionDown)
        compose.waitUntil(TIMEOUT_MS) { kept()?.let { it.screen == ResumeScreen.GUIDE && it.line?.key == keyOf("Beta") } == true }

        launchAgain()
        awaitTag(GUIDE_TAG)
        Thread.sleep(1_000)
        compose.waitForIdle()
        assertEquals("the guide is still on its line", keyOf("Beta"), kept()?.line?.key)
        assertEquals(ResumeScreen.GUIDE, kept()?.screen)
    }

    // ---- the criteria that need the screen shown, and the update ----

    private fun guideTitle() = compose.onNodeWithTag(GUIDE_TITLE_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    /** Alpha, then Beta in the window of the list: what is kept is the line Beta, which is not the first. */
    private fun keptOnBeta() {
        leaveLive(compose, ::back)
        awaitTag(INSET_TAG)
        press(Remote.RIGHT)
        awaitCursor("Alpha")
        press(Remote.DOWN)
        awaitCursor("Beta")
        press(Remote.OK)
        awaitTag(INSET_TAG)
        compose.waitUntil(TIMEOUT_MS) { kept()?.let { it.screen == ResumeScreen.LIST && it.line?.key == keyOf("Beta") && it.playing?.key == keyOf("Beta") } == true }
    }

    @Test
    fun theListReopensOnItsLineOnComingBackAfterFiveMinutes() {
        app.elapsed = { elapsedNow }
        launchedWhereIWas()
        keptOnBeta()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && asked().contains("/beta.ts") }
        val opened = relay.openedSoFar()

        awayFor(5.minutes)
        awaitCursor("Beta")
        awaitTag(INSET_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && relay.openedSoFar() == opened + 1 }
        assertEquals("never two at once", 1, relay.most())
    }

    private fun theGuideOnBeta() {
        launchedWhereIWas()
        outOfTheList()
        pressKey(Key.Guide)
        awaitTag(GUIDE_TAG)
        pressKey(Key.DirectionDown)
        compose.waitUntil(TIMEOUT_MS) { kept()?.let { it.screen == ResumeScreen.GUIDE && it.line?.key == keyOf("Beta") } == true }
    }

    @Test
    fun theGuideShowsTheLineOfItsChannelAtTheLaunch() {
        theGuideOnBeta()
        launchAgain()
        awaitTag(GUIDE_TAG)
        compose.waitUntil(TIMEOUT_MS) { guideTitle() == "Grand film" }
    }

    @Test
    fun theGuideShowsTheLineOfItsChannelOnComingBackAfterFiveMinutes() {
        app.elapsed = { elapsedNow }
        theGuideOnBeta()
        awayFor(5.minutes)
        awaitTag(GUIDE_TAG)
        compose.waitUntil(TIMEOUT_MS) { guideTitle() == "Grand film" }
    }

    /** A replay kept at [position] of the programme that began 90 minutes ago, the stream of that position held. */
    private fun replayKeptAt(position: Duration): Long {
        openedWithReplays()
        choose(StartScreen.WHERE_I_WAS)
        val start = now.minusMinutes(90)
        val stop = now.minusMinutes(30)
        val source = runBlocking { graph.sources.await().all().single().id }
        val utc = start.toEpochSecond() + position.inWholeSeconds
        app.answer("/replay/$utc.ts") { app.heldStream() }
        runBlocking {
            ResumeStore(DeviceSettingStore(graph.database.await(), app.clock)).save(
                ResumePlace(
                    inUse(), ResumeScreen.PICTURE, null, ResumeLine(source, keyOf("Alpha")),
                    ResumeReplay(start.toInstant().toEpochMilli(), stop.toInstant().toEpochMilli(), position.inWholeMilliseconds),
                ),
            )
        }
        app.elapsed = { elapsedNow }
        launchAgain()
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/replay/$utc.ts") }
        return utc
    }

    private val requested = mutableListOf<String>()

    /** Every stream asked of the source since the replay was kept, in order. */
    private fun requests(): List<String> = requested.also { it += asked() }

    private fun replaysAsked() = requests().filter { it.startsWith("/replay/") }.map { it.removePrefix("/replay/").removeSuffix(".ts").toLong() }

    @Test
    fun aReplayReopensAtItsPositionOnComingBackAfterFiveMinutes() {
        val utc = replayKeptAt(20.minutes)
        requested.clear()
        awayFor(5.minutes)
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { replaysAsked().isNotEmpty() }
        val again = replaysAsked().first()
        assertTrue("asked from where it was ($again, was $utc)", again in utc..utc + 60)
        assertFalse("not from the live edge", requests().contains("/alpha.ts"))
    }

    @Test
    fun aShortAbsenceLeavesAReplayAtItsPosition() {
        val utc = replayKeptAt(20.minutes)
        requested.clear()
        awayFor(1.minutes)
        awaitTag(PLAYER_TAG)
        Thread.sleep(500)
        compose.waitForIdle()
        assertTrue("never from before its position", replaysAsked().all { it >= utc })
        assertFalse("not from the live edge", requests().contains("/alpha.ts"))
        val place = checkNotNull(kept()?.replay)
        assertTrue("kept at its position: ${place.positionMs}", place.positionMs in 20.minutes.inWholeMilliseconds..21.minutes.inWholeMilliseconds)
    }

    @Test
    fun theChoiceIsNotPlayedAgainWhenTheLanguageChanges() {
        app.elapsed = { elapsedNow }
        launchedOn(StartScreen.LAST_CHANNEL)
        awaitTag(PLAYER_TAG)
        awaitConnection()
        leaveLive(compose, ::back)
        awaitTag(INSET_TAG)
        val opened = relay.openedSoFar()

        runBlocking { assertEquals(SettingEnd.DONE, graph.chooseLanguage("en").await()) }
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        assertTrue(has(INSET_TAG))
        assertTrue("still the list, not the channel again", has(CHANNEL_LIST_TAG))
        assertEquals("nothing opened again", opened, relay.openedSoFar())
    }

    /** The update flow of the process is [flow]: the app is launched anew on it. */
    private fun launchedWith(flow: UpdateFlow) {
        close()
        graph = app.start(key)
        graph.updatesIn = flow
        app.routes()
        show()
    }

    /** The check of the update waits for [gate], so that no dialog is over the screen until the test says so. */
    private val gate = kotlinx.coroutines.CompletableDeferred<Unit>()

    private fun anUpdate(permission: Boolean, outcome: InstallOutcome = InstallOutcome.INSTALLED) = UpdateFlow(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), FakeUpdateFiles(verified()), FakeInstaller(outcome),
        FakePermission(allowed = permission), { elapsedNow },
    ) {
        gate.await()
        UpdateCheck.Offer(OFFER)
    }

    @Test
    fun anUpdateUnderWayKeepsTheScreenOnComingBackAfterSixMinutes() {
        app.elapsed = { elapsedNow }
        opened()
        seen("Alpha")
        choose(StartScreen.LIST)
        val update = anUpdate(permission = false)
        launchedWith(update)
        awaitCursor("Alpha")
        watchBetaInTheWindow()
        gate.complete(Unit)
        compose.waitUntil(TIMEOUT_MS) { update.state.value is UpdateState.Offered }
        update.install()
        assertTrue(update.state.value is UpdateState.NeedsPermission)

        awayFor(6.minutes)
        compose.waitForIdle()
        awaitCursor("Beta")
        assertFalse("the window is not emptied", has(INSET_PLACEHOLDER_TAG))
        assertTrue(update.state.value is UpdateState.NeedsPermission)
    }

    @Test
    fun anUpdateOnlyOfferedDoesNotKeepTheScreenOnComingBackAfterSixMinutes() {
        app.elapsed = { elapsedNow }
        opened()
        seen("Alpha")
        choose(StartScreen.LAST_CHANNEL)
        val update = anUpdate(permission = true)
        launchedWith(update)
        awaitTag(PLAYER_TAG)
        awaitConnection()
        gate.complete(Unit)
        compose.waitUntil(TIMEOUT_MS) { update.state.value is UpdateState.Offered }
        val opened = relay.openedSoFar()

        awayFor(6.minutes)
        awaitTag(PLAYER_TAG)
        // The offer is on the screen as the app opens again: it holds the channel back until it is answered.
        compose.waitUntilAtLeastOneExists(hasText("Plus tard"), TIMEOUT_MS)
        backOnTheDialog()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && relay.openedSoFar() == opened + 1 }
    }


    // ---- an offer shown before the screen that opens ----

    private val offerTitle = "Mise à jour disponible"
    private fun hasOffer() = compose.onAllNodes(hasText(offerTitle)).fetchSemanticsNodes().isNotEmpty()
    /** Back on the window of the offer. */
    private fun backOnTheDialog() = compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }

    private fun hasWindow() = compose.onAllNodes(hasText("Plus tard")).fetchSemanticsNodes().isNotEmpty()

    /**
     * The app launched on [update], whose answer comes while the channels watched are still read: the offer is on the screen before the
     * screen that opens is known. The last channel is what is to open.
     */
    private fun launchedWhileTheOfferIsShown(update: UpdateFlow) {
        app.elapsed = { elapsedNow }
        opened()
        seen("Alpha")
        choose(StartScreen.LAST_CHANNEL)
        val shown = CountDownLatch(1)
        app.beforeQuery = { sql -> if ("FROM history" in sql && "ORDER BY watched_at" in sql) shown.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        launchedWith(update)
        gate.complete(Unit)
        compose.waitUntil(TIMEOUT_MS) { hasWindow() }
        app.beforeQuery = {}
        shown.countDown()
    }

    private fun awaitTheScreenThatOpens() {
        awaitTag(PLAYER_TAG)
        Thread.sleep(500)
        compose.waitForIdle()
    }

    @Test
    fun anOfferShownBeforeTheLastChannelStaysUntilBackAndOnlyThenTheChannelOpens() {
        launchedWhileTheOfferIsShown(anUpdate(permission = true))
        awaitTheScreenThatOpens()
        assertTrue("the offer is still there", hasWindow())
        assertEquals("no connection before the answer", 0, relay.openedSoFar())
        assertEquals(emptyList<String>(), asked())

        backOnTheDialog()
        compose.waitUntil(TIMEOUT_MS) { !hasWindow() }
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals(listOf("/alpha.ts"), asked().distinct())
        assertEquals("one connection, once", 1 to 1, relay.openedSoFar() to relay.most())
    }

    @Test
    fun laterIsAnAnswerToo() {
        launchedWhileTheOfferIsShown(anUpdate(permission = true))
        awaitTheScreenThatOpens()
        assertEquals(0, relay.openedSoFar())
        compose.onNode(hasText("Plus tard")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
    }

    @Test
    fun acceptingKeepsTheChannelBackAndAFailureOpensItAfterTheMessage() {
        launchedWhileTheOfferIsShown(anUpdate(permission = true, outcome = InstallOutcome.CANCELLED))
        awaitTheScreenThatOpens()
        compose.onNode(hasText("Installer")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntilAtLeastOneExists(hasText("Mise à jour non installée"), TIMEOUT_MS)
        Thread.sleep(300)
        compose.waitForIdle()
        assertEquals("nothing opens while the message is there", 0, relay.openedSoFar())
        compose.onNode(hasText("Fermer")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
    }

    @Test
    fun anOfferThatComesOnceTheChannelPlaysCutsNothingAndIsToldOnce() {
        app.elapsed = { elapsedNow }
        opened()
        seen("Alpha")
        choose(StartScreen.LAST_CHANNEL)
        val update = anUpdate(permission = true)
        launchedWith(update)
        awaitTag(PLAYER_TAG)
        awaitConnection()
        gate.complete(Unit)
        compose.waitUntil(TIMEOUT_MS) { update.state.value is UpdateState.Offered }
        compose.waitUntilAtLeastOneExists(hasText("$offerTitle : ouvrez la liste des chaînes"), TIMEOUT_MS)
        assertFalse("no window over the channel", hasWindow())
        assertEquals("the channel goes on", 1 to 1, relay.openedSoFar() to relay.openNow())

        outOfTheList()
        compose.waitUntilAtLeastOneExists(hasText("Plus tard"), TIMEOUT_MS)
    }

    @Test
    fun anOfferShownAtTheReturnAfterAnAbsenceStaysToo() {
        app.elapsed = { elapsedNow }
        opened()
        seen("Alpha")
        choose(StartScreen.LAST_CHANNEL)
        val update = anUpdate(permission = true)
        launchedWith(update)
        awaitTag(PLAYER_TAG)
        awaitConnection()
        gate.complete(Unit)
        compose.waitUntil(TIMEOUT_MS) { update.state.value is UpdateState.Offered }
        val opened = relay.openedSoFar()

        awayFor(6.minutes)
        compose.waitUntilAtLeastOneExists(hasText("Plus tard"), TIMEOUT_MS)
        Thread.sleep(500)
        compose.waitForIdle()
        assertTrue("the offer stays", hasWindow())
        assertEquals("nothing opened again before the answer", opened, relay.openedSoFar())
        backOnTheDialog()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && relay.openedSoFar() == opened + 1 }
    }


    @Test
    fun aCheckThatIsSlowNeverHoldsTheChannelBack() {
        app.elapsed = { elapsedNow }
        opened()
        seen("Alpha")
        choose(StartScreen.LAST_CHANNEL)
        // Its answer never comes in this test.
        launchedWith(anUpdate(permission = true))
        awaitTag(PLAYER_TAG)
        awaitConnection()
        assertEquals(1, relay.openedSoFar())
        assertFalse(hasWindow())
    }

    @Test
    fun aCheckThatFailsNeverHoldsTheChannelBack() {
        app.elapsed = { elapsedNow }
        opened()
        seen("Alpha")
        choose(StartScreen.LAST_CHANNEL)
        launchedWith(UpdateFlow(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), FakeUpdateFiles(verified()), FakeInstaller(InstallOutcome.INSTALLED), FakePermission(allowed = true), { elapsedNow }) { error("no answer") })
        awaitTag(PLAYER_TAG)
        awaitConnection()
        assertEquals(1, relay.openedSoFar())
        assertFalse(hasWindow() || hasOffer())
    }

    @Test
    fun theChannelOpensOnceOnlyWhenTheAppWentBehindDuringTheOffer() {
        launchedWhileTheOfferIsShown(anUpdate(permission = true))
        awaitTheScreenThatOpens()
        leaveAndComeBack()
        compose.waitUntil(TIMEOUT_MS) { hasWindow() }
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("still no connection", 0, relay.openedSoFar())
        backOnTheDialog()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        Thread.sleep(700)
        compose.waitForIdle()
        assertEquals("one connection, the channel's", 1 to 1, relay.openedSoFar() to relay.most())
        assertEquals(listOf("/alpha.ts"), asked().distinct())
    }

    // ---- a replay whose time went by, with the adult channels ----

    /** [real] opens the connections; what it prepares plays at once, for which a device has its decoders. */
    private class PlayingEngine(private val real: PlaybackEngine<Surface>) : PlaybackEngine<Surface> by real {
        private val now = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
        private var frames = 0L
        override val state: StateFlow<PlaybackState> = now

        override fun delivered() = io.github.zimbrel.qorvel.tv.player.Delivered(0, ++frames)

        override fun prepare(item: PlaybackItem) {
            real.prepare(item)
            now.value = PlaybackState.Preparing
        }

        override fun play() {
            now.value = PlaybackState.Playing
        }

        override fun pause() {
            now.value = PlaybackState.Paused
        }

        override fun stop() {
            real.stop()
            now.value = PlaybackState.Idle
        }

        override fun release() {
            real.release()
            now.value = PlaybackState.Idle
        }
    }

    private val began = now.minusMinutes(90).toEpochSecond()

    /** Alpha and an adult channel, their replays asked for by the second they start from, and the PIN given for the adult one to show. */
    private fun openedWithTheAdultChannels() {
        app.elapsed = { elapsedNow }
        graph = app.start(key)
        graph.engineIn = { PlayingEngine(graph.liveEngine(it)) }
        connections = WatchedConnections(app.server.port)
        fun channel(id: String, name: String): String {
            (0L..600).forEach { second -> app.answer("/replay-$id/${began + second}.ts") { app.heldStream() } }
            app.answer("/$id.ts") { app.heldStream() }
            return "#EXTINF:-1 tvg-id=\"$id\" catchup=\"default\" catchup-days=\"3\" catchup-source=\"${relay.url("/replay-$id")}/{utc}.ts\",$name\n${relay.url("/$id.ts")}\n"
        }
        fun past(id: String) =
            """<programme start="${now.minusMinutes(90).format(XMLTV)}" stop="${now.minusMinutes(30).format(XMLTV)}" channel="$id"><title>Film $id</title></programme>""" +
                """<programme start="${now.minusMinutes(30).format(XMLTV)}" stop="${now.plusMinutes(60).format(XMLTV)}" channel="$id"><title>Journal $id</title></programme>"""
        app.answer("/list.m3u", "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n" + channel("one", "Alpha") + channel("two", ADULT))
        app.answer("/guide.xml", """<tv><channel id="one"/><channel id="two"/>${past("one")}${past("two")}</tv>""")
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        await("Film one")
        runBlocking { graph.showAdults(checkNotNull(graph.createPin(inUse(), Pin.of(CODE)!!).await())) }
        await(ADULT)
        awaitCursor("Alpha")
        await("Film one")
    }

    /** The programme before the one on air of the channel under the remote, on the whole screen, seen for three minutes. */
    private fun watchTheReplayForThreeMinutes(id: String) {
        press(Remote.RIGHT, Remote.UP, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/replay-$id/$began.ts") }
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { !has(CHANNEL_LIST_TAG) }
        compose.mainClock.advanceTimeBy(3.minutes.inWholeMilliseconds)
        compose.waitForIdle()
        asked()
    }

    /** The adult channels are locked again, the screens made anew: the replay goes on, asked for once, from where it was. */
    @Test
    fun aShortAbsenceThatLocksTheAdultChannelsLeavesAReplayWhereItWas() {
        openedWithTheAdultChannels()
        watchTheReplayForThreeMinutes("one")
        val opened = relay.openedSoFar()

        awayFor(1.minutes)
        assertNull(graph.adults.value)
        awaitTag(PLAYER_TAG)
        assertFalse("the screen is its own", has(INSET_TAG) || has(CHANNEL_LIST_TAG))
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && relay.openedSoFar() > opened }
        Thread.sleep(500)
        compose.waitForIdle()
        val again = asked()
        assertEquals("asked for once: $again", 1, again.size)
        val from = again.single().removePrefix("/replay-one/").removeSuffix(".ts").toLong() - began
        assertTrue("from where it was: $from s", from in 180..240)
        assertEquals("one connection more", opened + 1, relay.openedSoFar())
        assertEquals("never two at once", 1, relay.most())
    }

    /** Before the screens are made anew, the former ones are back in front: what they played is not for them to ask for. */
    @Test
    fun anAbsenceThatEndsBeforeTheScreensAreMadeAnewAsksForAReplayOnce() {
        openedWithTheAdultChannels()
        watchTheReplayForThreeMinutes("one")
        val opened = relay.openedSoFar()

        leaveAndComeBackToALateFrame()
        assertNull(graph.adults.value)
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && relay.openedSoFar() > opened }
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("one connection more", opened + 1, relay.openedSoFar())
        assertEquals(1, asked().size)
        assertEquals("never two at once", 1, relay.most())
    }

    @Test
    fun aShortAbsenceDuringTheReplayOfAnAdultChannelGivesTheListWithoutNamingIt() {
        openedWithTheAdultChannels()
        press(Remote.DOWN)
        awaitCursor(ADULT)
        await("Film two")
        watchTheReplayForThreeMinutes("two")
        val opened = relay.openedSoFar()

        awayFor(1.minutes)
        awaitCursor("Alpha")
        assertTrue("nothing plays", has(INSET_PLACEHOLDER_TAG))
        assertFalse(has(PLAYER_TAG))
        Thread.sleep(500)
        compose.waitForIdle()
        listOf(ADULT, "Film two", "Journal two").forEach { compose.onNode(hasText(it, substring = true, ignoreCase = true)).assertDoesNotExist() }
        assertEquals("nothing asked for", emptyList<String>(), asked())
        assertEquals(opened, relay.openedSoFar())
    }

    // ---- the live in its group ----

    private var evening = ""

    /** France has Alpha and Beta, Germany has Gamma and Delta, and the group "Soir" of the viewer Beta and Delta; Beta plays, chosen in "Soir". */
    private fun watchedInItsGroup() {
        app.elapsed = { elapsedNow }
        graph = app.start(key)
        connections = WatchedConnections(app.server.port)
        val channels = listOf("Alpha" to "FR", "Beta" to "FR", "Gamma" to "DE", "Delta" to "DE").joinToString("") { (name, country) ->
            app.answer("/${name.lowercase()}.ts") { app.heldStream() }
            "#EXTINF:-1 tvg-country=\"$country\" group-title=\"$country| News\",$name\n${relay.url("/${name.lowercase()}.ts")}\n"
        }
        app.answer("/list.m3u", "#EXTM3U\n$channels")
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        choose(StartScreen.WHERE_I_WAS)
        val keys = channels().entries.associate { it.value.name to it.key }
        evening = runBlocking {
            of(inUse()).createGroup("Soir", null, listOf("Beta", "Delta").map { Delivered(keys.getValue(it), it, null) })
            val ranking = graph.ranking()
            val ranked = graph.channelLists().filterNotNull().first { lists -> lists.of(ranking).let { list -> list.groups.any { list.nameOf(it.key) == "Soir" && it.channels.size == 2 } } }.of(ranking)
            assertEquals("two countries", 2, ranked.groups.count { !it.personal && !it.recent && !it.favourites && it.channels.size == 2 })
            val beta = keys.getValue("Beta")
            val key = ranked.groups.first { ranked.nameOf(it.key) == "Soir" }.key
            // On its line in the group, for the remote to choose it there.
            ResumeStore(DeviceSettingStore(graph.database.await(), app.clock)).save(ResumePlace(inUse(), ResumeScreen.LIST, ResumeLine(beta.sourceId, beta.key, key)))
            key
        }
        launchAgain()
        awaitCursor("Beta")
        watchFullScreen { press(Remote.OK) }
        awaitConnection()
        compose.waitUntil(TIMEOUT_MS) { kept()?.let { it.screen == ResumeScreen.PICTURE && it.playing?.key == keyOf("Beta") && it.playing?.group == evening } == true }
        asked()
    }

    private fun assertBetaPlaysInItsGroup() {
        awaitTag(PLAYER_TAG)
        assertFalse("the screen is its own", has(INSET_TAG) || has(CHANNEL_LIST_TAG))
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/beta.ts") }
        awaitConnection()
        // In its country, Alpha would come next.
        pressKey(Key.ChannelUp)
        compose.waitUntil(TIMEOUT_MS) { asked().also { assertFalse("$it", it.contains("/alpha.ts")) }.contains("/delta.ts") }
        pressKey(Key.ChannelUp)
        compose.waitUntil(TIMEOUT_MS) { asked().contains("/beta.ts") }
        awaitConnection()
        assertEquals("never two at once", 1, relay.most())
    }

    /** The list over what plays, on its group then on its line. */
    private fun assertTheListIsOnBetaInItsGroup() {
        leaveLive(compose, ::back)
        awaitCursor("Soir")
        press(Remote.RIGHT)
        awaitCursor("Beta")
        compose.waitUntil(TIMEOUT_MS) { kept()?.let { it.screen == ResumeScreen.LIST && it.line?.key == keyOf("Beta") && it.line?.group == evening } == true }
    }

    @Test
    fun theLiveReopensInItsGroupAtTheLaunch() {
        watchedInItsGroup()
        launchAgain()
        assertBetaPlaysInItsGroup()
    }

    @Test
    fun theLiveReopensInItsGroupOnComingBackAfterFiveMinutes() {
        watchedInItsGroup()
        awayFor(5.minutes)
        assertBetaPlaysInItsGroup()
    }

    @Test
    fun theListIsOnTheGroupAndTheLineOfTheLiveThatReopenedAtTheLaunch() {
        watchedInItsGroup()
        launchAgain()
        awaitTag(PLAYER_TAG)
        awaitConnection()
        assertTheListIsOnBetaInItsGroup()
    }

    @Test
    fun theListIsOnTheGroupAndTheLineOfTheLiveThatReopenedOnComingBackAfterFiveMinutes() {
        watchedInItsGroup()
        awayFor(5.minutes)
        awaitTag(PLAYER_TAG)
        awaitConnection()
        assertTheListIsOnBetaInItsGroup()
    }

    // ---- the rail over what opened ----

    /** The remote is on the screen [tag], with nothing above it. */
    private fun awaitTheRemoteOn(tag: String) {
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(tag), TIMEOUT_MS)
        assertFalse("no rail is left over it", has(RAIL_TAG))
    }

    /** What was asked of the source since the last call, once it had the time to ask for more. */
    private fun askedInTheEnd(): List<String> {
        Thread.sleep(500)
        compose.waitForIdle()
        return asked()
    }

    @Test
    fun theListThatOpensAtTheLaunchLeadsToTheRail() {
        launchedOn(StartScreen.LIST)
        awaitCursor("Alpha")
        press(Remote.LEFT, Remote.LEFT)
        awaitOnTheRail("TV")
        press(Remote.RIGHT)
        awaitTheRemoteOn(CHANNEL_LIST_TAG)
        press(Remote.RIGHT)
        awaitCursor("Alpha")
        assertEquals(emptyList<String>(), askedInTheEnd())
    }

    @Test
    fun theGuideThatOpensAtTheLaunchLeadsToTheRailAndToItsScreens() {
        launchedOn(StartScreen.GUIDE)
        awaitTag(GUIDE_TAG)
        fromTheGuideToTheRail()
        press(Remote.RIGHT)
        awaitTheRemoteOn(GUIDE_TAG)
        press(Remote.LEFT)
        awaitOnTheRail("TV")
        press(Remote.UP, Remote.UP, Remote.OK)
        awaitFocus("Lecture")
        press(Remote.LEFT)
        awaitTheRemoteOn(GUIDE_TAG)
        // It is as it was left, one level under the rail.
        press(Remote.LEFT)
        awaitOnTheRail("TV")
        fromTheRailToTheList()
        awaitCursor("Alpha")
        awaitTheRemoteOn(CHANNEL_LIST_TAG)
        assertEquals(emptyList<String>(), askedInTheEnd())
        assertEquals(0, relay.openedSoFar())
    }

    /** The screens are the same after a short absence, the rail over them; what plays is asked for once. */
    @Test
    fun aShortAbsenceLeavesTheRailAndTheRemoteWhereTheyWere() {
        launchedOn(StartScreen.LIST)
        awaitCursor("Alpha")
        watchBetaInTheWindow()
        press(Remote.LEFT, Remote.LEFT, Remote.DOWN)
        awaitOnTheRail("Films")
        val opened = relay.openedSoFar()
        asked()

        awayFor(1.minutes)
        awaitOnTheRail("Films")
        assertTrue(has(INSET_TAG))
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && relay.openedSoFar() == opened + 1 }
        assertEquals(listOf("/beta.ts"), askedInTheEnd())
        assertEquals("never two at once", 1, relay.most())
        press(Remote.RIGHT)
        awaitTheRemoteOn(CHANNEL_LIST_TAG)
        press(Remote.RIGHT)
        awaitCursor("Beta")
    }

    /** The screens are made anew without the adult channels: the one under the rail is back, with the remote. */
    @Test
    fun aShortAbsenceThatLocksTheAdultChannelsGivesTheScreenUnderTheRail() {
        openedWithTheAdultChannels()
        press(Remote.LEFT, Remote.LEFT)
        awaitOnTheRail("TV")
        awayFor(1.minutes)
        assertNull(graph.adults.value)
        awaitTheRemoteOn(CHANNEL_LIST_TAG)
        press(Remote.RIGHT)
        awaitCursor("Alpha")
        assertEquals(emptyList<String>(), askedInTheEnd())
    }

    @Test
    fun afterFiveMinutesTheListOpensInThePlaceOfTheRail() {
        launchedOn(StartScreen.LIST)
        awaitCursor("Alpha")
        watchBetaInTheWindow()
        press(Remote.LEFT, Remote.LEFT, Remote.UP, Remote.UP, Remote.OK)
        awaitFocus("Lecture")
        press(Remote.LEFT)
        awaitTheRemoteOn(CHANNEL_LIST_TAG)
        press(Remote.LEFT)
        awaitOnTheRail("TV")
        asked()

        awayFor(5.minutes)
        awaitCursor("Alpha")
        awaitTheRemoteOn(CHANNEL_LIST_TAG)
        assertTrue("the window is empty", has(INSET_PLACEHOLDER_TAG))
        assertEquals(emptyList<String>(), askedInTheEnd())
        assertEquals(0, relay.openNow())
    }

    @Test
    fun afterFiveMinutesTheGuideOpensInThePlaceOfTheRail() {
        launchedOn(StartScreen.GUIDE)
        awaitTag(GUIDE_TAG)
        fromTheGuideToTheRail()

        awayFor(5.minutes)
        awaitTheRemoteOn(GUIDE_TAG)
        fromTheGuideToTheRail()
        fromTheRailToTheList()
        awaitTheRemoteOn(CHANNEL_LIST_TAG)
        assertEquals(emptyList<String>(), askedInTheEnd())
    }

    /** From a child's profile: the channel is back on the whole screen, on a connection of its own, asked for once. */
    @Test
    fun afterFiveMinutesTheLastChannelOfAChildOpensInThePlaceOfTheRail() {
        aChildLaunchedOn(StartScreen.LAST_CHANNEL)
        leaveLive(compose, ::back)
        press(Remote.LEFT)
        awaitOnTheRail("TV")
        val opened = relay.openedSoFar()
        asked()

        awayFor(5.minutes)
        awaitTheRemoteOn(PLAYER_TAG)
        assertFalse("the screen is its own", has(INSET_TAG) || has(CHANNEL_LIST_TAG))
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && relay.openedSoFar() == opened + 1 }
        assertEquals(listOf("/alpha.ts"), askedInTheEnd())
        assertEquals("one connection more", opened + 1, relay.openedSoFar())
        assertEquals("never two at once", 1, relay.most())
    }

    @Test
    fun aChannelHiddenFromAChildMeanwhileGivesTheListInThePlaceOfTheRail() {
        val kid = aChildLaunchedOn(StartScreen.LAST_CHANNEL)
        leaveLive(compose, ::back)
        press(Remote.LEFT)
        awaitOnTheRail("TV")
        asked()

        awayFor(5.minutes) { hideFor(kid, "Alpha") }
        assertTheListWithNothingAskedFor()
        awaitTheRemoteOn(CHANNEL_LIST_TAG)
        press(Remote.LEFT, Remote.LEFT)
        awaitOnTheRail("TV")
    }

    /** The rail and the movies are over the list, whose channel is closed meanwhile: it is the list that opens again, on its line, with it. */
    @Test
    fun whatIsOverTheListIsNotKeptAsThePlace() {
        app.elapsed = { elapsedNow }
        launchedWhereIWas()
        keptOnBeta()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && asked().contains("/beta.ts") }
        press(Remote.LEFT, Remote.LEFT, Remote.DOWN, Remote.OK)
        awaitTag(MOVIES_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        press(Remote.LEFT)
        awaitOnTheRail("Films")
        compose.mainClock.advanceTimeBy(2_000)
        val opened = relay.openedSoFar()

        awayFor(5.minutes)
        awaitCursor("Beta")
        awaitTheRemoteOn(CHANNEL_LIST_TAG)
        assertFalse(has(MOVIES_TAG))
        awaitTag(INSET_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 && relay.openedSoFar() == opened + 1 }
        assertEquals(listOf("/beta.ts"), askedInTheEnd())
        assertEquals("never two at once", 1, relay.most())
    }

    /** From the live, no list is under the guide, nor under the search that takes its place: the guide is where the viewer was. */
    @Test
    fun theSearchOpenedFromTheGuideByTheRailLeavesItAsThePlace() {
        app.elapsed = { elapsedNow }
        launchedWhereIWas()
        pressKey(Key.Guide)
        awaitTag(GUIDE_TAG)
        pressKey(Key.DirectionDown)
        compose.waitUntil(TIMEOUT_MS) { kept()?.let { it.screen == ResumeScreen.GUIDE && it.line?.key == keyOf("Beta") } == true }
        fromTheGuideToTheRail()
        press(Remote.DOWN, Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitTag(SEARCH_TAG)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertEquals(ResumeScreen.GUIDE, kept()?.screen)

        awayFor(5.minutes)
        awaitTheRemoteOn(GUIDE_TAG)
        compose.waitUntil(TIMEOUT_MS) { guideTitle() == "Grand film" }
        assertEquals("never two at once", 1, relay.most())
    }

    // ---- a source that is added, a database that does not open ----

    private val imported = CountDownLatch(1)

    @After
    fun endTheImport() = imported.countDown()

    private fun load(path: String) {
        compose.onNode(hasTestTag(SourceField.LIST_URL.tag)).performTextReplacement(app.address(path))
    }

    private fun submit() {
        compose.onNode(hasText("Charger")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun assertTheListOfTheNewSourceWithNothingPlaying() {
        awaitCursor("New")
        Thread.sleep(500)
        compose.waitForIdle()
        assertFalse("the choice is for the launch", has(PLAYER_TAG))
        assertTrue(has(INSET_PLACEHOLDER_TAG))
        assertEquals("no stream", emptyList<String>(), asked())
        assertEquals(0, relay.openNow())
    }

    @Test
    fun theChoiceIsNotPlayedAgainOnceASourceIsAdded() {
        launchedOn(StartScreen.LAST_CHANNEL)
        awaitTag(PLAYER_TAG)
        awaitConnection()
        app.serveList("/other.m3u", "New")
        compose.runOnIdle { graph.sourceFlow.edit() }
        awaitTag(ADDRESS_FIELD_TAG)
        asked()
        load("/other.m3u")
        submit()
        assertTheListOfTheNewSourceWithNothingPlaying()
    }

    /** Neither what is typed in the form nor the import is given up for the screen chosen, whatever the absence. */
    @Test
    fun theFormAndTheImportOfASourceOutliveALongAbsence() {
        launchedOn(StartScreen.LAST_CHANNEL)
        awaitTag(PLAYER_TAG)
        awaitConnection()
        val downloading = CountDownLatch(1)
        app.answer("/other.m3u") {
            downloading.countDown()
            imported.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            MockResponse(body = "#EXTM3U\n#EXTINF:-1,New\nhttp://stream.invalid/new\n")
        }
        compose.runOnIdle { graph.sourceFlow.edit() }
        awaitTag(ADDRESS_FIELD_TAG)
        load("/other.m3u")
        asked()

        awayFor(6.minutes)
        assertTrue(has(ADDRESS_FIELD_TAG))
        assertFalse(has(PLAYER_TAG))
        // What was typed is still there: it is what is imported.
        submit()
        fun isImporting() = (graph.sourceFlow.state.value as? SourceState.Editing)?.progress != null
        compose.waitUntil(TIMEOUT_MS) { isImporting() && downloading.count == 0L }

        awayFor(6.minutes)
        Thread.sleep(300)
        compose.waitForIdle()
        assertTrue("the import goes on", isImporting())
        assertFalse(has(PLAYER_TAG) || has(CHANNEL_LIST_TAG))
        assertEquals("no stream", emptyList<String>(), asked())

        imported.countDown()
        compose.waitUntil(TIMEOUT_MS) { !isImporting() }
        assertTrue("${(graph.sourceFlow.state.value as? SourceState.Editing)?.failure}", graph.sourceFlow.state.value is SourceState.Watching)
        assertTheListOfTheNewSourceWithNothingPlaying()
    }

    @Test
    fun whatIsSaidOfADamagedDatabaseStaysAfterALongAbsence() {
        app.elapsed = { elapsedNow }
        opened()
        seen("Alpha")
        close()
        app.stop()
        app.database.damage()
        val damaged = app.database.readBytes()
        graph = app.start(key)
        app.routes()
        show()
        await("Données inaccessibles")
        val said = graph.sourceFlow.state.value
        assertTrue("$said", said is SourceState.Unavailable)

        awayFor(6.minutes)
        await("Données inaccessibles")
        await("Repartir de zéro")
        assertEquals(said, graph.sourceFlow.state.value)
        assertFalse(has(PLAYER_TAG) || has(CHANNEL_LIST_TAG))
        assertEquals("nothing asked for", emptyList<String>(), app.routes())
        assertTrue("nothing written over it", damaged.contentEquals(app.database.readBytes()))
    }

    /** From the channel on the whole screen to the list, whatever the levels Back goes up by. */
    private fun outOfTheList() {
        leaveLive(compose, ::back)
        awaitTag(INSET_TAG)
    }

    private companion object {
        const val ADULT = "XXX Zeta"
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    }
}
