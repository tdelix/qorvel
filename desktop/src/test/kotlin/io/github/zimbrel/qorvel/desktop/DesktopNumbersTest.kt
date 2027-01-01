package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.input.key.Key
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The ways from a channel to another beside the list, and what the banner says of the programme, over simulated engines and a fictive panel of two channels. */
class DesktopNumbersTest {
    private val provider = MovieProvider()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } })
    private lateinit var source: String
    private val engine get() = engines.last()
    private val live get() = window.session.playing.live

    @BeforeTest
    fun start() {
        source = window.launch(provider.source)!!
        plays("Gamma", 1)
    }

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    /** [streams] is how many were opened so far, one after the other. */
    private fun plays(name: String, streams: Int) {
        window.waitFor("$name plays") { engines.isNotEmpty() && engine.preparations >= streams && engine.state.value == PlaybackState.Playing && live.session?.let { live.nameOf(it.state.value.channel) } == name }
        assertEquals(1 to streams, engines.size to engine.preparations, "one engine, one stream after the other")
    }

    /** What each channel shows is known: read at once, where the app waits for nothing to play. */
    private fun readGuide() = runBlocking {
        withTimeout(60_000) {
            val guides = window.session.data.guides.await()
            val guide = guides.add(provider.guideAddress)
            guides.link(source, guide, GuideOrigin.MANUAL)
            window.session.data.guideImporter.await().import(guide)
        }
    }

    private fun type(digit: Int) = window.press(Key(java.awt.event.KeyEvent.VK_0 + digit), '0' + digit)

    /** Longer than a number waits. */
    private fun letItGo() {
        Thread.sleep(2_200)
        window.moment()
    }

    @Test
    fun aNumberTypedPlaysItsChannelOnceAfterAWhileOrAtOnceByEnter() {
        type(0)
        type(2)
        window.waitFor("its name") { window.has("2") && window.has("Delta") }
        assertEquals(1, engine.preparations, "it waits for another digit")
        window.capture("number-1280")
        plays("Delta", 2)
        assertFalse(window.onUi { window.has("2") }, "gone once it plays")

        window.press(Key.F, 'f')
        window.waitFor("the whole screen") { window.isWhole }
        type(1)
        window.press(Key.Enter)
        plays("Gamma", 3)
        assertTrue(window.isWhole)
        assertEquals(3, engine.preparations)
    }

    @Test
    fun aNumberThatNoChannelHasIsSaidForAWhile() {
        type(9)
        window.press(Key.Enter)
        window.waitFor("it is said") { window.shows("Aucune chaîne n° 9") }
        window.capture("number-unknown-1280")
        window.waitFor("then no more") { !window.shows("Aucune chaîne n° 9") }
        assertEquals(1, engine.preparations)
    }

    @Test
    fun escapeOnlyTakesTheNumberAwayAndAnotherKeyDoesWhatItDoes() {
        window.press(Key.F, 'f')
        window.waitFor("the whole screen") { window.isWhole }
        type(2)
        window.press(Key.Escape)
        letItGo()
        assertTrue(window.isWhole, "the fullscreen is kept")
        type(2)
        window.press(Key.M, 'm')
        assertTrue(engine.isMuted)
        letItGo()
        plays("Gamma", 1)
    }

    @Test
    fun aClickTakesTheNumberAway() {
        type(2)
        window.menu(4)
        letItGo()
        type(2)
        letItGo()
        plays("Gamma", 1)
    }

    @Test
    fun inTheGuideTheKeysGoToTheChannelAndNothingElseIsPlayed() {
        readGuide()
        window.menu(1)
        window.waitFor("the guide") { window.shows("The news") }
        type(2)
        window.waitFor("its name") { window.has("2") }
        window.press(Key.Enter)
        window.waitFor("the keys are on what it shows") { window.focused().any { "The news" in it } }
        window.capture("number-guide-1280")
        window.moment()
        plays("Gamma", 1)
        // Its line is the second one: the arrow leads to the first.
        val second = window.onUi { window.focused() }
        window.press(Key.DirectionLeft)
        window.press(Key.DirectionLeft)
        window.press(Key.DirectionLeft)
        assertTrue(window.onUi { window.focused() }.any { "Delta" in it }, "it was on $second")
    }

    /** The row of the digits of a French keyboard gives them with Shift only. */
    @Test
    fun aDigitIsKnownByItsPlaceWhereTheKeyboardHasAnotherSign() {
        assertEquals(7, digitOf('7', Key.NumPad7, isShifted = false, rowCode = null))
        assertEquals(1, digitOf('&', Key.One, isShifted = false, rowCode = null))
        assertEquals(1 to 0, digitOf('&', Key.Unknown, isShifted = false, rowCode = 10) to digitOf('à', Key.Unknown, isShifted = false, rowCode = 19))
        assertNull(digitOf('!', Key.One, isShifted = true, rowCode = 10), "Shift asks for the other sign")
        assertNull(digitOf('q', Key.Q, isShifted = false, rowCode = 24))
        assertNull(digitOf('￿', Key.F1, isShifted = false, rowCode = 67))
    }

    @Test
    fun theButtonsGoToTheNextAndToThePreviousChannel() {
        window.click("Chaîne suivante")
        plays("Delta", 2)
        window.click("Chaîne précédente")
        plays("Gamma", 3)
    }

    @Test
    fun theSheetOfTheProgrammeIsClosedByEscapeAndTheChannelPlaysOn() {
        readGuide()
        // As the banner writes the names of the provider, set apart from the line.
        val title = "\u2068The news\u2069"
        window.waitFor("what is on") { window.has(title) }
        window.capture("banner-1280")
        window.click(title)
        window.waitFor("its sheet") { window.shows("Regarder") }
        window.capture("sheet-1280")
        window.press(Key.Escape)
        window.waitFor("it is closed") { !window.shows("Regarder") }
        plays("Gamma", 1)
    }

    @Test
    fun theHelpSaysIt() {
        window.press(Key.Slash, '?')
        window.waitFor("the keys") { window.shows("Numéro de chaîne") }
    }
}
