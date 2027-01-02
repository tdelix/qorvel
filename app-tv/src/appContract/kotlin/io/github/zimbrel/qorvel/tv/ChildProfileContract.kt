package io.github.zimbrel.qorvel.tv

import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ActivityScenario
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_GROUPS_TAG
import io.github.zimbrel.qorvel.tv.groups.GROUPS_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.groups.GROUPS_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.live.BLOCKED_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.remote.GestureTiming
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.settings.RENAMES_TAG
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.work.RefreshTask
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import java.io.File
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Read by run-instrumented-tests.sh too. */
internal const val STEP_TAG = "QorvelContract"

/**
 * A child's profile over the whole app, from a list and its guide to the stream, with the keys of the remote alone: no screen names what is for adults,
 * and nothing of a programme above its age limit is asked for, seen or heard. Passed on the JVM, then on a device, where the picture is
 * looked at too. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
abstract class ChildProfileContract {

    @get:Rule
    val compose = createEmptyComposeRule()

    protected abstract val context: Context

    /** Logged as it is reached: where a test was is then known even when nothing more comes of it. */
    protected fun step(what: String) {
        Log.i(STEP_TAG, what)
    }

    /** For what looks at the screen by itself: the app goes on meanwhile, whose time is that of the test. */
    protected fun goOn(millis: Long) {
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    /** Waits until the picture of the streams is on the screen, whole or in its corner. */
    protected open fun awaitPicture() = Unit

    /** Fails if it shows anywhere, or comes back soon. */
    protected open fun assertNoPicture() = Unit

    private val server = MockWebServer()
    private val over = CountDownLatch(1)
    private val requests = CopyOnWriteArrayList<String>()

    /** The streams the app reads. */
    private val opened = AtomicInteger()
    private lateinit var graph: AppGraph
    private lateinit var scenario: ActivityScenario<MainActivity>
    private var list = ""
    private var guide = ""

    @Volatile
    private var later = Duration.ZERO

    private val clock = object : Clock { override fun now() = Clock.System.now() + later }

    @Before
    fun openTheApp() {
        step("opening the server and the database")
        val streams = TestStreams.dispatcher()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                requests += path
                return when {
                    path == "/list.m3u" -> MockResponse(body = list)
                    path == "/guide.xml" -> MockResponse(body = guide)
                    path.startsWith("/logo") -> MockResponse(code = 404)
                    else -> streams.dispatch(request).run { body?.let { newBuilder().body(Endless(it)).build() } ?: this }
                }
            }
        }
        server.start(InetAddress.getByName(LOOPBACK), 0)
        val apart = Apart(context)
        apart.deleteDatabase(DATABASE)
        val key = AesGcmCipher.sessionKey()
        graph = AppGraph(
            apart, Dispatchers.IO, clock, Instant.fromEpochSeconds(1_700_000_000L), DATABASE,
            deviceKey = object : DeviceKey {
                override fun existing() = key
                override fun create() = key
            },
            // Never GitHub: nothing answers on this port.
            updateApiUrl = { "http://127.0.0.1:1" },
            refreshTasks = { _, _ -> NoTasks },
        )
    }

    @After
    fun closeTheApp() {
        if (::scenario.isInitialized) {
            step("emptying the screen")
            scenario.onActivity { it.setContent {} }
            step("closing the screen")
            scenario.close()
        }
        step("closing the database")
        graph.close()
        step("closing the server")
        over.countDown()
        server.close()
        step("closed")
    }

    /** A live does not end: [stream], then next to nothing, on a connection that stays open until the app closes it. */
    private inner class Endless(private val stream: MockResponseBody) : MockResponseBody {
        override val contentLength = -1L

        override fun writeTo(sink: BufferedSink) {
            opened.incrementAndGet()
            try {
                stream.writeTo(sink)
                do sink.write(NULL_PACKET).flush() while (!over.await(50, TimeUnit.MILLISECONDS))
            } finally {
                opened.decrementAndGet()
            }
        }
    }

    /** Beside the app that runs already, which keeps its files. */
    private class Apart(app: Context) : ContextWrapper(app) {
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = File(super.getCacheDir(), "child-contract").apply { mkdirs() }
    }

    private object NoTasks : RefreshTasks {
        override suspend fun all(): Map<String, RefreshTask> = emptyMap()
        override suspend fun plan(sourceId: String, interval: Duration, at: Instant) = Unit
        override suspend fun cancel(sourceId: String) = Unit
    }

    private fun url(path: String) = "http://$LOOPBACK:${server.port}$path"

    private fun channel(id: String, name: String, group: String, stream: String) =
        "#EXTINF:-1 tvg-id=\"$id\" tvg-logo=\"${url("/logo-$id.png")}\" group-title=\"$group\",$name\n${url(stream)}\n"

    private val started = Clock.System.now()

    private fun programme(channel: String, from: Int, to: Int, title: String, rating: String = "") =
        "<programme start=\"${xmltv(started + from.minutes)}\" stop=\"${xmltv(started + to.minutes)}\" channel=\"$channel\"><title>$title</title>$rating</programme>"

    private fun xmltv(at: Instant) =
        SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(at.toEpochMilliseconds())) + " +0000"

    /** Shows the app on [channels] and their [programmes], to the profile of an adult. */
    private fun show(channels: String, programmes: String) {
        list = "#EXTM3U url-tvg=\"${url("/guide.xml")}\"\n$channels"
        guide = "<tv>${IDS.joinToString("") { "<channel id=\"$it\"/>" }}$programmes</tv>"
        step("opening the screen")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity -> activity.setContent { InterfaceLanguage("fr") { QorvelTheme { QorvelApp(graph, url("/list.m3u")) } } } }
        awaitCursor("Alpha")
        step("the list shows")
    }

    /** The profile of a child, in use from then on. */
    private fun useAChilds(cap: Int? = null) {
        step("to the profile of a child")
        runBlocking {
            assertTrue(graph.createProfile("Small", Pin.of(CODE)).await().isMade)
            val child = graph.profiles().first { all -> all.any { it.isChild } }.first { it.isChild }
            if (cap != null) assertTrue(graph.capRating(child.id, cap).await())
            assertTrue(graph.useProfile(child.id).await())
        }
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.isChild == true }
        awaitCursor("Alpha")
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun await(matcher: SemanticsMatcher) = waitFor(matcher.description) { exists(matcher) }

    private fun awaitCursor(text: String) =
        waitFor("the cursor on $text") { compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG) and hasText(text)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }

    /** Waits for [condition]; when it never comes, says in the log what the screen and the threads were doing, then fails as it did. */
    private fun waitFor(what: String, condition: () -> Boolean) {
        try {
            compose.waitUntil(TIMEOUT_MS, condition)
        } catch (stuck: ComposeTimeoutException) {
            Log.e(STEP_TAG, "still waiting after $TIMEOUT_MS ms for: $what")
            runCatching { said().distinct().take(40).forEach { Log.e(STEP_TAG, "on the screen: $it") } }
            Thread.getAllStackTraces().entries.take(80).forEach { (thread, frames) ->
                Log.e(STEP_TAG, "thread ${thread.name} (${thread.state}): ${frames.take(7).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }}")
            }
            throw stuck
        }
    }

    private fun press(vararg keys: Remote) = keys.forEach { pressed ->
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(pressed.key) }
        compose.waitForIdle()
    }

    /** The keys of the remote that are pressed. */
    private enum class Remote(val key: Key) {
        UP(Key.DirectionUp), DOWN(Key.DirectionDown), LEFT(Key.DirectionLeft), RIGHT(Key.DirectionRight), OK(Key.DirectionCenter),
        ENTER(Key.Enter), NEXT(Key.ChannelDown), CHANNEL_UP(Key.ChannelUp), GUIDE(Key.Guide), SEARCH(Key.Search)
    }

    private fun back() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        // Past the wait for a second press.
        compose.mainClock.advanceTimeBy(GestureTiming.DEFAULT_DOUBLE_TAP_MILLIS + 100)
        compose.waitForIdle()
    }

    /**
     * From a channel that has the screen to itself, to it in the list: a Back may only hide its banner, which a stream that ends shows
     * again. The list opens on the column of the groups, the channel one Right away.
     */
    private fun backToTheList() {
        repeat(MOST_BACKS) {
            step("back to the list")
            back()
            // The list takes a moment to come: a Back too many would leave it.
            if (runCatching { compose.waitUntil(COMING_MS) { exists(hasTestTag(INSET_TAG)) } }.isSuccess) {
                press(Remote.RIGHT)
                return
            }
        }
        throw AssertionError("the list does not come")
    }

    /** Out of the screen [tag] by Back, one level after the other, each of which is to pass [look]. */
    private fun backOutOf(tag: String, look: () -> Unit = {}) {
        repeat(MOST_BACKS) {
            back()
            if (!exists(hasTestTag(tag))) return
            look()
        }
        throw AssertionError("Back does not leave $tag")
    }

    /** All that the screen says, shown or read aloud. */
    private fun said(): List<String> = compose.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.config.said() }

    private fun SemanticsConfiguration.said() =
        getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(getOrNull(SemanticsProperties.EditableText)?.text, getOrNull(SemanticsProperties.StateDescription))

    private fun adultsSaid() = ADULT_WORDS.filter { word -> said().any { word in it } }

    private fun assertNothingForAdults(where: String) {
        step("looking at $where")
        compose.waitForIdle()
        assertEquals(where, emptyList<String>(), adultsSaid())
    }

    private fun cursor() = compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG)).fetchSemanticsNodes().map { it.positionInRoot to it.config.said() }

    /**
     * Round each group, from the first one to the last, each line with its programmes: the list shows one group at a time, and Chaîne
     * − and Chaîne + go from group to group. The remote is back on the first line of the first group.
     */
    private fun walkTheList(where: String) {
        val seen = mutableListOf<String>()
        fun toTheEnd(key: Remote) {
            repeat(MOST_LINES) {
                val before = cursor()
                press(key)
                if (cursor() == before) return
            }
            throw AssertionError("the list has no end")
        }
        fun roundTheGroup() {
            val first = cursor()
            repeat(MOST_LINES) {
                seen += cursor().flatMap { (_, said) -> said }
                assertNothingForAdults("the list, $where")
                press(Remote.RIGHT)
                assertNothingForAdults("the programmes, $where")
                press(Remote.LEFT)
                press(Remote.DOWN)
                if (cursor() == first) return
            }
            throw AssertionError("the group has no end")
        }
        // Chaîne − up to the first group, then Chaîne + from each group to the next one.
        toTheEnd(Remote.NEXT)
        repeat(MOST_LINES) {
            roundTheGroup()
            val before = cursor()
            press(Remote.CHANNEL_UP)
            if (cursor() == before) {
                toTheEnd(Remote.NEXT)
                assertTrue("$seen, $where", listOf("Alpha", "Beta").all { name -> seen.any { name in it } })
                return
            }
        }
        throw AssertionError("the list has no last group")
    }

    /** The setting [title] of [section], from a channel of the list. */
    private fun openOfTheList(title: String, section: String = "Rangement") {
        // One level more where the countries have their own.
        repeat(MOST_LEVELS) { if (!isOn("TV")) press(Remote.LEFT) }
        // Past the profile, which is first.
        press(Remote.UP, Remote.UP)
        awaitOn("Réglages")
        press(Remote.OK)
        awaitOn("Lecture")
        repeat(MOST_LINES) { if (!isOn(section)) press(Remote.DOWN) }
        press(Remote.RIGHT)
        repeat(MOST_LINES) { if (!isOn(title)) press(Remote.DOWN) }
        press(Remote.OK)
    }

    /** By the settings, from a channel of the list and back to it: the groups of the list are then those of [ranking]. */
    private fun rankBy(ranking: ChannelRanking) {
        openOfTheList("Classer les chaînes", "Liste et guide")
        val name = when (ranking) {
            ChannelRanking.COUNTRY -> "Pays"
            ChannelRanking.THEME -> "Thème"
            ChannelRanking.COUNTRY_THEME -> "Pays + thème"
        }
        compose.waitUntil(TIMEOUT_MS) { exists(isDialog()) }
        repeat(RANKINGS) { press(Remote.UP) }
        repeat(RANKINGS) { if (!isOn(name)) press(Remote.DOWN) }
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.ranking() } == ranking }
        compose.waitUntil(TIMEOUT_MS) { !exists(isDialog()) }
        assertNothingForAdults("the settings of the list")
        // The setting, then its section: the panel closes on the list it was opened from.
        repeat(2) { back() }
        fromTheGroupsToAChannel()
    }

    /** The groups of the settings: each way to see them, with the channels of each. */
    private fun walkTheGroups() {
        openOfTheList("Corriger les groupes")
        await(hasTestTag(GROUPS_TAG))
        await(hasTestTag(GROUPS_CURSOR_TAG))
        press(Remote.UP, Remote.LEFT)
        listOf("Fournisseur", "Par pays", "Global").forEach { mode ->
            awaitOn(mode, hasTestTag(GROUPS_CURSOR_TAG))
            assertNothingForAdults("the groups by themselves, $mode")
            repeat(MOST_GROUPS) {
                press(Remote.DOWN, Remote.RIGHT)
                assertNothingForAdults("the groups of the settings, $mode")
                press(Remote.LEFT)
            }
            repeat(MOST_GROUPS) { press(Remote.UP) }
            press(Remote.RIGHT)
        }
        // The groups, their setting, then its section.
        repeat(3) { back() }
        fromTheGroupsToAChannel()
        awaitCursor("Alpha")
    }

    private fun isOn(text: String, where: SemanticsMatcher = isFocused()) = compose.onAllNodes(where and hasText(text)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun awaitOn(text: String, where: SemanticsMatcher = isFocused()) = waitFor("the focus on $text") { isOn(text, where) }

    /** The settings closed: the list as it was left for the rail, from its groups, then the channel it is on. */
    private fun fromTheGroupsToAChannel() {
        waitFor("the settings closed") { !exists(hasTestTag(SETTINGS_TAG)) && !exists(hasTestTag(RAIL_TAG)) }
        waitFor("the focus on the list") { exists(isFocused() and hasTestTag(CHANNEL_LIST_TAG)) }
        await(hasTestTag(LIST_CURSOR_TAG))
        val inTheGroups = hasTestTag(LIST_CURSOR_TAG) and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG))
        repeat(MOST_LEVELS) { if (exists(inTheGroups)) press(Remote.RIGHT) }
        assertTrue("the remote is on a channel", !exists(inTheGroups))
    }

    private fun search(text: String) {
        step("searching for $text")
        compose.onNode(hasSetTextAction()).performTextReplacement(text)
        // Past the wait for the text to rest.
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    @Test
    fun noScreenNamesWhatIsForAdults() {
        show(
            channel("alpha", "Alpha", "News", RED) + channel("zeta", "XXX Zeta", "News", FOR_ADULTS) + channel("beta", "Beta", "News", GREEN) + channel("night", "Minuit", "Adultes", FOR_ADULTS),
            IDS.joinToString("") { id -> programme(id, -10, 60, if (id in ADULT_IDS) "Film interdit" else "Film $id") + programme(id, 60, 120, if (id in ADULT_IDS) "Suite interdite" else "Suite $id") },
        )
        // They are there, and their guide: their PIN shows them to the adult.
        suspend fun found() = graph.foundProgrammes(SearchQuery.of("film")!!, "fr", 10).let { it.onAir + it.past + it.coming }.map { it.title }.toSet()
        compose.waitUntil(TIMEOUT_MS) { runBlocking { found() } == setOf("Film alpha", "Film beta") }
        assertNothingForAdults("an adult without the PIN")
        val main = runBlocking { graph.profile.filterNotNull().first().id }
        graph.showAdults(checkNotNull(runBlocking { graph.createPin(main, Pin.of("2468")!!).await() }))
        compose.waitUntil(TIMEOUT_MS) { adultsSaid().containsAll(listOf("Zeta", "Minuit")) }
        compose.waitUntil(TIMEOUT_MS) { runBlocking { "Film interdit" in found() } }

        useAChilds()
        requests.clear()
        await(hasText("Film alpha", substring = true))
        // Each line has its own too, not only the selected one.
        await(hasText("Film beta"))
        repeat(RANKINGS) { ranking ->
            walkTheList("ranking $ranking")
            val now = runBlocking { graph.ranking() }
            rankBy(ChannelRanking.entries[(now.ordinal + 1) % ChannelRanking.entries.size])
            press(Remote.LEFT)
            assertNothingForAdults("the groups, ranking $ranking")
            press(Remote.RIGHT)
        }
        awaitCursor("Alpha")

        walkTheGroups()
        press(Remote.GUIDE)
        await(hasTestTag(GUIDE_TAG))
        await(hasText("Film beta", substring = true))
        assertNothingForAdults("the guide")
        repeat(4) { press(Remote.DOWN) }
        assertNothingForAdults("the end of the guide")

        press(Remote.SEARCH)
        await(hasTestTag(SEARCH_TAG))
        search("film")
        await(hasText("Film beta", substring = true))
        assertNothingForAdults("a search for programmes")
        listOf("zeta", "minuit", "interdit").forEach { word ->
            search(word)
            await(hasText("Aucun résultat", substring = true))
            // Only what was typed.
            assertEquals(emptyList<String>(), said().filter { text -> ADULT_WORDS.any { it in text } && text != word })
        }
        assertEquals(setOf("Film alpha", "Film beta"), runBlocking { found() })
        // To the rail and by it to the list, then from the guide through the column of its groups.
        backOutOf(SEARCH_TAG)
        awaitOn("Rechercher")
        // Under it, only what was typed.
        assertEquals(emptyList<String>(), said().filter { text -> ADULT_WORDS.any { it in text } && text != "interdit" })
        // Neither the movies nor the series are among its entries.
        press(Remote.UP, Remote.OK)
        awaitCursor("Alpha")
        press(Remote.GUIDE)
        await(hasTestTag(GUIDE_TAG))
        backOutOf(GUIDE_TAG) { assertNothingForAdults("the groups of the guide") }
        awaitOn("TV")
        press(Remote.OK)
        awaitCursor("Alpha")

        // From one channel to the next, all of them and back, then in the corner.
        press(Remote.OK)
        awaitRequest(RED)
        step("until the picture shows")
        awaitPicture()
        // The same stream on the whole screen.
        press(Remote.OK)
        repeat(CHANNELS_LEFT * 2) {
            press(Remote.NEXT)
            assertNothingForAdults("the banner")
        }
        // Back on the first: a channel only passed by may open no stream, the next one taking its turn.
        awaitRequest(RED, times = 2)
        backToTheList()
        walkTheList("over what plays")
        press(Remote.GUIDE)
        await(hasTestTag(GUIDE_TAG))
        assertNothingForAdults("the guide over what plays")
        assertEquals("asked of the provider", emptyList<String>(), requests.filter { it == FOR_ADULTS })
        assertTrue("its logos", ADULT_IDS.none { id -> "/logo-$id.png" in requests })
    }

    /** Those that the adult organised and that their provider renamed since. */
    @Test
    fun noRenamedChannelNamesWhatIsForAdults() {
        val stays = channel("alpha", "Alpha", "News", RED)
        show(stays + channel("gamma", "Gamma", "News", GREEN) + channel("zeta", "XXX Zeta", "News", FOR_ADULTS), programmes = "")
        runBlocking {
            val main = graph.profile.filterNotNull().first().id
            graph.showAdults(checkNotNull(graph.createPin(main, Pin.of("2468")!!).await()))
            val all = graph.channelLists().filterNotNull().first { it.channels.size == 3 }.channels.filterValues { it.name != "Alpha" }.keys
            val organized = graph.overlayEditor.await().profile(main)
            for (channel in all) organized.addFavourite(checkNotNull(graph.effectiveLists.await().delivered(channel)))
            list = "#EXTM3U\n" + stays + channel("gamma-2", "Gamma HD", "News", GREEN) + channel("zeta-2", "XXX Zeta HD", "News", FOR_ADULTS)
            graph.importer.await().import(all.first().sourceId)
            graph.refreshLate().join()
            graph.renames().first { it.size == 2 }
        }

        useAChilds()
        openOfTheList("Changements de nom")
        await(hasTestTag(RENAMES_TAG))
        await(hasText("Gamma HD", substring = true))
        assertNothingForAdults("the renamed channels")
        press(Remote.OK)
        assertNothingForAdults("the question about one")
    }

    private fun awaitRequest(stream: String, times: Int = 1) {
        step("until $stream is asked for")
        compose.waitUntil(TIMEOUT_MS) { requests.count { it == stream } >= times }
    }

    @Test
    fun aProgrammeAboveTheLimitIsNeitherSeenNorAskedForUntilThePin() {
        val rated = "<rating system=\"CSA\"><value>-16</value></rating>"
        show(
            channel("alpha", "Alpha", "News", RED) + channel("beta", "Beta", "News", GREEN),
            programme("alpha", -10, 60, "Film alpha", rated) + programme("beta", -10, 30, "Film beta") + programme("beta", 30, 90, "Suite beta", rated),
        )
        compose.waitUntil(TIMEOUT_MS) { exists(hasText("Film alpha", substring = true)) }
        useAChilds(cap = 12)

        // In the window first, then on the whole screen.
        press(Remote.OK)
        await(hasTestTag(BLOCKED_TAG))
        press(Remote.OK)
        await(hasText("16 ans", substring = true))
        step("looking for a picture")
        assertNoPicture()
        assertEquals(emptyList<String>(), requests.filter { it == RED })

        // In the corner there is no room for a PIN, and its keys are those of the list.
        backToTheList()
        assertTrue(exists(hasTestTag(BLOCKED_TAG)))
        assertTrue("the reason", !exists(hasText("16 ans", substring = true)))
        step("looking for a picture")
        assertNoPicture()
        assertEquals(emptyList<String>(), requests.filter { it == RED })
        assertTrue(!exists(hasTestTag(PIN_FIELD_TAG)))

        // Another one plays, until what follows is above the limit too: its last picture goes with it.
        press(Remote.DOWN)
        awaitCursor("Beta")
        press(Remote.OK)
        awaitRequest(GREEN)
        step("until the picture shows")
        awaitPicture()
        assertTrue(!exists(hasTestTag(BLOCKED_TAG)))
        step("half an hour later")
        later = 31.minutes
        // Read at once, rather than when the clock is next looked at.
        runBlocking { graph.guides.await().run { all().single().let { update(it.id, offsetMinutes = 0, refreshIntervalMs = 86_400_000) } } }
        await(hasTestTag(BLOCKED_TAG))
        // Neither its picture nor its sound: it is no longer read.
        compose.waitUntil(TIMEOUT_MS) { opened.get() == 0 }
        requests.clear()
        step("looking for a picture")
        assertNoPicture()
        backToTheList()
        step("looking for a picture")
        assertNoPicture()
        // Its group first, then the rail, which gives the list back, for OK on the channel to give it the whole screen.
        backOutOf(CHANNEL_LIST_TAG) { assertTrue("on the way out of the list", exists(hasTestTag(BLOCKED_TAG))) }
        press(Remote.RIGHT, Remote.RIGHT, Remote.OK)

        press(Remote.OK)
        await(hasTestTag(PIN_FIELD_TAG))
        assertEquals(emptyList<String>(), requests.filter { it == GREEN })
        assertEquals(0, opened.get())
        step("typing the PIN")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement(CODE)
        press(Remote.ENTER)
        awaitRequest(GREEN)
        step("until the picture shows")
        awaitPicture()
        assertTrue(!exists(hasTestTag(BLOCKED_TAG)))
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val DATABASE = "child-contract.db"
        const val CODE = "4711"
        const val TIMEOUT_MS = 30_000L
        const val COMING_MS = 3_000L
        const val MOST_BACKS = 5

        /** The list in each of its orders. */
        const val RANKINGS = 3
        const val MOST_LEVELS = 4
        const val CHANNELS_LEFT = 2
        const val MOST_LINES = 20

        /** More than any of the ways to group them makes. */
        const val MOST_GROUPS = 3

        val RED = TestStreams.ts.first { it.name == "ts-red" }.path
        val GREEN = TestStreams.ts.first { it.name == "ts-green" }.path
        val FOR_ADULTS = TestStreams.hls.first().path

        /** What a TS holds where it has nothing to say. */
        val NULL_PACKET = ByteArray(188) { 0xFF.toByte() }.also { byteArrayOf(0x47, 0x1F, 0xFF.toByte(), 0x10).copyInto(it) }

        val ADULT_IDS = listOf("zeta", "night")
        val IDS = listOf("alpha", "beta") + ADULT_IDS

        /** Those of the names of the channels, of their group and of their programmes. */
        val ADULT_WORDS = listOf("Zeta", "zeta", "Minuit", "minuit", "Adultes", "interdit")
    }
}
