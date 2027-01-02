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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import io.github.zimbrel.qorvel.ui.AppData
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import javax.swing.SwingUtilities
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.impl.use
import org.jetbrains.skiko.MainUIDispatcher

/** The app in French over a folder of its own, all its window shows drawn on a scene of 1280 by 800, driven by a mouse and a keyboard. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal class WindowOnScene(private val engineIn: (AppData) -> PlaybackEngine<PictureOutput>, private val keyring: Keyring = NoKeyring, private val offersVault: Boolean = IS_VAULT_OFFERED, private val isListPerSource: Boolean = IS_LIST_PER_SOURCE, private val pick: (title: String) -> File? = { null }) : AutoCloseable {
    val folder: Path = Files.createTempDirectory("desktop-scene")
    private val language = Locale.getDefault()
    private lateinit var instance: OnlyInstance
    private var scene: ImageComposeScene? = null
    private var nanos = 0L

    val back = DesktopBack()
    lateinit var session: DesktopSession
        private set

    /** What the work behind the window waits for, as on a slow disk, where it asks for the time to write it: null to go on. */
    @Volatile var slowness: CountDownLatch? = null
    private val clock = object : Clock {
        override fun now(): Instant {
            if (!SwingUtilities.isEventDispatchThread()) slowness?.await()
            return Clock.System.now()
        }
    }

    /** How long the time that goes by is ahead. */
    @Volatile var ahead: Duration = Duration.ZERO

    /** Each time it was said whether the picture is to have the whole screen. */
    val saidWhole: MutableList<Boolean> = CopyOnWriteArrayList()
    val isWhole: Boolean get() = saidWhole.lastOrNull() == true

    init {
        Locale.setDefault(Locale.FRANCE)
    }

    /** Launches the app, on what the launch before left; on [source] the first time. */
    fun launch(source: SourceEntry.Xtream? = null): String? {
        instance = (OnlyInstance.take(folder) as Launch.First).instance
        session = DesktopSession(instance, BuildDate(Instant.fromEpochSeconds(1_796_083_200), "0.0.15"), keyring = keyring, clock = clock, engineIn = engineIn, offersVault = offersVault, elapsed = { System.nanoTime().nanoseconds + ahead }, isListPerSource = isListPerSource, pick = pick)
        val id = source?.resolve()?.let { panel ->
            runBlocking {
                withTimeout(60_000) { session.data.sources.await().add("Panel", panel.addresses.single(), panel.secrets).also { session.data.importer.await().import(it) } }
            }
        }
        onUi {
            session.inFront(true)
            scene = ImageComposeScene(1280, 800, Density(1f), MainUIDispatcher) {
                CompositionLocalProvider(LocalCursorBlinkEnabled provides false) { DesktopRoot(session, back) { saidWhole += it } }
            }
        }
        return id
    }

    /** Closes the window as its viewer does, then waits as the process does. */
    fun quit(await: () -> Unit = { session.awaitWrites(10.seconds) }) {
        onUi {
            scene?.close() ?: return@onUi
            scene = null
            session.close()
        }
        await()
        instance.close()
    }

    override fun close() {
        if (scene != null) quit()
        Locale.setDefault(language)
        folder.toFile().deleteRecursively()
    }

    fun <T> onUi(block: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    fun frames(count: Int = 1) = repeat(count) {
        Thread.sleep(10)
        nanos += 16_000_000
        onUi { scene!!.render(nanos).close() }
    }

    fun waitFor(what: String, condition: () -> Boolean) {
        val since = TimeSource.Monotonic.markNow()
        while (!onUi(condition)) {
            if (since.elapsedNow() > 20.seconds) {
                capture("never")
                throw AssertionError("never: $what; focus ${onUi(::focused)}; channel ${session.playing.live.session?.playback?.value}, movie ${session.playing.movie.session?.state?.value}, ${onUi(::written)}")
            }
            frames()
        }
    }

    /** As the merge of what another device says leaves the database: the profile in use, which is given, is a child's from then on. */
    fun makeItAChildElsewhere(): String {
        val viewers = session.data.viewers
        val profile = checkNotNull(viewers.current.value).profile
        val now = System.currentTimeMillis()
        runBlocking { session.data.database.await() }.profileQueries.receive(profile.name, true, null, null, null, null, null, null, now, now, profile.id)
        waitFor("it is a child's") { viewers.current.value?.profile?.isChild == true }
        return profile.id
    }

    /** What must not happen has the time to. */
    fun moment() = frames(60)

    /** [then] comes at once, before anything else is done on the thread of the windows. */
    fun click(x: Int, y: Int, then: () -> Unit = {}) {
        listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release).forEach { type ->
            onUi {
                scene!!.sendPointerEvent(type, Offset(x.toFloat(), y.toFloat()), timeMillis = nanos / 1_000_000)
                if (type == PointerEventType.Release) then()
            }
            frames(2)
        }
        frames(5)
    }

    /** Clicks in the middle of the first of what is named [text], written on the screen or said of it; or of the [last]. */
    fun click(text: String, last: Boolean = false, then: () -> Unit = {}) {
        waitFor("$text to click") { named(text).isNotEmpty() }
        // A sheet comes up from below: where it stops.
        frames(30)
        val at = onUi { named(text).let { if (last) it.last() else it.first() }.boundsInRoot.center }
        click(at.x.toInt(), at.y.toInt(), then)
    }

    private fun named(text: String) = scene!!.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }.filter { node ->
        text in node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    /** Whether something is named [text]. On the thread of the windows. */
    fun has(text: String): Boolean = named(text).isNotEmpty()

    fun press(key: Key, character: Char = '￿') {
        listOf(KeyEventType.KeyDown, KeyEventType.KeyUp).forEach { type -> onUi { scene!!.sendKeyEvent(KeyEvent(key, type, codePoint = character.code)) }; frames(2) }
        frames(5)
    }

    /** What is said of what the keys are on, nothing where they are on nothing. On the thread of the windows. */
    fun focused(): List<String> = scene!!.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }.filter { it.config.getOrNull(SemanticsProperties.Focused) == true }
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    /** The entry of the menu at this row: the TV, the guide, the movies, the series, the search, the settings. */
    fun menu(row: Int) = click(40, 28 + 56 * row)

    /** Writes [text] where a text is asked for, as the keyboard of the system does. */
    fun type(text: String) {
        fun field() = scene!!.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.SetText)?.action }
        waitFor("where to write") { field() != null }
        onUi { field()!!(AnnotatedString(text)) }
        frames(5)
    }

    /** What is written where a text is asked for, null where none is. On the thread of the windows. */
    fun typed(): String? = scene!!.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.EditableText) }?.text

    /** Whether [text] is on the screen. On the thread of the windows. */
    fun shows(text: String): Boolean = scene!!.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
        .any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text } }

    /** All that is written on the screen. On the thread of the windows. */
    private fun written(): List<String> = scene!!.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }.flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    /** How much of [color] the window shows: one point in 16 is looked at. On the thread of the windows. */
    fun seen(color: Int): Int = scene!!.render(nanos).use { image ->
        Bitmap.makeFromImage(image).use { shown -> (0 until shown.height step 4).sumOf { y -> (0 until shown.width step 4).count { x -> shown.getColor(x, y) == color } } }
    }

    /** Kept for whoever runs the tests to look at. */
    fun capture(name: String) {
        repeat(8) { Thread.sleep(150); frames(2) }
        val file = File(System.getProperty("qorvel.captures"), "$name.png").also { it.parentFile.mkdirs() }
        file.writeBytes(onUi { scene!!.render(nanos).use { image -> image.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes } } })
    }
}
