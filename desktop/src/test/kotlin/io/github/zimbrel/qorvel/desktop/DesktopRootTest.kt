package io.github.zimbrel.qorvel.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalCursorBlinkEnabled
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.sun.jna.Pointer
import io.github.zimbrel.qorvel.core.model.Subscription
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.LiveFailure
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.mpv.written
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.impl.use
import org.jetbrains.skiko.MainUIDispatcher

/** All the window shows, over simulated engines and a local list of three channels, driven by a mouse. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class DesktopRootTest {
    private val folder: Path = Files.createTempDirectory("desktop-root")
    private val language = Locale.getDefault()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val back = DesktopBack()
    private val server = MockWebServer()

    /** The states of the engines as each download of the list was asked for. */
    private val duringDownloads = CopyOnWriteArrayList<List<PlaybackState>>()

    /** What the downloads wait for. */
    @Volatile private var gate = CountDownLatch(0)

    private lateinit var instance: OnlyInstance
    private lateinit var session: DesktopSession
    private lateinit var scene: ImageComposeScene
    private var nanos = 0L
    private var isClosed = false

    /** Each time it was said whether the picture is to have the whole screen. */
    private val saidWhole = CopyOnWriteArrayList<Boolean>()
    private val isWhole: Boolean get() = saidWhole.lastOrNull() == true

    @BeforeTest
    fun start() {
        Locale.setDefault(Locale.FRANCE)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                duringDownloads += engines.map { it.state.value }
                gate.await(30, TimeUnit.SECONDS)
                val channels = (1..3).joinToString("\n") { "#EXTINF:-1 group-title=\"News\",Channel $it\nhttp://stream.invalid/$it" }
                return MockResponse.Builder().body("#EXTM3U\n$channels").build()
            }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        gate.countDown()
        if (::scene.isInitialized && !isClosed) onUi { scene.close(); session.close() }
        if (::instance.isInitialized) instance.close()
        server.close()
        Locale.setDefault(language)
        folder.toFile().deleteRecursively()
    }

    private fun <T> onUi(block: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    /** The app launched on a list, or without any, in a window of this size. */
    private fun open(width: Int = 1280, height: Int = 800, hasSource: Boolean = true, hasEngine: Boolean = true): String? {
        instance = (OnlyInstance.take(folder) as Launch.First).instance
        session = DesktopSession(
            instance, BuildDate(Instant.fromEpochSeconds(1_796_083_200), "0.0.15"),
            engineIn = { if (hasEngine) FakePlaybackEngine<PictureOutput>().also { engines += it } else NoEngine() },
        )
        val source = if (hasSource) runBlocking {
            withTimeout(60_000) {
                session.data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())).also { session.data.importer.await().import(it) }
            }
        } else null
        scene = onUi {
            session.inFront(true)
            ImageComposeScene(width, height, Density(1f), MainUIDispatcher) {
                CompositionLocalProvider(LocalCursorBlinkEnabled provides false) { DesktopRoot(session, back) { saidWhole += it } }
            }
        }
        return source
    }

    private fun frames(count: Int = 1) = repeat(count) {
        Thread.sleep(10)
        nanos += 16_000_000
        onUi { scene.render(nanos).close() }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val since = TimeSource.Monotonic.markNow()
        while (!onUi(condition)) {
            if (since.elapsedNow() > 30.seconds) throw AssertionError("never: $what; engines ${engines.map { it.state.value }}, screen ${session.playing.live.session?.playback?.value}, keys on ${onUi(::underTheKeys)}")
            frames()
        }
    }

    /** What must not happen has the time to. */
    private fun moment() = frames(60)

    private fun click(x: Int, y: Int) {
        listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release).forEach { type ->
            onUi { scene.sendPointerEvent(type, Offset(x.toFloat(), y.toFloat()), timeMillis = nanos / 1_000_000) }
            frames(2)
        }
        frames(5)
    }

    private fun press(key: Key, character: Char = '\uFFFF', times: Int = 1) {
        repeat(times) { onUi { scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, codePoint = character.code)) }; frames(2) }
        onUi { scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, codePoint = character.code)) }
        frames(5)
    }

    /** The entry of the menu at this row: the TV, the guide, the movies, the search, the settings. */
    private fun menu(row: Int) = click(40, 28 + 56 * row)

    /** Kept for whoever runs the tests to look at. */
    private fun capture(name: String) {
        repeat(8) { Thread.sleep(150); frames(2) }
        val file = File(System.getProperty("qorvel.captures"), "$name.png").also { it.parentFile.mkdirs() }
        file.writeBytes(onUi { scene.render(nanos).use { image -> image.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes } } })
    }

    /** The engine in use gives a picture of one colour, where it has something to give it to. */
    private fun draws(): Boolean {
        val output = engine.surface ?: return false
        output.draw(320, 180) { address, rowBytes ->
            repeat(180) { y -> repeat(320) { x -> Pointer(address).setInt(y.toLong() * rowBytes + x * 4, written(PICTURE)) } }
            true
        }
        return true
    }

    /** How much of that colour the window shows between these [rows]: one point in 64 is looked at. */
    private fun pictureSeen(rows: IntRange): Int = scene.render(nanos).use { image ->
        Bitmap.makeFromImage(image).use { shown ->
            rows.step(8).sumOf { y -> (0 until shown.width step 8).count { x -> shown.getColor(x, y) == PICTURE } }
        }
    }

    /** What is said of what the keys are on. */
    private fun underTheKeys(): String = scene.semanticsOwners.last().getAllSemanticsNodes(mergingEnabled = true).filter { it.config.getOrNull(SemanticsProperties.Focused) == true }
        .joinToString { node -> (node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString() }

    private val playing get() = engines.count { it.state.value == PlaybackState.Playing }
    private val engine get() = engines.last()

    private fun shows(text: String) = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }.any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }

    private fun watch() {
        open()
        waitFor("a channel plays") { playing == 1 }
    }

    @Test
    fun itOpensOnTheListBesideThePictureAndTheOtherPlacesLeaveTheChannelAlone() {
        watch()
        waitFor("the picture is there") { draws() && pictureSeen(0 until 800) > 1_000 }
        capture("tv-1280")
        menu(1)
        waitFor("the picture is in the guide") { draws() && pictureSeen(0 until 200) > 100 }
        capture("guide-1280")
        menu(4)
        waitFor("no picture in the search") { engine.surface == null }
        capture("search-1280")
        menu(5)
        capture("settings-1280")
        onUi { back.back() }
        waitFor("back to the picture") { engine.surface != null }
        assertEquals(1 to 1, engines.size to engine.preparations, "one engine, opened once")
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun minimisedItStopsTheChannelAndShownAgainItPlaysIt() {
        watch()
        onUi { session.playing.live.session!!.zap(forward = true) }
        waitFor("the second channel") { engine.item?.url == "http://stream.invalid/2" && playing == 1 }
        val downloads = duringDownloads.size
        onUi { session.inFront(false) }
        assertEquals(PlaybackState.Idle, engine.state.value, "at once")
        moment()
        assertNull(session.playing.live.session)
        assertEquals(1, engines.size, "nothing is opened behind")

        onUi { session.inFront(true) }
        waitFor("it plays again") { engines.size == 2 && playing == 1 }
        assertEquals("http://stream.invalid/2", engine.item?.url)
        assertEquals(downloads, duringDownloads.size)
    }

    @Test
    fun aChildWhoseProfileIsDeletedElsewhereIsStoppedAtOnceForTheQuestion() {
        watch()
        val viewers = session.data.viewers
        val adult = checkNotNull(viewers.current.value).profile.id
        val child = runBlocking {
            assertTrue(viewers.source.create("Tim", checkNotNull(Pin.of("1379")), null).await().isMade)
            viewers.all.first().single { it.isChild }.id.also { assertTrue(viewers.use(it).await()) }
        }
        waitFor("a channel plays for the child") { engines.size == 2 && playing == 1 }
        runBlocking {
            val database = session.data.database.await()
            database.transaction {
                database.historyQueries.deleteByProfile(child)
                database.effectiveListQueries.deleteByProfile(child)
                database.deviceSettingQueries.replace("profile_in_use", "@choose", Clock.System.now().toEpochMilliseconds())
                database.profileQueries.deleteById(child)
            }
        }
        waitFor("it stops") { session.playing.live.session == null && playing == 0 }
        moment()
        assertEquals(2, engines.size, "nothing is opened behind the question")
        assertEquals(false, session.inFront.value, "a provider may be asked")
        capture("who-gone-1280")
        assertTrue(runBlocking { viewers.use(adult).await() })
        waitFor("it plays for the one who watches") { engines.size == 3 && playing == 1 }
    }

    @Test
    fun closedItLeavesNothingBehind() {
        watch()
        onUi { scene.close(); session.close() }
        isClosed = true
        assertEquals(0, playing)
        assertNull(session.playing.live.session)
        assertNull(session.playing.live.engine)
        Thread.sleep(500)
        assertEquals(1 to 1, engines.size to engine.preparations)
    }

    /** An account may allow one connection. */
    @Test
    fun aRefreshAskedForStopsTheChannelOfItsSourceThenPlaysItOnceMore() {
        val source = open()!!
        waitFor("a channel plays") { playing == 1 }
        menu(5)
        val before = duringDownloads.size
        gate = CountDownLatch(1)
        session.data.sourceManager.refreshSource(source, null)
        waitFor("the list is asked for") { duringDownloads.size == before + 1 }
        assertEquals(listOf<PlaybackState>(PlaybackState.Idle), duringDownloads.last(), "closed before")
        moment()
        assertEquals(1, engine.preparations, "nothing is opened meanwhile")
        gate.countDown()
        waitFor("it plays again") { playing == 1 }
        moment()
        assertEquals(1 to 2, engines.size to engine.preparations)
    }

    @Test
    fun aFastZapOpensOneStreamAtATime() {
        watch()
        onUi { repeat(7) { session.playing.live.session!!.zap(forward = true) } }
        waitFor("the last one") { engine.item?.url == "http://stream.invalid/2" && playing == 1 }
        moment()
        assertEquals(1, engines.size)
        assertEquals(2, engine.preparations, "those passed by are not opened")
    }

    @Test
    fun aSourceDeletedStopsItsChannel() {
        val source = open()!!
        waitFor("a channel plays") { playing == 1 }
        menu(5)
        session.data.sourceManager.changeSource(source, SourceChange.Delete, null)
        waitFor("it stops") { playing == 0 && session.playing.live.last == null }
        moment()
        assertEquals(1 to 1, engines.size to engine.preparations)
    }

    /** Told over the picture that has the whole screen too, and once more as the window is shown again without an answer. */
    @Test
    fun aSubscriptionThatEndsIsToldOverThePictureUntilItIsAnswered() {
        watch()
        press(Key.F, 'f')
        waitFor("the whole screen") { isWhole }
        assertFalse(onUi { shows(ENDING) })
        runBlocking {
            val panel = SourceEntry.Xtream("http://panel.example.invalid:8080", "fictive-user", "fictive-password").resolve()
            val id = session.data.sources.await().add("Panel", panel.addresses.single(), panel.secrets)
            session.data.database.await().sourceQueries.updateAccount(1, null, Subscription.ENDS, (Clock.System.now() + 3.days).toEpochMilliseconds(), id)
        }
        onUi { session.inFront(false) }
        moment()
        onUi { session.inFront(true) }
        waitFor("it is told") { shows(ENDING) }
        assertTrue(isWhole)
        waitFor("it plays under it") { playing == 1 && draws() }
        capture("subscription-over-picture-1280")
        onUi { session.inFront(false) }
        moment()
        onUi { session.inFront(true) }
        waitFor("it is told still") { shows(ENDING) }
        // Its button.
        click(449, 113)
        waitFor("it is answered") { !shows(ENDING) }
        assertTrue(isWhole, "the picture is as it was")
    }

    /** After hours without a touch. */
    @Test
    fun leftByItsViewerItClosesTheStreamAndWaitsPaused() {
        watch()
        onUi { session.playing.leave() }
        assertEquals(PlaybackState.Idle, engine.state.value)
        waitFor("the channel waits") { session.playing.live.session?.state?.value?.paused == true }
        moment()
        assertEquals(0, playing)
        assertEquals(1, engines.sumOf { it.preparations }, "nothing is asked for")
        onUi { session.playing.live.session!!.togglePause() }
        waitFor("it plays once asked for") { playing == 1 }
    }

    @Test
    fun thePictureHasTheScreenByFAndGivesItBackByFOrEscapeOverOneStream() {
        watch()
        press(Key.F, 'f', times = 20)
        waitFor("the whole screen, once for a key held") { isWhole }
        assertTrue(draws() && onUi { pictureSeen(0 until 800) } > 10_000, "the picture alone")
        capture("fullscreen-1280")
        press(Key.Escape)
        waitFor("back by Escape") { !isWhole }
        press(Key.F, 'f')
        waitFor("again") { isWhole }
        press(Key.F, 'f')
        waitFor("back by F") { !isWhole }
        assertEquals(1 to 1, engines.size to engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun minimisedInFullscreenTheWindowStaysSo() {
        watch()
        press(Key.F, 'f')
        waitFor("the whole screen") { isWhole }
        onUi { session.inFront(false) }
        moment()
        assertEquals(0, playing)
        press(Key.Spacebar, ' ')
        press(Key.F, 'f')
        moment()
        assertEquals(1, engines.size, "no key opens a stream behind")
        assertTrue(isWhole)
        saidWhole.clear()
        onUi { session.inFront(true) }
        waitFor("it plays again") { playing == 1 }
        moment()
        assertTrue(isWhole && false !in saidWhole, "as it was, all along: $saidWhole")
    }

    @Test
    fun theKeysGoToEachPlaceAndAreLettersWhileTyping() {
        watch()
        press(Key.Spacebar, ' ')
        waitFor("paused") { session.playing.live.session?.state?.value?.paused == true }
        press(Key.Spacebar, ' ')
        waitFor("on again") { playing == 1 }
        press(Key.G, 'g')
        waitFor("the guide") { draws() && pictureSeen(0 until 200) > 100 }
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        capture("guide-keys-1280")
        press(Key.T, 't')
        press(Key.Slash, '/')
        waitFor("the search") { engine.surface == null }
        listOf(Key.G to 'g', Key.F to 'f', Key.L to 'l', Key.Spacebar to ' ').forEach { (key, character) -> press(key, character) }
        moment()
        assertNull(engine.surface, "still in the search")
        assertTrue(!isWhole && session.playing.live.session?.state?.value?.paused == false)
        press(Key.Escape)
        waitFor("back to the TV") { engine.surface != null }
        press(Key.L, 'l')
        press(Key.DirectionDown)
        capture("list-keys-1280")
        press(Key.Enter)
        waitFor("the channel under the keys") { engine.item?.url == "http://stream.invalid/2" && playing == 1 }
        press(Key.Enter)
        waitFor("the one that plays, alone") { isWhole }
        assertEquals(1, engines.size)
    }

    @Test
    fun aChannelHiddenByTheKeysGivesThemToTheOneInItsPlace() {
        watch()
        // The channel may play before the list is there: the arrows would be for nothing.
        waitFor("its group is open") { shows("Channel 2") }
        press(Key.L, 'l')
        waitFor("the keys are on the channel that plays") { "Channel 1" in underTheKeys() }
        // The last one of its group: the one above it, which plays, takes its place.
        press(Key.DirectionDown)
        assertTrue("Channel 2" in onUi { underTheKeys() })
        press(Key.Menu)
        waitFor("the keys are in its menu") { "Channel 2" !in underTheKeys() && underTheKeys().isNotEmpty() }
        press(Key.DirectionDown, times = 7)
        // Of the entries of a channel, the one that hides it is the first with its name.
        assertTrue("Channel 2" in onUi { underTheKeys() })
        press(Key.Enter)
        runBlocking { withTimeout(30_000) { session.data.hiddenItems().first { it.isNotEmpty() } } }
        moment()
        press(Key.Enter)
        waitFor("the one that plays, alone") { isWhole }
        assertEquals("http://stream.invalid/1", engine.item?.url)
    }

    @Test
    fun askedForBeforeItIsReadTheListGivesTheKeysToTheChannelThatPlays() {
        open()
        waitFor("it is there") { shows("Préparation de la liste des chaînes…") || shows("Classer : Pays") }
        press(Key.L, 'l')
        waitFor("its group is open") { engines.isNotEmpty() && engine.state.value == PlaybackState.Playing && shows("Channel 2") }
        moment()
        press(Key.DirectionDown)
        press(Key.Enter)
        waitFor("the next one plays") { engine.item?.url == "http://stream.invalid/2" && engine.state.value == PlaybackState.Playing }
        assertTrue(!isWhole)
    }

    /** The programmes of a channel are in the place of the list. */
    @Test
    fun theKeysPressedOverTheProgrammesPlayNothingOnceTheListIsBack() {
        watch()
        waitFor("its group is open") { shows("Channel 2") }
        press(Key.L, 'l')
        press(Key.Menu)
        press(Key.Enter)
        waitFor("its programmes are there") { !shows("Channel 2") }
        val before = engine.preparations
        press(Key.DirectionDown, times = 2)
        press(Key.Enter)
        press(Key.Escape)
        waitFor("the list is back") { shows("Channel 2") }
        moment()
        assertEquals("http://stream.invalid/1", engine.item?.url)
        assertEquals(before, engine.preparations)
    }

    @Test
    fun withoutAnEngineItSaysSoAndPlaysNothing() {
        open(hasEngine = false)
        waitFor("it is said") { session.playing.live.session?.playback?.value is LivePlayback.Failed }
        val failed = assertIs<LivePlayback.Failed>(session.playing.live.session!!.playback.value)
        assertEquals(PlaybackError.FORMAT, assertIs<LiveFailure.Stream>(failed.cause).error)
        assertTrue(!session.data.priority.isPlaying, "the refreshes give way to nothing")
        capture("without-engine-1280")
    }

    /** Nothing may take the place of a channel that cannot play for want of an engine: that is not waited for. */
    @Test
    fun withoutAnEngineItSaysSoAtOnce() {
        val source = checkNotNull(open(hasEngine = false))
        waitFor("it is said") { session.playing.live.session?.playback?.value is LivePlayback.Failed }
        val live = session.playing.live.session!!
        val said = live.playback.value
        val next = runBlocking { session.data.channels.await().names(source).map { Channel(source, it.key) }.first { it != live.state.value.channel } }
        val since = TimeSource.Monotonic.markNow()
        onUi { live.tune(next) }
        waitFor("it is said of the next one") { live.state.value.channel == next && live.playback.value.let { it is LivePlayback.Failed && it !== said } }
        assertTrue(since.elapsedNow() < 1.9.seconds, "it took ${since.elapsedNow()}")
    }

    @Test
    fun theFirstLaunchSaysWhereTheKeyIsUntilAChannelPlaysThenTheSettingsDo() {
        open(width = 900, height = 700, hasSource = false)
        runBlocking { withTimeout(60_000) { session.data.vault.await() } }
        capture("first-launch-900")
        assertEquals(KeyPlace.FILE, assertNotNull(session.key.place.value))
        menu(5)
        capture("settings-900")
    }

    private companion object {
        const val ENDING = "Abonnement bientôt terminé"
        const val PICTURE = 0xFF2E7D6B.toInt()
    }
}
