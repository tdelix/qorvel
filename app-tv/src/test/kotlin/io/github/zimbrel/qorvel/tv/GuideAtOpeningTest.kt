package io.github.zimbrel.qorvel.tv

import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.live.BANNER_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.work.ForegroundRefreshTasks
import io.github.zimbrel.qorvel.tv.work.RefreshEnd
import io.github.zimbrel.qorvel.tv.work.Refreshed
import io.github.zimbrel.qorvel.ui.OpeningRefreshes
import io.github.zimbrel.qorvel.ui.live.OpeningTurn
import java.net.InetAddress
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * The app opens on the channel watched last, some channel having come to the end of its guide or not: whether that guide is downloaded before the channel
 * plays. The provider of the streams and of the guide counts its connections. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class GuideAtOpeningTest : ProfilesAppTest() {
    private val key = AesGcmCipher.sessionKey()
    private val began = Clock.System.now()

    /** How much later than the first opening it is. */
    @Volatile
    private var later = Duration.ZERO
    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)

    /** What the provider is asked for, in order. */
    private val asked = CopyOnWriteArrayList<String>()
    private val openAtStream = CopyOnWriteArrayList<Int>()
    private val release = CountDownLatch(1)
    private val redirects = AtomicInteger()

    /** The guide is given as it was, the app being watched for the first time. */
    @Volatile
    private var isWatched = true
    private var tasksScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before
    fun setTheClock() {
        app.clock = object : Clock {
            override fun now(): Instant = Clock.System.now() + later
        }
    }

    @After
    fun letGo() {
        release.countDown()
        tasksScope.cancel()
        connections?.close()
    }

    /** The tasks of the process that starts, run by themselves as in the app. */
    private fun start() {
        tasksScope.cancel()
        tasksScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        app.refreshTasks = ForegroundRefreshTasks(tasksScope, MutableStateFlow(true), app.clock) { graph.refresh(Refreshed.SOURCE, it) }
        app.guideTasks = ForegroundRefreshTasks(tasksScope, MutableStateFlow(true), app.clock) { graph.refresh(Refreshed.GUIDE, it) }
        graph = app.start(key)
    }

    /** Its channels, each with a programme until then. */
    private fun guide(ends: Map<String, Duration>): MockResponse {
        fun time(after: Duration) = XMLTV.format((began + after).toJavaInstant())
        val programmes = ends.map { (id, until) -> """<programme channel="$id" start="${time((-1).hours)}" stop="${time(until)}"><title>Fictive</title></programme>""" }
        // Not kept for a next request: only what is asked for at a launch is to be counted.
        return MockResponse(headers = headersOf("Connection", "close"), body = ends.keys.joinToString("", "<tv>", programmes.joinToString("", postfix = "</tv>")) { """<channel id="$it"/>""" })
    }

    private fun list(): MockResponse {
        val lines = CHANNELS.map { (id, name) -> "#EXTINF:-1 tvg-id=\"$id\",$name\n${relay.url("/$name.ts")}\n" }
        return MockResponse(headers = headersOf("Connection", "close"), body = lines.joinToString("", "#EXTM3U\n"))
    }

    /** The app was watched on Alpha; the guide it kept has programmes until [ends], and another one, if any, until [others]. */
    private fun watched(ends: Map<String, Duration>, others: Map<String, Duration> = emptyMap(), choice: StartScreen = StartScreen.LAST_CHANNEL, isGuideHere: Boolean = true, hasPlayed: Boolean = true, guideAt: (path: String) -> String = { relay.url(it) }) {
        start()
        graph.start()
        connections = WatchedConnections(app.server.port)
        CHANNELS.values.forEach { name -> app.answer("/$name.ts") { openAtStream += openNowOnceSeen(); asked += name; app.heldStream() } }
        app.answer(LIST) { asked += LIST; list() }
        app.answer(GUIDE) { guide(ends) }
        app.answer(OTHER) { guide(others) }
        runBlocking {
            val entry = SourceEntry.M3u(relay.url(LIST)).resolve()
            source = graph.sources.await().add("Liste", entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
            listOfNotNull(GUIDE, OTHER.takeIf { others.isNotEmpty() }).forEach { path ->
                val guide = graph.guides.await().add(guideAt(path))
                graph.guides.await().link(source, guide, GuideOrigin.MANUAL)
                if (isGuideHere) graph.guideImporter.await().import(guide)
            }
            assertEquals(SettingEnd.DONE, graph.chooseStartScreen(choice).await())
        }
        if (!hasPlayed) return
        val alpha = runBlocking { graph.channelLists().filterNotNull().first { lists -> lists.channels.values.any { it.name == "Alpha" } }.channels.entries.first { it.value.name == "Alpha" }.key }
        runBlocking { graph.watched(inUse(), alpha, 10.seconds).join() }
    }

    /** Launched [at] that time after the first opening, the guide being answered [guide]. */
    private fun launch(at: Duration, guide: () -> MockResponse = ::heldGuide) {
        // Before the clock goes on: a task of the process before would find its guide late, and ask for it.
        tasksScope.cancel()
        later = at
        start()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        app.answer(GUIDE) { asked += GUIDE; guide() }
        asked.clear()
        openAtStream.clear()
        show()
    }

    /** What the wait is decided on takes long to read: whatever would not wait for it is asked for meanwhile. */
    private fun decideSlowly(meanwhile: () -> Unit = { Thread.sleep(SLOW_MS) }) {
        app.beforeQuery = { if (Throwable().stackTrace.any { it.className == OpeningRefreshes::class.java.name }) meanwhile() }
    }

    /** One that comes once [release] is down, too late or never. */
    private fun heldGuide(): MockResponse {
        release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        return guide(LONG)
    }

    /** A closed connection takes a moment to be seen closed. */
    private fun openNowOnceSeen(): Int {
        val until = System.nanoTime() + SEEN_CLOSED_NS
        while (relay.openNow() > 1 && System.nanoTime() < until) Thread.sleep(5)
        return relay.openNow()
    }

    /** The wait goes on and ends on the main thread, by its clock: both stand still while a condition looks at no node. */
    private fun awaitAsked(what: String) = compose.waitUntil(TIMEOUT_MS) {
        shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MILLISECONDS)
        what in asked
    }

    private fun isToldToWait() = compose.onAllNodes(hasText(MESSAGE)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitTheWait() {
        awaitAsked(GUIDE)
        await(MESSAGE)
        assertFalse("nothing is asked for the channel meanwhile", "Alpha" in asked)
    }

    private fun assertAlone() = assertEquals("the stream alone", setOf(1), openAtStream.toSet())

    private fun key(code: Int) {
        compose.runOnIdle {
            val at = SystemClock.uptimeMillis()
            listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { window().callback.dispatchKeyEvent(KeyEvent(at, at, it, code, 0)) }
        }
        compose.waitForIdle()
    }

    @Test
    fun aGuideThatEndedForAChannelComesBeforeTheChannelPlays() {
        watched(HALF)

        launch(at = 13.hours)
        awaitTheWait()
        release.countDown()

        awaitAsked("Alpha")
        assertEquals(listOf(GUIDE, "Alpha"), asked.distinct())
        assertAlone()
        compose.waitUntil(TIMEOUT_MS) { !isToldToWait() }
        runBlocking { graph.guides.await().run { assertFalse(hasEnded(all().single().id, app.clock.now())) } }
    }

    /** The list, late as well after that long, would take the time of the guide: it waits for the end of the playback. */
    @Test
    fun aLateListLeavesTheConnectionToTheGuide() {
        watched(HALF)
        app.answer(LIST) { asked += LIST; release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS); list() }
        decideSlowly()

        // Long enough for its connection to be counted.
        launch(at = 25.hours) { Thread.sleep(ANSWER_MS); guide(LONG) }

        awaitAsked("Alpha")
        assertEquals("connections open at once, the lists and the guides included", 1, relay.most())
        assertEquals(listOf(GUIDE, "Alpha"), asked.toList())
        assertAlone()
    }

    /** Closed first, the channel then opens: once only before half a day is over, though the app was killed since. */
    @Test
    fun aGuideThatTakesLongIsClosedForTheChannelAndNotWaitedForAgainSoon() {
        watched(HALF)
        launch(at = 13.hours)
        awaitTheWait()

        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor((OpeningTurn.LIMIT + 1.seconds).inWholeMilliseconds, TimeUnit.MILLISECONDS)
        awaitAsked("Alpha")
        assertAlone()
        assertFalse(isToldToWait())

        close()
        launch(at = 24.hours)
        awaitAsked("Alpha")
        assertFalse(isToldToWait())
        assertAlone()

        close()
        launch(at = 26.hours)
        awaitTheWait()
    }

    @Test
    fun aGuideThatIsRefusedIsWaitedForNoLongerNorAgainSoon() {
        watched(HALF)
        launch(at = 13.hours) { MockResponse(code = 503) }
        awaitAsked("Alpha")
        assertEquals(listOf(GUIDE, "Alpha"), asked.distinct())
        assertAlone()

        close()
        launch(at = 15.hours)
        awaitAsked("Alpha")
        assertFalse(isToldToWait())
        assertAlone()
    }

    /** Back does what it always does, and the channel opens at once. */
    @Test
    fun aKeyEndsTheWait() {
        watched(HALF)
        launch(at = 13.hours)
        awaitTheWait()

        key(KeyEvent.KEYCODE_BACK)

        awaitAsked("Alpha")
        assertAlone()
        // What tells of the channel goes first, which stays by itself as long as it loads, then the list opens.
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(BANNER_TAG)).fetchSemanticsNodes().isEmpty() }
        key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(CHANNEL_LIST_TAG)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun anotherChannelChosenMeanwhilePlaysAtOnce() {
        watched(HALF)
        launch(at = 13.hours)
        awaitTheWait()

        key(KeyEvent.KEYCODE_CHANNEL_UP)

        awaitAsked("Beta")
        assertEquals("the last one asked for", "Beta", asked.last())
        assertTrue("never beside the guide: $openAtStream", openAtStream.all { it == 1 })
    }

    /** Late, but with something to show for each channel: it gives way to what plays, as ever. */
    @Test
    fun aGuideThatStillCoversItsChannelsIsNotWaitedFor() {
        watched(HALF.mapValues { WEEK })

        launch(at = 13.hours)

        awaitAsked("Alpha")
        assertFalse(isToldToWait())
        assertAlone()
    }

    /** One channel in three. */
    @Test
    fun aGuideThatEndedForLessThanHalfOfItsChannelsIsNotWaitedFor() {
        watched(HALF + ("three" to WEEK))

        launch(at = 13.hours)

        awaitAsked("Alpha")
        assertFalse(isToldToWait())
        assertAlone()
    }

    /** One channel in four of the list, but half of those of its guide; the other guide, never given, would hold the only connection. */
    @Test
    fun aGuideThatIsOnlyLateLeavesTheWaitToTheOneThatEnded() {
        watched(HALF, others = mapOf("three" to WEEK, "four" to WEEK))
        app.answer(OTHER) { asked += OTHER; heldGuide() }
        decideSlowly()

        launch(at = 13.hours) { guide(LONG) }

        awaitAsked("Alpha")
        assertEquals("the one that ended, then the channel", listOf(GUIDE, "Alpha"), asked.toList())
        assertAlone()
        compose.waitForIdle()
        assertEquals("nothing else beside the channel", 1, openNowOnceSeen())
        assertEquals(1, relay.most())
    }

    /** Nothing waits for the guides there: a list that is late is asked for at once, as ever. */
    @Test
    fun theListIsRefreshedAtOnceWhereNoChannelOpens() {
        watched(HALF, choice = StartScreen.LIST)
        launch(at = 25.hours) { guide(LONG) }
        val shown = System.nanoTime()
        awaitAsked(LIST)
        assertTrue("held for nothing", System.nanoTime() - shown < AT_ONCE_NS)
    }

    /** Before the guides to wait for are known: nobody waits for them either. */
    @Test
    fun aKeyPressedBeforeTheWaitIsDecidedEndsItToo() {
        watched(HALF)
        val (deciding, pressed) = CountDownLatch(1) to CountDownLatch(1)
        decideSlowly { deciding.countDown(); pressed.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        launch(at = 13.hours)
        compose.waitUntil(TIMEOUT_MS) { deciding.count == 0L }
        key(KeyEvent.KEYCODE_INFO)
        pressed.countDown()

        val began = SystemClock.uptimeMillis()
        awaitAsked("Alpha")
        assertTrue("not at the limit of the wait", SystemClock.uptimeMillis() - began < OpeningTurn.LIMIT.inWholeMilliseconds / 2)
        assertAlone()
    }

    /** What is over is deleted as the app starts: nothing is left of it, and it would otherwise come whatever plays. */
    @Test
    fun aGuideWithNothingLeftIsClosedForTheChannelToo() {
        watched(HALF.mapValues { 5.hours })
        launch(at = 13.hours)
        awaitTheWait()

        key(KeyEvent.KEYCODE_BACK)

        awaitAsked("Alpha")
        assertAlone()
    }

    /** The screens ask for it too, by themselves, and wait for the download under way: once that one is given up, theirs is not to take its place. */
    @Test
    fun aGuideWithNothingLeftThatTheScreensAskForAsWellIsNotAskedForBesideTheChannel() {
        watched(HALF.mapValues { 5.hours })
        launch(at = 13.hours)
        awaitTheWait()
        val guide = runBlocking { graph.guides.await().all().single().id }
        val asking = tasksScope.async { graph.refresh(Refreshed.GUIDE, guide) }

        key(KeyEvent.KEYCODE_BACK)

        awaitAsked("Alpha")
        compose.waitUntil(TIMEOUT_MS) { asking.isCompleted || asked.count { it == GUIDE } > 1 }
        assertEquals("given up once, then the channel", listOf(GUIDE, "Alpha"), asked.toList())
        assertAlone()
        assertEquals("nothing beside the channel", 1, openNowOnceSeen())

        // Nor later on: the channel holds the only connection there may be until it is over.
        release.countDown()
        later += 31.minutes
        assertEquals(RefreshEnd.DONE, runBlocking { graph.refresh(Refreshed.GUIDE, guide) })
        assertEquals(listOf(GUIDE, "Alpha"), asked.toList())
        close()
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.guides.await().hasProgrammes(guide) } }
        assertAlone()
    }

    /** Opened on a channel again and again, for less time than a refresh is put off: that guide would never come if each opening put it off anew. */
    @Test
    fun aGuideWithNothingLeftComesBesideTheChannelWhereTheAccountAllowsItHoweverShortTheOpeningsAre() {
        watched(HALF.mapValues { 5.hours })
        runBlocking { graph.sources.await().setMaxConnections(source, 2) }
        launch(at = 13.hours)
        awaitTheWait()
        key(KeyEvent.KEYCODE_BACK)
        awaitAsked("Alpha")
        // Killed before anything else came.
        tasksScope.cancel()
        close()

        for (minutes in listOf(10, 20, 30)) {
            launch(at = 13.hours + minutes.minutes)
            awaitAsked("Alpha")
            assertFalse("its turn is over", isToldToWait())
            compose.waitUntil(TIMEOUT_MS) { GUIDE in asked && relay.openNow() == 2 }
            tasksScope.cancel()
            close()
        }
    }

    /** The same where the account allows one connection, or does not say: never beside the channel, and as soon as it is over, if the app is not left with it. */
    @Test
    fun aGuideWithNothingLeftComesOnceTheChannelIsOverAsLongAsTheAppStaysOpenWhereTheAccountAllowsOneConnection() {
        watched(HALF.mapValues { 5.hours })
        launch(at = 13.hours)
        awaitTheWait()
        key(KeyEvent.KEYCODE_BACK)
        awaitAsked("Alpha")
        tasksScope.cancel()
        close()

        launch(at = 13.hours + 10.minutes)
        val guide = runBlocking { graph.guides.await().all().single().id }
        awaitAsked("Alpha")
        assertFalse(isToldToWait())
        assertAlone()
        assertEquals(RefreshEnd.DONE, runBlocking { graph.refresh(Refreshed.GUIDE, guide) })
        assertEquals("nothing beside the channel", "Alpha", asked.last())
        assertEquals(1, openNowOnceSeen())

        release.countDown()
        close()
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.guides.await().hasProgrammes(guide) } }
        // None counts where each was over in less time than a closed connection takes to be seen closed.
        assertTrue("one at a time: ${relay.most()}", relay.most() <= 1)
    }

    /** The app opens on a channel and is killed with it, each time: nothing else would ever bring the guide. */
    @Test
    fun aGuideThatNeverCameIsWaitedForWhereTheAccountAllowsOneConnection() {
        watched(HALF, isGuideHere = false)
        launch(at = 1.minutes)
        awaitTheWait()
        key(KeyEvent.KEYCODE_BACK)
        awaitAsked("Alpha")
        assertAlone()
        tasksScope.cancel()
        close()

        launch(at = 1.hours + 5.minutes)
        awaitTheWait()
        release.countDown()
        awaitAsked("Alpha")
        assertAlone()
        runBlocking { graph.guides.await().run { assertTrue(hasProgrammes(all().single().id)) } }
    }

    /** The app was to open on a channel, and none was ever watched: its list is there, and nothing plays that the guide would give way to. */
    @Test
    fun aKeyOnTheListDoesNotPutOffAGuideThatNeverCame() {
        watched(HALF, isGuideHere = false, hasPlayed = false)
        launch(at = 1.minutes)
        awaitCursor("Alpha")
        awaitAsked(GUIDE)

        key(KeyEvent.KEYCODE_DPAD_DOWN)

        release.countDown()
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.guides.await().run { hasProgrammes(all().single().id) } } }
        assertEquals("nothing plays", emptyList<String>(), asked.filter { it in CHANNELS.values })
    }

    /** The key was for this opening alone. */
    @Test
    fun aWaitThatAKeyEndedComesAgainAnHourLater() {
        watched(HALF)
        launch(at = 13.hours)
        awaitTheWait()
        key(KeyEvent.KEYCODE_BACK)
        awaitAsked("Alpha")
        tasksScope.cancel()
        close()

        launch(at = 13.hours + 50.minutes)
        awaitAsked("Alpha")
        assertFalse(isToldToWait())
        assertAlone()
        tasksScope.cancel()
        close()

        launch(at = 14.hours + 5.minutes)
        awaitTheWait()
    }

    /** Its server is none of the provider's: it takes no connection from the channel, which waits for nothing. */
    @Test
    fun aGuideFromElsewhereComesBesideTheChannelWhateverTheAccountAllows() {
        MockWebServer().use { elsewhere ->
            elsewhere.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (isWatched) return guide(HALF)
                    asked += GUIDE
                    return heldGuide()
                }
            }
            elsewhere.start(InetAddress.getByName("127.0.1.1"), 0)
            watched(HALF) { "http://127.0.1.1:${elsewhere.port}$it" }
            isWatched = false

            launch(at = 13.hours)

            awaitAsked("Alpha")
            assertFalse(isToldToWait())
            awaitAsked(GUIDE)
            assertFalse("before the end of the channel", release.count == 0L)
            release.countDown()
            compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.guides.await().run { !hasEnded(all().single().id, app.clock.now()) } } }
            assertEquals("the channel goes on", 1, openNowOnceSeen())
        }
    }

    /** Waits until no guide is being refreshed any more, or until the provider is asked for one. */
    private fun awaitGuidesRefreshed() = compose.waitUntil(TIMEOUT_MS) {
        GUIDE in asked || runBlocking { app.guideTasks.all().values.none { it.running } }
    }

    /**
     * It is known by its redirect alone, once: the channel then goes first, and waits for the guide from the next opening on. It came from elsewhere until
     * then: its own task may be the one that downloads it the first time, and would know of the redirect before the channel opens.
     */
    @Test
    fun aGuideThatARedirectLeadsToTheProviderIsNeverAskedOfItBesideTheChannel() {
        val channelAsked = CountDownLatch(1)
        MockWebServer().use { elsewhere ->
            elsewhere.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (isWatched) return guide(HALF)
                    // Led there while the channel plays, however slow either is to come.
                    channelAsked.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    redirects.incrementAndGet()
                    return MockResponse(code = 302, headers = headersOf("Location", relay.url(GUIDE)))
                }
            }
            elsewhere.start(InetAddress.getByName("127.0.1.1"), 0)
            watched(HALF) { "http://127.0.1.1:${elsewhere.port}$it" }
            isWatched = false

            launch(at = 13.hours)
            awaitAsked("Alpha")
            assertFalse(isToldToWait())
            channelAsked.countDown()
            compose.waitUntil(TIMEOUT_MS) { redirects.get() > 0 }
            awaitGuidesRefreshed()
            assertEquals("the channel alone", listOf("Alpha"), asked.distinct())
            assertEquals("asked $asked", 1, openNowOnceSeen())
            assertAlone()
            tasksScope.cancel()
            close()

            launch(at = 14.hours)
            awaitTheWait()
            // Followed to the provider this time: closed there before the channel opens.
            key(KeyEvent.KEYCODE_BACK)
            awaitAsked("Alpha")
            assertAlone()
        }
    }

    @Test
    fun theKeysOfTheVolumeDoNotEndTheWait() {
        watched(HALF)
        launch(at = 13.hours)
        awaitTheWait()

        listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE).forEach { key(it) }
        assertTrue(isToldToWait())
        assertFalse("Alpha" in asked)

        release.countDown()
        awaitAsked("Alpha")
        assertAlone()
    }

    /** It ended, but was downloaded less than half a day before. */
    @Test
    fun aGuideThatIsNotLateIsNotWaitedFor() {
        watched(HALF)

        launch(at = 6.hours)

        awaitAsked("Alpha")
        assertEquals(listOf("Alpha"), asked.distinct())
    }

    /** Nothing plays, which nothing waits for: the guide comes by its task, and keeps its turn. */
    @Test
    fun theListOpensWithoutAnyWait() {
        watched(HALF, choice = StartScreen.LIST)

        launch(at = 13.hours)
        awaitCursor("Alpha")
        awaitAsked(GUIDE)
        assertFalse(isToldToWait())
        runBlocking { graph.chooseStartScreen(StartScreen.LAST_CHANNEL).await() }

        close()
        launch(at = 14.hours)
        awaitTheWait()
    }

    private companion object {
        const val LIST = "/list.m3u"
        const val GUIDE = "/guide.xml"
        const val OTHER = "/other.xml"
        const val MESSAGE = "Mise à jour, puis lecture…"
        const val SLOW_MS = 1_500L
        const val ANSWER_MS = 400L
        const val AT_ONCE_NS = 5_000_000_000L
        const val SEEN_CLOSED_NS = 1_000_000_000L
        val WEEK = 160.hours
        val CHANNELS = mapOf("one" to "Alpha", "two" to "Beta", "three" to "Gamma", "four" to "Delta")

        /** One of its two channels ends before the next opening. */
        val HALF = mapOf("one" to WEEK, "two" to 5.hours)
        val LONG = mapOf("one" to WEEK * 2, "two" to WEEK * 2)
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").withZone(ZoneOffset.UTC)
    }
}
