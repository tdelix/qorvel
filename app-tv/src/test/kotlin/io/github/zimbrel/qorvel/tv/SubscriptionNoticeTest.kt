package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilDoesNotExist
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.reminders.REMINDER_TAG
import io.github.zimbrel.qorvel.tv.sources.SUBSCRIPTION_NOTICE_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The end of a subscription told as the app opens, over the whole app, from what an import kept. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class SubscriptionNoticeTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private var ahead = Duration.ZERO
    private val key = AesGcmCipher.sessionKey()
    private val start = Clock.System.now()
    private lateinit var graph: AppGraph
    private lateinit var activity: ActivityController<ComponentActivity>

    init {
        app.clock = object : Clock {
            override fun now() = Clock.System.now() + ahead
        }
    }

    /** An Xtream panel under [prefix] whose account ends [after] the start of the test. */
    private fun serve(prefix: String, after: Duration) {
        app.serveXtream(prefix)
        val end = (start + after).epochSeconds
        app.answer("$prefix/player_api.php", """{"user_info":{"auth":1,"status":"Active","exp_date":"$end"}}""")
    }

    private fun add(name: String, prefix: String) = runBlocking {
        val resolved = SourceEntry.Xtream(app.address(prefix), USER, PASSWORD).resolve()
        val id = graph.sources.await().add(name, resolved.addresses.single(), resolved.secrets)
        graph.importer.await().import(id)
    }

    private fun show() {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { QorvelTheme { QorvelApp(graph, "") } }
    }

    /** The app opened over one panel, Gamma in its list. */
    private fun openOnePanel(after: Duration = 3.days) {
        serve("/panel", after)
        graph = app.start(key)
        add("Panel", "/panel")
        show()
    }

    private fun notice(): SemanticsNodeInteraction {
        compose.waitUntilExactlyOneExists(hasTestTag(SUBSCRIPTION_NOTICE_TAG), TIMEOUT_MS)
        return compose.onNodeWithTag(SUBSCRIPTION_NOTICE_TAG)
    }

    private fun assertNoNotice() {
        compose.waitForIdle()
        compose.onNodeWithTag(SUBSCRIPTION_NOTICE_TAG).assertDoesNotExist()
    }

    private fun awaitCursor(text: String) = compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText(text), TIMEOUT_MS)

    private fun awaitInNotice(text: String) =
        compose.waitUntilExactlyOneExists(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(SUBSCRIPTION_NOTICE_TAG)), TIMEOUT_MS)

    private fun pressOnNotice(key: Key) {
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag(SUBSCRIPTION_NOTICE_TAG))).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun closeWithOk() {
        pressOnNotice(Key.DirectionCenter)
        compose.waitUntilDoesNotExist(hasTestTag(SUBSCRIPTION_NOTICE_TAG), TIMEOUT_MS)
    }

    /** Leaves the app for another one, [away] passing meanwhile, and comes back to it. */
    private fun comeBackAfter(away: Duration) {
        activity.pause().stop()
        ahead += away
        activity.restart().start().resume()
    }

    private fun date(after: Duration): String = SimpleDateFormat("d MMM y", Locale.FRENCH).format(Date((start + after).toEpochMilliseconds()))

    @Test
    fun itTellsTheSourceTheDateAndTheDaysLeftAndOkClosesIt() {
        openOnePanel()
        notice()
        awaitInNotice("Panel")
        awaitInNotice(date(3.days))
        awaitInNotice("dans 3\u00a0jours")
        closeWithOk()
        awaitCursor("Gamma")
    }

    @Test
    fun backClosesItToo() {
        openOnePanel()
        notice()
        ShadowDialog.getLatestDialog().onBackPressed()
        compose.waitUntilDoesNotExist(hasTestTag(SUBSCRIPTION_NOTICE_TAG), TIMEOUT_MS)
    }

    @Test
    fun nothingIsToldOfOneThatEndsInMoreThanSevenDays() {
        openOnePanel(after = 9.days)
        awaitCursor("Gamma")
        assertNoNotice()
    }

    @Test
    fun severalSourcesAreToldInOneWindowTheNearestEndFirst() {
        serve("/far", 6.days)
        serve("/near", 1.days + 1.hours)
        graph = app.start(key)
        add("Lointain", "/far")
        add("Proche", "/near")
        show()
        notice()
        awaitInNotice("Proche")
        awaitInNotice("Lointain")
        val top = { name: String ->
            compose.onAllNodes(hasText(name, substring = true) and hasAnyAncestor(hasTestTag(SUBSCRIPTION_NOTICE_TAG))).fetchSemanticsNodes().single().boundsInRoot.top
        }
        assertTrue("the nearest end first", top("Proche") < top("Lointain"))
        assertEquals(1, ShadowDialog.getShownDialogs().count { it.isShowing })
    }

    @Test
    fun onceADayForTheDeviceRestartIncludedThenAgainTheNextDay() {
        openOnePanel()
        notice()
        closeWithOk()
        activity.pause().stop().destroy()

        graph = app.start(key)
        show()
        awaitCursor("Gamma")
        assertNoNotice()
        comeBackAfter(1.minutes)
        awaitCursor("Gamma")
        assertNoNotice()

        comeBackAfter(1.days)
        notice()
        awaitInNotice("dans 2\u00a0jours")
    }

    /** What plays goes on under it: a box left on its channel is told too, the next day, when it comes back. */
    @Test
    fun itIsToldOverTheChannelThatPlays() {
        app.answer("/panel/live/$USER/$PASSWORD/7.ts") { app.heldStream() }
        openOnePanel()
        notice()
        closeWithOk()
        awaitCursor("Gamma")
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntilExactlyOneExists(hasTestTag(PLAYER_TAG), TIMEOUT_MS)

        comeBackAfter(1.days)
        notice()
        compose.onNodeWithTag(PLAYER_TAG).assertExists()
        closeWithOk()
        compose.onNodeWithTag(PLAYER_TAG).assertExists()
    }

    /** The last channel opens by itself at the launch, whole screen: the notice comes over it and the channel goes on. */
    @Test
    fun itIsToldOverTheLastChannelThatOpensAtTheLaunch() {
        app.answer("/panel/live/$USER/$PASSWORD/7.ts") { app.heldStream() }
        openOnePanel()
        notice()
        closeWithOk()
        awaitCursor("Gamma")
        runBlocking {
            val channel = graph.channelLists().filterNotNull().first().channels.entries.first { it.value.name == "Gamma" }.key
            graph.watched(graph.profile.filterNotNull().first().id, channel, 10.seconds).join()
        }
        activity.pause().stop().destroy()
        ahead += 1.days
        graph = app.start(key)
        show()
        notice()
        compose.waitUntilExactlyOneExists(hasTestTag(PLAYER_TAG), TIMEOUT_MS)
        closeWithOk()
        compose.onNodeWithTag(PLAYER_TAG).assertExists()
    }

    /** Nor is the day counted: the adult who takes the box back is told at the next opening. */
    @Test
    fun aChildsProfileIsToldNothing() {
        serve("/panel", 3.days)
        graph = app.start(key)
        add("Panel", "/panel")
        val (main, child) = runBlocking {
            graph.database.await()
            val main = checkNotNull(graph.profile.first { it != null }).id
            assertTrue(graph.createProfile("Léa", Pin.of(CODE)).await().isMade)
            val child = graph.profiles().first { it.size == 2 }.single { it.name == "Léa" }.id
            assertTrue(graph.useProfile(child).await())
            main to child
        }
        show()
        awaitCursor("Gamma")
        assertNoNotice()
        comeBackAfter(1.minutes)
        awaitCursor("Gamma")
        assertNoNotice()

        runBlocking {
            val pass = (graph.pin(child).attempt(Pin.of(CODE)!!) as PinAttempt.Right).pass
            assertTrue(graph.useProfile(main, pass).await())
        }
        awaitCursor("Gamma")
        assertNoNotice()
        comeBackAfter(1.minutes)
        notice()
    }

    /** One window at a time: a reminder that comes due meanwhile waits for it. */
    @Test
    fun aDueReminderWaitsForIt() {
        openOnePanel()
        notice()
        runBlocking {
            withTimeout(TIMEOUT_MS) {
                val profile = checkNotNull(graph.profile.first { it != null }).id
                val gamma = graph.channelLists().filterNotNull().first().channels.entries.single { it.value.name == "Gamma" }.key
                val programme = ListedProgramme(start - 10.minutes, start + 1.hours, "Grand film")
                assertEquals(ReminderEnd.DONE, graph.reminders(profile).set(gamma, programme).await())
                // Due by now: only the notice keeps it from being told.
                graph.reminders(profile).due("fr").first { it.isNotEmpty() }
            }
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()
        closeWithOk()
        compose.waitUntilExactlyOneExists(hasTestTag(REMINDER_TAG), TIMEOUT_MS)
    }

    private companion object {
        const val CODE = "2580"
    }
}
