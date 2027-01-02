package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.input.key.Key
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.keys.Shortcut
import java.awt.event.KeyEvent
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The sound cut by a key, and the page that says the keys, over simulated engines and a fictive panel. */
class DesktopSoundAndHelpTest {
    private val provider = MovieProvider()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } })

    private val engine get() = engines.last()
    private val live get() = window.session.playing.live
    private val movie get() = window.session.playing.movie

    @BeforeTest
    fun start() {
        window.launch(provider.source)
        plays("a channel")
    }

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    private fun plays(what: String, since: Int = 0) = window.waitFor(what) { engines.size > since && engine.state.value == PlaybackState.Playing }

    private fun shows(text: String) = window.onUi { window.shows(text) }

    @Test
    fun theSoundIsCutByMOverTheSameStreamAndStaysSoFromOneChannelToTheNext() {
        assertFalse(engine.isMuted || shows(CUT))
        window.press(Key.M, 'm')
        window.waitFor("it is said") { engine.isMuted && window.shows(CUT) }
        assertEquals(1 to 1, engines.size to engine.preparations, "the stream goes on")
        assertEquals(PlaybackState.Playing, engine.state.value)
        window.capture("muted-1280")
        window.press(Key.F, 'f')
        window.waitFor("the whole screen") { window.isWhole && window.shows(CUT) }
        window.capture("muted-fullscreen-1280")
        window.press(Key.Escape)

        window.onUi { live.session!!.zap(forward = true) }
        window.waitFor("the second channel") { engine.preparations == 2 && engine.state.value == PlaybackState.Playing }
        assertTrue(engine.isMuted && shows(CUT))
        val before = engines.size
        window.onUi { window.session.inFront(false); window.session.inFront(true) }
        plays("another engine", before)
        assertTrue(engine.isMuted)

        window.menu(5)
        window.waitFor("it is said under the settings") { window.shows(CUT) }
        window.press(Key.M, 'm')
        window.waitFor("the sound is back") { !engine.isMuted && !window.shows(CUT) }
        assertEquals(1, engine.preparations)
    }

    @Test
    fun cutForTheChannelsItIsForTheMovies() {
        window.press(Key.M, 'm')
        window.menu(2)
        window.waitFor("the catalogue") { window.shows("Alpha Road") }
        window.click(180, 260)
        window.waitFor("its sheet") { window.shows("A fictive story.") }
        val before = engines.size
        window.click(760, 150)
        plays("the movie", before)
        window.waitFor("it is said over it") { engine.isMuted && window.shows(CUT) }
        window.capture("muted-movie-1280")
        assertFalse(shows("Gamma · $CUT"), "the channel is stopped")
        window.press(Key.M, 'm')
        window.waitFor("the sound is back") { !engine.isMuted && !window.shows(CUT) }
        assertEquals(1, engine.preparations)
        assertTrue(movie.session != null)
    }

    @Test
    fun thePagesChangeTheChannelOnTheTvAlone() {
        fun channel() = window.onUi { live.session!!.state.value.channel }
        val first = channel()
        window.press(Key.PageDown)
        window.waitFor("the next one") { live.session!!.state.value.channel != first && engine.preparations == 2 && engine.state.value == PlaybackState.Playing }
        window.press(Key.PageUp)
        window.waitFor("back to the first") { live.session!!.state.value.channel == first && engine.preparations == 3 && engine.state.value == PlaybackState.Playing }

        // With the keys in the list, which would go down a page.
        window.press(Key.DirectionDown)
        window.press(Key.PageDown)
        window.waitFor("the next one") { live.session!!.state.value.channel != first }
        window.press(Key.PageUp)
        window.waitFor("back to the first") { live.session!!.state.value.channel == first }
        window.menu(1)
        window.press(Key.PageDown)
        window.moment()
        assertEquals(first, channel(), "the guide goes through its own pages")
    }

    /** As Java tells of them: the number X11 gives them, in the text alone. */
    @Test
    fun theKeysOfTheTracksAreKnownByTheirNumber() {
        class Pressed(code: Int, private val raw: Int) : KeyEvent(javax.swing.JPanel(), KEY_PRESSED, 0, 0, code, CHAR_UNDEFINED) {
            override fun paramString() = super.paramString().replace("rawCode=0,", "rawCode=$raw,")
        }
        assertEquals(Shortcut.NEXT, trackKey(Pressed(KeyEvent.VK_UNDEFINED, 171)))
        assertEquals(Shortcut.PREVIOUS, trackKey(Pressed(KeyEvent.VK_UNDEFINED, 173)))
        assertNull(trackKey(Pressed(KeyEvent.VK_UNDEFINED, 172)), "play and pause")
        assertNull(trackKey(Pressed(KeyEvent.VK_N, 171)))
    }

    @Test
    fun theNextLaunchHasItsSound() {
        window.press(Key.M, 'm')
        window.waitFor("it is cut") { engine.isMuted }
        val before = engines.size
        window.quit()
        window.launch()
        plays("a channel", before)
        assertFalse(engine.isMuted || shows(CUT))
    }

    @Test
    fun theQuestionMarkOpensThePageOfTheKeysAndTheSettingsLeadToIt() {
        window.press(Key.Slash, '?')
        window.waitFor("the page") { window.shows("Double-clic sur l’image") }
        window.capture("help-1280")
        HELP.forEach { assertTrue(shows(it), it) }
        assertEquals(PlaybackState.Playing, engine.state.value, "the channel goes on")
        window.press(Key.Escape)
        window.waitFor("back to the TV") { engine.surface != null }

        window.menu(5)
        window.waitFor("its line in the settings") { window.shows("Clavier et souris") }
        assertFalse(shows("Double-clic sur l’image"), "the settings open on their first page")
        window.waitFor("the first page beside them") { listOf("Boutons et gestes", "Sous-titres", "Arrêt automatique", "Version").all(window::shows) }
        assertFalse(listOf("Petite fenêtre", "Toucher l’image", "Mise à jour").any(::shows), "a PC has none of them")
        window.capture("settings-1280")
        window.press(Key.Slash, '?')
        window.waitFor("the page, from the settings too") { window.shows("Double-clic sur l’image") }
    }

    @Test
    fun typedInAFieldTheyAreLetters() {
        window.press(Key.Slash, '/')
        window.waitFor("the search") { engine.surface == null }
        window.press(Key.Slash, '?')
        window.press(Key.M, 'm')
        window.moment()
        assertFalse(engine.isMuted || shows(CUT) || shows("Double-clic sur l’image"))
    }

    private companion object {
        const val CUT = "Son coupé"

        /** Each key, then what it does. */
        val HELP = listOf(
            "F", "Plein écran, puis retour", "L", "Liste des chaînes", "Page suivante", "Page précédente", "G", "Guide des programmes", "/", "Recherche", "T", "Dans le guide : revenir à maintenant",
            "Espace", "Mettre en pause ou reprendre", "M", "Couper ou rendre le son", "?", "Échap", "Revenir d’un niveau",
            "Flèches, Entrée", "Se déplacer dans la liste et le guide", "Gauche, Droite", "Pendant un film ou un replay : reculer ou avancer", "Menu, Maj + F10", "Menu de la chaîne ou du groupe",
            "Clic droit : menu", "Ctrl + clic : cocher",
        )
    }
}
