package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.reminders.REMINDER_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** A reminder over the whole app: its list and its guide come from a server. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class ReminderTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES)
    private lateinit var graph: AppGraph
    private lateinit var activity: ActivityController<ComponentActivity>

    private fun programme(channel: String, from: Long, to: Long, title: String) =
        """<programme start="${now.plusMinutes(from).format(XMLTV)}" stop="${now.plusMinutes(to).format(XMLTV)}" channel="$channel"><title>$title</title></programme>"""

    private fun serve(second: String = "Beta") {
        app.answer(
            "/list.m3u",
            "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\",Alpha\n${app.address("/alpha.ts")}\n#EXTINF:-1 tvg-id=\"two.fr\",$second\n${app.address("/beta.ts")}\n",
        )
        app.answer(
            "/guide.xml",
            """<tv><channel id="one.fr"/><channel id="two.fr"/>${programme("one.fr", -90, 60, "Journal")}${programme("one.fr", 60, 120, "Magazine")}${programme("two.fr", -30, 60, "Grand film")}</tv>""",
        )
    }

    private fun show() {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { QorvelTheme { QorvelApp(graph, app.address("/list.m3u")) } }
    }

    private fun press(keys: List<Key>) = keys.forEach { key ->
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun awaitCursor(vararg texts: String) =
        compose.waitUntilExactlyOneExists(texts.fold(hasTestTag(LIST_CURSOR_TAG)) { found, text -> found.and(hasText(text)) }, TIMEOUT_MS)

    /** The screens go on meanwhile: it may be one of them that takes the last one off. */
    private fun awaitNone(profile: String) = compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.reminders(profile).all("fr").first() }.isEmpty() }

    private suspend fun remindersOf(profile: String, size: Int): List<ShownReminder> = graph.reminders(profile).all("fr").first { it.size == size }

    @Test
    fun aReminderIsOfTheProfileThatSetItAndOutlivesTheApp() {
        serve()
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        show()
        awaitCursor("Alpha")
        compose.waitUntilExactlyOneExists(hasText("Magazine"), TIMEOUT_MS)
        press(listOf(Key.DirectionRight, Key.DirectionDown))
        awaitCursor("Magazine")
        press(listOf(Key.DirectionCenter))
        awaitCursor("Magazine", "Rappel mis")
        activity.pause().stop().destroy()

        graph = app.start(key)
        runBlocking {
            graph.database.await()
            val main = checkNotNull(graph.profile.value).id
            val kept = remindersOf(main, size = 1).single()
            assertEquals("Magazine" to ReminderState.KEPT, kept.title to kept.state)
            assertTrue(graph.createProfile("Léa").await().isMade)
            val second = graph.profiles().first { it.size == 2 }.single { it.name == "Léa" }.id
            assertEquals(emptyList<ShownReminder>(), remindersOf(second, size = 0))
            assertEquals("another profile cannot take it off", ReminderEnd.DONE, graph.reminders(second).remove(listOf(kept)).await())
            assertEquals(1, remindersOf(main, size = 1).size)
            assertEquals(ReminderEnd.DONE, graph.reminders(main).remove(listOf(kept)).await())
            remindersOf(main, size = 0)
        }
    }

    private val film get() = ListedProgramme(now.minusMinutes(30).toKotlin(), now.plusMinutes(60).toKotlin(), "Grand film")

    private fun main() = checkNotNull(graph.profile.value).id

    /** A reminder of what Beta shows now, or of what Alpha shows next. */
    private fun remind(profile: String = main(), channel: String = "Beta") = runBlocking {
        val lists = graph.channelLists().filterNotNull().first()
        val on = lists.channels.entries.single { it.value.name == channel }.key
        val programme = if (channel == "Beta") film else ListedProgramme(now.plusMinutes(60).toKotlin(), now.plusMinutes(120).toKotlin(), "Magazine")
        assertEquals(ReminderEnd.DONE, graph.reminders(profile).set(on, programme).await())
    }

    private fun OffsetDateTime.toKotlin() = Instant.fromEpochSeconds(toEpochSecond())

    private fun awaitReminder(title: String) {
        compose.waitUntilExactlyOneExists(hasText(title) and hasAnyAncestor(hasTestTag(REMINDER_TAG)), TIMEOUT_MS)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun pressOnReminder(key: Key) {
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag(REMINDER_TAG))).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private val streams = mutableListOf<String>()

    private fun awaitStream(name: String) = compose.waitUntil(TIMEOUT_MS) {
        streams += app.routes().filter { it.endsWith(".ts") }
        streams.lastOrNull() == name
    }

    private fun open() {
        serve()
        graph = app.start()
        show()
        awaitCursor("Alpha")
        compose.waitUntilExactlyOneExists(hasText("Magazine"), TIMEOUT_MS)
    }

    @Test
    fun whatStartsIsWatchedFromTheChannelThatPlays() {
        open()
        press(listOf(Key.DirectionCenter))
        awaitStream("/alpha.ts")
        remind()
        awaitReminder("Grand film")
        pressOnReminder(Key.DirectionCenter)
        awaitStream("/beta.ts")
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        awaitNone(main())

        // It plays already: nothing is to be told.
        remind()
        awaitNone(main())
        compose.waitForIdle()
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()
    }

    /**
     * Watched from a reminder, a channel has the group its number would give it, not one of the user that comes first: the zap goes
     * round it, and the list opens on it.
     */
    @Test
    fun aChannelWatchedFromAReminderHasTheGroupItsNumberWouldGiveIt() {
        open()
        runBlocking {
            val lists = graph.channelLists().filterNotNull().first()
            val beta = lists.channels.entries.single { it.value.name == "Beta" }.key
            val profile = graph.overlayEditor.await().profile(ProfileStore(graph.database.await(), graph.clock).current().id)
            profile.createGroup("Soir", null, listOf(Delivered(beta, "Beta", null)))
        }
        press(listOf(Key.DirectionLeft))
        compose.waitUntilAtLeastOneExists(hasText("Soir", substring = true), TIMEOUT_MS)
        press(listOf(Key.DirectionRight))
        press(listOf(Key.DirectionCenter))
        awaitStream("/alpha.ts")
        remind()
        awaitReminder("Grand film")
        pressOnReminder(Key.DirectionCenter)
        awaitStream("/beta.ts")
        press(listOf(Key.ChannelUp))
        awaitStream("/alpha.ts")
        press(listOf(Key.DirectionLeft))
        awaitCursor("Alpha")
        press(listOf(Key.DirectionUp))
        awaitCursor("Beta")
    }

    @Test
    fun ignoredItLeavesTheListAsItWas() {
        open()
        press(listOf(Key.DirectionDown))
        remind()
        awaitReminder("Grand film")
        pressOnReminder(Key.DirectionRight)
        pressOnReminder(Key.DirectionCenter)
        awaitNone(main())
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()
        awaitCursor("Beta")
        compose.onNodeWithTag(PLAYER_TAG).assertDoesNotExist()
    }

    /** The time passes while another app is in front: it is told on the way back. */
    @Test
    fun oneWhoseTimeCameMeanwhileIsToldBackInFront() {
        var ahead = Duration.ZERO
        app.clock = object : Clock { override fun now() = Clock.System.now() + ahead }
        open()
        remind(channel = "Alpha")
        compose.waitUntilExactlyOneExists(hasText("Rappel mis"), TIMEOUT_MS)
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()
        activity.pause().stop()
        ahead = 65.minutes
        activity.restart().start().resume()
        awaitReminder("Magazine")
    }

    @Test
    fun onlyThoseOfTheProfileInUseAreTold() {
        open()
        val second = runBlocking {
            assertTrue(graph.createProfile("Léa").await().isMade)
            graph.profiles().first { it.size == 2 }.single { it.name == "Léa" }.id
        }
        val main = main()
        remind(second)
        compose.waitForIdle()
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()
        runBlocking { assertTrue(graph.useProfile(second).await()) }
        awaitReminder("Grand film")
        ShadowDialog.getLatestDialog().onBackPressed()
        awaitNone(second)

        remind(main)
        compose.waitForIdle()
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()
        runBlocking { assertTrue(graph.useProfile(main).await()) }
        awaitReminder("Grand film")
    }

    /** It is kept, and the banner does not come back with the profile. */
    @Test
    fun leftWithoutAnAnswerItIsNotToldAgainAfterAnotherProfile() {
        open()
        val main = main()
        val second = runBlocking {
            assertTrue(graph.createProfile("Léa").await().isMade)
            graph.profiles().first { it.size == 2 }.single { it.name == "Léa" }.id
        }
        remind()
        awaitReminder("Grand film")
        compose.mainClock.advanceTimeBy(65_000)
        compose.waitForIdle()
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()

        listOf(second, main).forEach { id ->
            runBlocking { assertTrue(graph.useProfile(id).await()) }
            compose.waitUntil(TIMEOUT_MS) { main() == id }
            awaitCursor("Alpha")
        }
        press(listOf(Key.DirectionDown))
        awaitCursor("Beta")
        runBlocking { remindersOf(main, size = 1) }
        compose.waitForIdle()
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()
    }

    /** No channel of the profile shows there: the source it is on opens again. */
    @Test
    fun itIsToldOverTheFormOfTheSourcesToo() {
        open()
        val (main, beta) = main() to runBlocking { graph.channelLists().filterNotNull().first() }.channels.entries.single { it.value.name == "Beta" }.key
        compose.runOnIdle { graph.sourceFlow.edit() }
        compose.waitUntilAtLeastOneExists(hasTestTag(ADDRESS_FIELD_TAG), TIMEOUT_MS)
        runBlocking { graph.reminders(main).set(beta, film).await() }
        awaitReminder("Grand film")
        pressOnReminder(Key.DirectionCenter)
        awaitStream("/beta.ts")
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
    }

    /** The question asked before the app is left would keep the remote. */
    @Test
    fun watchedOverTheQuestionToLeaveItClosesIt() {
        open()
        val child = runBlocking {
            assertTrue(graph.createProfile("Léa", Pin.of("2580")).await().isMade)
            graph.profiles().first { it.size == 2 }.single { it.name == "Léa" }.id.also { assertTrue(graph.useProfile(it).await()) }
        }
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == child }
        // For the list of the other one to go.
        compose.mainClock.advanceTimeBy(1_000)
        awaitCursor("Alpha")
        leaveTheList(compose) { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitUntilExactlyOneExists(hasTestTag(QUIT_DIALOG_TAG), TIMEOUT_MS)
        compose.onNode(hasTestTag(RAIL_TAG)).assertExists()
        remind(child)
        awaitReminder("Grand film")
        pressOnReminder(Key.DirectionCenter)
        awaitStream("/beta.ts")
        compose.onNodeWithTag(QUIT_DIALOG_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
    }

    /** It is told, and played, as long as the PIN of the profile shows its channel: neither before nor after. */
    @Test
    fun oneOfAnAdultChannelIsToldOnlyWhileThoseShow() {
        serve(second = "XXX Zeta")
        graph = app.start()
        show()
        awaitCursor("Alpha")
        val pass = runBlocking {
            val source = graph.sources.await().all().single().id
            val adult = Channel(source, graph.channels.await().names(source).single { it.name == "XXX Zeta" }.key)
            assertEquals(ReminderEnd.DONE, graph.reminders(main()).set(adult, film).await())
            checkNotNull(graph.createPin(main(), Pin.of("2580")!!).await())
        }
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()
        compose.onNode(hasText("Grand film")).assertDoesNotExist()
        assertEquals(1, runBlocking { remindersOf(main(), size = 1) }.size)

        compose.runOnIdle { graph.showAdults(pass) }
        awaitReminder("Grand film")
        compose.runOnIdle { graph.hideAdults() }
        compose.waitUntilDoesNotExist(hasTestTag(REMINDER_TAG), TIMEOUT_MS)
        awaitCursor("Alpha")
        compose.onNodeWithTag(REMINDER_TAG).assertDoesNotExist()

        compose.runOnIdle { graph.showAdults(pass) }
        awaitReminder("Grand film")
        pressOnReminder(Key.DirectionCenter)
        awaitStream("/beta.ts")
        awaitNone(main())
    }

    private companion object {
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    }
}
