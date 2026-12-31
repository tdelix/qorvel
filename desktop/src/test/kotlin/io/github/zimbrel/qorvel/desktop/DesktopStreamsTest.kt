package io.github.zimbrel.qorvel.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.KeptSockets
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.mpv.FakeMpvCore
import io.github.zimbrel.qorvel.tv.player.mpv.MpvCore
import io.github.zimbrel.qorvel.tv.player.mpv.MpvLibrary
import io.github.zimbrel.qorvel.tv.player.mpv.MpvPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.mpv.nativeCore
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.impl.use
import org.jetbrains.skiko.MainUIDispatcher
import org.junit.Assume
import org.junit.BeforeClass

/**
 * The screens of the window, the engine of the PC, the relay and the server of a provider that allows one connection, its list included. Local
 * streams only.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
abstract class DesktopStreamsTest {
    internal abstract fun core(listener: MpvCore.Listener): MpvCore

    /** What the screen tells of each sound after its language, as that mpv knows it. */
    internal abstract val sound: String

    private val folder: Path = Files.createTempDirectory("desktop-streams")
    private val language = Locale.getDefault()
    private val provider = LiveProvider()

    /** Those of the app, for what is closed to be known at once and not once the server saw it. */
    private val sockets = KeptSockets()
    private val told = CopyOnWriteArrayList<String>()
    private lateinit var mpv: MpvCore
    private val engines = DesktopEngines(told::add) { streams, main -> MpvPlaybackEngine(streams, main) { listener -> core(listener).also { mpv = it } } }

    private lateinit var instance: OnlyInstance
    private lateinit var session: DesktopSession
    private lateinit var source: String
    private lateinit var scene: ImageComposeScene
    private var size by mutableStateOf(DpSize(1280.dp, 800.dp))
    private var nanos = 0L
    private var isClosed = false
    @Volatile private var isWhole = false

    @BeforeTest
    fun start() {
        Locale.setDefault(Locale.FRANCE)
        instance = (OnlyInstance.take(folder) as Launch.First).instance
        session = DesktopSession(
            instance, BuildDate(Instant.fromEpochSeconds(1_796_083_200), "0.0.15"),
            okHttp = OkHttpClient.Builder().socketFactory(sockets).build(), engineIn = engines::make,
        )
        source = runBlocking {
            withTimeout(60_000) {
                session.data.sources.await().add("List", null, SourceSecrets.M3u(provider.list)).also { session.data.importer.await().import(it) }
            }
        }
        scene = onUi {
            session.inFront(true)
            ImageComposeScene(1280, 800, Density(1f), MainUIDispatcher) {
                CompositionLocalProvider(LocalCursorBlinkEnabled provides false) { Box(Modifier.size(size)) { DesktopRoot(session, DesktopBack()) { isWhole = it } } }
            }
        }
    }

    @AfterTest
    fun stop() {
        if (!isClosed) close()
        instance.close()
        provider.close()
        Locale.setDefault(language)
        folder.toFile().deleteRecursively()
    }

    private fun close() {
        isClosed = true
        onUi { scene.close(); session.close() }
    }

    private fun <T> onUi(block: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun frames(count: Int = 1) = repeat(count) {
        Thread.sleep(10)
        nanos += 16_000_000
        onUi { scene.render(nanos).close() }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val since = TimeSource.Monotonic.markNow()
        while (!onUi(condition)) {
            if (since.elapsedNow() > 30.seconds) throw AssertionError("never: $what; screen ${session.playing.live.session?.playback?.value}, asked ${provider.asked}, told $told")
            frames()
        }
    }

    private fun press(key: Key, character: Char) {
        listOf(KeyEventType.KeyDown, KeyEventType.KeyUp).forEach { type -> onUi { scene.sendKeyEvent(KeyEvent(key, type, codePoint = character.code)) }; frames(2) }
    }

    private fun click(x: Int, y: Int) = listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release).forEach { type ->
        onUi { scene.sendPointerEvent(type, Offset(x.toFloat(), y.toFloat()), timeMillis = nanos / 1_000_000) }
        frames(2)
    }

    private val open get() = sockets.open
    private val live get() = session.playing.live.session!!
    private val isPlaying get() = session.playing.live.session?.playback?.value == LivePlayback.Playing

    private fun shown(): Bitmap = scene.render(nanos).use(Bitmap::makeFromImage)

    /** The columns and the rows the picture goes over, of the red of the test streams; null while it does not show. */
    private fun picture(): Pair<IntRange, IntRange>? = shown().use { screen ->
        val seen = (0 until screen.height step 4).flatMap { y -> (0 until screen.width step 4).filter { x -> isRed(screen.getColor(x, y)) }.map { it to y } }
        if (seen.size < 100) null else seen.minOf { it.first }..seen.maxOf { it.first } to seen.minOf { it.second }..seen.maxOf { it.second }
    }

    private fun capture(name: String) {
        frames(10)
        val file = File(System.getProperty("qorvel.captures"), "${javaClass.simpleName}-$name.png").also { it.parentFile.mkdirs() }
        file.writeBytes(onUi { scene.render(nanos).use { image -> image.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes } } })
    }

    private fun watch() {
        waitFor("a channel plays") { isPlaying }
        waitFor("its picture") { picture() != null }
    }

    private fun assertOneAtATime() = assertEquals(1, provider.most(), "at once, of ${provider.asked}")

    @Test
    fun aChannelShowsInTheWindowThroughOneConnectionOfItsProvider() {
        watch()
        assertEquals(listOf("1"), provider.channels)
        assertEquals(1, open)
        assertOneAtATime()
        assertEquals("QorveL/0.0.15", provider.agents.last())
        capture("tv")
    }

    @Test
    fun thePictureFollowsTheSizeOfTheWindow() {
        watch()
        val (width, height) = onUi { picture()!! }
        onUi { size = DpSize(1000.dp, 640.dp) }
        waitFor("a smaller picture") { picture()?.let { (x, y) -> x.last < 1000 && y.last < 640 && x.count() < width.count() } == true }
        capture("smaller")
        onUi { size = DpSize(1280.dp, 800.dp) }
        waitFor("the one before") { picture() == width to height }
        assertEquals(listOf("1"), provider.channels, "opened once")
    }

    @Test
    fun theWholeScreenAndBackAreOverOneConnection() {
        watch()
        val (width, _) = onUi { picture()!! }
        press(Key.F, 'f')
        waitFor("the whole screen") { isWhole && picture()?.let { (x, _) -> x.count() > width.count() } == true }
        capture("fullscreen")
        // What a click brings is over the picture.
        val alone = onUi { reds() }
        click(640, 300)
        waitFor("the controls over it") { reds() < alone - 20 && picture() != null }
        capture("fullscreen-controls")
        press(Key.F, 'f')
        waitFor("back beside the list") { !isWhole && picture()?.first?.count() == width.count() }
        assertTrue(isPlaying)
        assertEquals(listOf("1"), provider.channels, "opened once")
        assertEquals(1, open)
    }

    /** How much of the picture shows: one point in 16 is looked at. */
    private fun reds(): Int = shown().use { screen -> (0 until screen.height step 4).sumOf { y -> (0 until screen.width step 4).count { x -> isRed(screen.getColor(x, y)) } } }

    @Test
    fun aZapClosesTheChannelBeforeTheNextOneOpens() {
        watch()
        onUi { live.zap(forward = true) }
        waitFor("the second") { provider.channels.last() == "2" && isPlaying }
        // At every moment of an opening.
        repeat(8) {
            onUi { live.zap(forward = it % 3 != 2) }
            frames(it * 6)
        }
        val last = onUi { live.state.value.channel }
        waitFor("the last one") { isPlaying }
        frames(60)
        assertEquals(last, onUi { live.state.value.channel })
        assertEquals(1, open)
        assertOneAtATime()
    }

    @Test
    fun aNumberAndTheLastChannelOpenOneConnectionEach() {
        watch()
        waitFor("it is one of those watched") { runBlocking { session.data.lastWatched() }.isNotEmpty() }
        press(Key.Three, '3')
        press(Key.Enter, '\n')
        waitFor("the third") { provider.channels.last() == "3" && isPlaying }
        click("Dernière chaîne")
        waitFor("the first again") { provider.channels.last() == "1" && isPlaying }
        click("Chaîne suivante")
        waitFor("the second") { provider.channels.last() == "2" && isPlaying }
        frames(60)
        assertEquals(listOf("1", "3", "1", "2"), provider.channels)
        assertEquals(1, open)
        assertOneAtATime()
    }

    @Test
    fun minimisedItHasClosedTheStreamOnceToldAndShownAgainItPlaysTheSameChannel() {
        watch()
        onUi { live.zap(forward = true) }
        waitFor("the second") { provider.channels.last() == "2" && isPlaying }
        assertEquals(0, onUi { session.inFront(false); open }, "closed before it returns")
        frames(60)
        assertNull(session.playing.live.session)
        assertEquals(0, open)
        onUi { session.inFront(true) }
        waitFor("it plays again") { isPlaying }
        waitFor("its picture") { picture() != null }
        assertEquals(listOf("1", "2", "2"), provider.channels)
        assertOneAtATime()
    }

    @Test
    fun theComputerAsleepTheStreamIsClosedAndAwakeTheSameChannelHasANewConnection() {
        watch()
        onUi { live.zap(forward = true) }
        waitFor("the second") { provider.channels.last() == "2" && isPlaying }
        assertEquals(0, onUi { session.asleep(true); open }, "closed before it returns")
        // The window may be shown or not meanwhile: nothing opens.
        onUi { session.inFront(false); session.inFront(true) }
        frames(60)
        assertEquals(0, open)
        onUi { session.asleep(false) }
        waitFor("it plays again") { isPlaying }
        // Known once it woke only: the connection of before is dropped, be it alive or not.
        onUi { session.asleep(true); session.asleep(false) }
        waitFor("a new connection") { provider.channels.size == 4 && isPlaying }
        assertEquals(listOf("1", "2", "2", "2"), provider.channels)
        assertEquals(1, open)
        assertOneAtATime()
        // Minimised, it stays so once awake.
        onUi { session.inFront(false); session.asleep(true); session.asleep(false) }
        frames(60)
        assertEquals(0, open)
    }

    @Test
    fun aRefreshOfTheListIsAskedForOnceTheChannelIsClosedAndTheChannelOnceTheListCame() {
        watch()
        session.data.sourceManager.refreshSource(source, null)
        waitFor("the list, then the channel") { provider.asked.size == 4 && isPlaying }
        assertEquals(listOf("list", "1", "list", "1"), provider.asked)
        assertOneAtATime()
    }

    /** The nodes of the screen by what is written on them or said of them; clicked in their middle. */
    private fun click(text: String) {
        waitFor("$text to click") { node(text) != null }
        // A sheet comes up from below: where it stops.
        frames(30)
        val at = onUi { node(text)!!.boundsInRoot.center }
        click(at.x.toInt(), at.y.toInt())
    }

    private fun node(text: String) = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }.firstOrNull { node ->
        val said = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        text in said
    }

    /** By the button of the screen, on the stream that plays; what mpv then plays is asked of mpv itself. */
    @Test
    fun theSoundAndTheSubtitlesOfTheChannelAreChosenOverOneConnection() {
        watch()
        onUi { live.zap(forward = true) }
        waitFor("the second, its tracks known") { provider.channels.last() == "2" && isPlaying && live.offeredTracks.value.size == 3 }
        assertEquals("fr", live.playingTracks.value[TrackKind.AUDIO]?.language)
        click(BUTTON)
        waitFor("what there is") { listOf("Anglais · $sound", "Français · $sound", "Français", "Désactivés").all { node(it) != null } }
        capture("tracks")
        click("Anglais · $sound")
        waitFor("mpv plays the other sound") { mpv.get("aid") == "2" && live.playingTracks.value[TrackKind.AUDIO]?.language == "en" }
        assertNull(onUi { node("Désactivés") }, "the sheet is closed")

        click(BUTTON)
        // The language alone is that of the subtitles.
        click("Français")
        waitFor("mpv plays the subtitles") { mpv.get("sid") == "1" && live.playingTracks.value[TrackKind.SUBTITLE]?.language == "fr" }
        click(BUTTON)
        click("Désactivés")
        waitFor("mpv plays none") { mpv.get("sid") == "no" && live.playingTracks.value[TrackKind.SUBTITLE] == null }

        assertTrue(isPlaying)
        assertEquals(listOf("1", "2"), provider.channels, "the stream goes on")
        assertOneAtATime()
    }

    /** The settings of the profile, on what plays. */
    @Test
    fun aLanguageChosenInTheSettingsIsThatOfTheChannelThatPlays() {
        watch()
        onUi { live.zap(forward = true) }
        waitFor("the second, its tracks known") { provider.channels.last() == "2" && isPlaying && live.offeredTracks.value.size == 3 }
        onUi { session.data.chooseAudio("en") }
        waitFor("the other sound") { mpv.get("aid") == "2" }
        onUi { session.data.chooseSubtitles(listOf("fr")) }
        waitFor("the subtitles") { mpv.get("sid") == "1" }
        assertEquals(listOf("1", "2"), provider.channels, "the stream goes on")
    }

    @Test
    fun closedTheWindowLeavesNoConnectionNorThreadOfTheEngine() {
        watch()
        assertEquals(0, onUi { scene.close(); session.close(); isClosed = true; open }, "closed before it returns")
        assertTrue(engines.awaitEnd(10.seconds))
        fun threads() = Thread.getAllStackTraces().keys.map { it.name }.filter { it.startsWith("mpv-") || it == "vlc-relay" }
        val since = TimeSource.Monotonic.markNow()
        while (threads().isNotEmpty() && since.elapsedNow() < 10.seconds) Thread.sleep(20)
        assertEquals(emptyList(), threads())
        assertEquals(listOf("1"), provider.channels)
    }
}

/** What the button of the tracks says. */
private const val BUTTON = "Piste audio, Sous-titres"

/** The red of the test streams. */
internal fun isRed(color: Int) = (color shr 16 and 0xFF) > 180 && (color shr 8 and 0xFF) < 70 && (color and 0xFF) < 70

class FakeMpvStreamsTest : DesktopStreamsTest() {
    override fun core(listener: MpvCore.Listener): MpvCore = FakeMpvCore(listener).apply { isLasting = true; isSubtitled = { true } }
    override val sound = "Mono"
}

/** With the libmpv of the system: skipped where there is none. */
class NativeMpvStreamsTest : DesktopStreamsTest() {
    override fun core(listener: MpvCore.Listener): MpvCore = nativeCore(listener)
    override val sound = "Mono · AAC"

    companion object {
        @BeforeClass
        @JvmStatic
        fun needsLibmpv() = Assume.assumeTrue("no libmpv here", runCatching { MpvLibrary.find() }.isSuccess)
    }
}
