package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The level of the effects, chosen in the settings of the PC. Over a simulated engine and a fictive panel. */
class DesktopLevelTest {
    private val provider = MovieProvider()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } })
    private val session get() = window.session

    @BeforeTest
    fun start() {
        window.launch(provider.source)
        window.waitFor("the logo in the list") { window.seen(MovieProvider.GREEN) > 50 }
    }

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    private fun level() = runBlocking { session.data.renderLevel().first() }

    private fun choose(name: String) {
        window.click("Réglages")
        window.click("Apparence")
        window.click("Effets visuels")
        window.waitFor("the levels") { window.shows("Automatique (Standard)") && window.shows("QorveL utilise le niveau Standard.") }
        assertFalse(window.onUi { window.shows("QorveL mesure") })
        window.click(name)
    }

    @Test
    fun theLevelThatIsChosenIsThatOfThePicturesAndIsKept() {
        assertEquals(RenderLevel.STANDARD, level(), "until it is chosen")
        val logos = session.logos.value
        val posters = session.posters.value
        choose("Léger")
        window.waitFor("the pictures are loaded within its budget") { session.logos.value !== logos && session.posters.value !== posters }
        assertEquals(RenderLevel.LIGHT, level())
        assertEquals(PlaybackState.Playing, engines.single().state.value, "what plays goes on")
        window.capture("level-1280")
        window.menu(0)
        window.waitFor("the logo, by what loads them now") { window.seen(MovieProvider.GREEN) > 50 }
        window.quit()
        window.launch()
        assertEquals(RenderLevel.LIGHT, level())
    }

    @Test
    fun fromAChildsProfileItAsksForThePin() {
        val viewers = session.data.viewers
        runBlocking {
            assertTrue(viewers.source.create("Tim", Pin.of("1379"), null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await())
        }
        window.waitFor("the child watches") { viewers.current.value?.profile?.isChild == true }
        choose("Riche")
        window.waitFor("its PIN is asked for") { window.shows("Code PIN de ce profil") }
        assertEquals(RenderLevel.STANDARD, level())
        window.type("1379")
        window.click("Valider")
        window.waitFor("it is chosen") { level() == RenderLevel.RICH }
    }
}
