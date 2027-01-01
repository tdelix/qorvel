package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** A failure of the app on a PC: kept in its folder, and saved elsewhere from the settings alone. Over a simulated engine and a fictive panel. */
class DesktopCrashTest {
    private val provider = MovieProvider()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val folder: File = Files.createTempDirectory("saved-crashes").toFile()
    private val saved = folder.resolve("qorvel-crash.txt")

    /** What the viewer answers, then each time it was asked for. */
    private var chosen: File? = folder
    private val asked = CopyOnWriteArrayList<String>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } }, pick = { title -> asked += title; chosen })

    /** What the one before was told, and the one before itself, put back at the end. */
    private val handedOver = CopyOnWriteArrayList<String>()
    private val former = Thread.getDefaultUncaughtExceptionHandler()

    @BeforeTest
    fun start() {
        Thread.setDefaultUncaughtExceptionHandler { thread, _ -> handedOver += thread.name }
        window.launch(provider.source)
        window.waitFor("a channel plays") { engines.isNotEmpty() && engines.last().state.value == PlaybackState.Playing }
        DesktopCrashes(window.folder, "0.0.15").also { it.install() }.session = window.session
    }

    @AfterTest
    fun stop() {
        Thread.setDefaultUncaughtExceptionHandler(former)
        window.close()
        provider.close()
        folder.deleteRecursively()
    }

    private fun kept() = DesktopCrashes.reportsIn(window.folder).files()

    private fun fail() = Thread({ error("at http://fictive.invalid/live/someone/1.ts") }, "a thread that fails").run { start(); join() }

    private fun export() {
        window.click("Réglages")
        window.click("Application")
        window.click(ENTRY)
    }

    @Test
    fun aFailureIsKeptWithWhatTheAppSaidThenSaidAsItWas() {
        window.session.journal.warn("a guide could not be read: http://fictive.invalid/xmltv.php?username=someone")
        window.waitFor("the level is read") { window.session.lastRenderLevel.value != null }
        fail()
        val text = kept().single().readText()
        listOf("version: 0.0.15", "level: standard", "thread: a thread that fails", "failure: java.lang.IllegalStateException", "a guide could not be read").forEach { assertTrue(it in text, "$it in $text") }
        assertFalse("someone" in text || "xmltv" in text || "/live/" in text, text)
        assertEquals(listOf("a thread that fails"), handedOver.toList())
        assertEquals(emptyList(), asked.toList(), "nothing leaves the folder of the app by itself")
    }

    /** One that fails as the window is drawn does so on that thread. */
    @Test
    fun aFailureOfTheThreadOfTheWindowsIsKeptToo() {
        SwingUtilities.invokeLater { error("drawn wrong") }
        window.waitFor("the report") { kept().size == 1 }
        assertTrue("failure: java.lang.IllegalStateException" in kept().single().readText())
        assertEquals(1, handedOver.size)
    }

    @Test
    fun withoutAnyItIsSaidAndNoFolderIsAskedFor() {
        export()
        window.waitFor("it is said") { window.shows("Aucun plantage n’a été enregistré.") }
        assertEquals(emptyList(), asked.toList())
    }

    @Test
    fun theyAreSavedWhereTheViewerChoosesAndOverNothing() {
        fail()
        saved.writeText("one before")
        export()
        val second = folder.resolve("qorvel-crash-2.txt")
        window.waitFor("the first name that is free, said") { window.shows(second.path) }
        assertEquals(kept().single().readText(), second.readText())
        assertEquals("one before", saved.readText())
        assertEquals(listOf("Choisir un dossier"), asked.toList())
        assertEquals(PlaybackState.Playing, engines.single().state.value, "the channel goes on")
    }

    @Test
    fun withoutAFolderNothingIsSavedNorSaidToHaveFailed() {
        fail()
        chosen = null
        export()
        window.waitFor("a folder is asked for") { asked.size == 1 }
        window.moment()
        assertEquals(emptyList(), folder.list().orEmpty().toList())
        assertFalse(window.onUi { window.shows(FAILED) })
        chosen = folder.resolve("gone")
        window.click(ENTRY)
        window.waitFor("one that does not take it is told of") { window.shows(FAILED) }
    }

    @Test
    fun fromAChildsProfileItAsksForThePinFirst() {
        fail()
        val viewers = window.session.data.viewers
        runBlocking {
            assertTrue(viewers.source.create("Tim", Pin.of("1379"), null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await())
        }
        window.waitFor("the child watches") { viewers.current.value?.profile?.isChild == true }
        export()
        window.waitFor("its PIN is asked for") { window.shows("Code PIN de ce profil") }
        assertEquals(emptyList(), asked.toList())
        window.type("1379")
        window.click("Valider")
        window.waitFor("the file") { saved.exists() && window.shows(saved.path) }
    }

    private companion object {
        const val ENTRY = "Rapports de plantage"
        const val FAILED = "Rien n’a été enregistré. Réessayez."
    }
}
