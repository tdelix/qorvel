package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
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

/** The list of the channels saved in a file from the settings of the PC. Over a simulated engine and a fictive panel. */
class DesktopChannelExportTest {
    private val provider = MovieProvider()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val folder: File = Files.createTempDirectory("saved-channels").toFile()
    private val saved = folder.resolve("qorvel-channels.csv")

    /** What the viewer answers, then each time it was asked for. */
    private var chosen: File? = folder
    private var pickingFails: Exception? = null
    private val asked = CopyOnWriteArrayList<String>()
    private val window = WindowOnScene(
        { FakePlaybackEngine<PictureOutput>().also { engines += it } },
        pick = { title -> asked += title; assertTrue(SwingUtilities.isEventDispatchThread()); pickingFails?.let { throw it }; chosen },
    )

    @BeforeTest
    fun start() {
        window.launch(provider.source)
        window.waitFor("a channel plays") { engines.isNotEmpty() && engines.last().state.value == PlaybackState.Playing }
    }

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
        folder.deleteRecursively()
    }

    private fun export() {
        window.click("Réglages")
        window.click("Application")
        window.click("Exporter les chaînes")
    }

    @Test
    fun theListIsSavedInTheFolderThatIsChosenWithoutAnAddress() {
        export()
        window.waitFor("the file") { saved.exists() && "Gamma" in saved.readText() }
        val text = saved.readText()
        assertTrue("Delta" in text, text)
        assertFalse("http" in text || "fictive" in text || "127.0.0.1" in text, text)
        assertEquals(listOf("Choisir un dossier"), asked.toList())
        window.waitFor("its name") { window.shows(saved.path) }
        window.capture("export-1280")
        assertFalse(window.onUi { window.shows(FAILED) })
        assertEquals(PlaybackState.Playing, engines.single().state.value, "the channel goes on")
    }

    /** Whatever they are, they may not be the app's. */
    @Test
    fun theFilesThatAreThereStayAsTheyAre() {
        val second = folder.resolve("qorvel-channels-2.csv")
        saved.writeText("one before")
        second.writeText("another before")
        export()
        val third = folder.resolve("qorvel-channels-3.csv")
        window.waitFor("the first name that is free, said") { window.shows(third.path) }
        assertTrue("Gamma" in third.readText())
        assertEquals(listOf("one before", "another before"), listOf(saved.readText(), second.readText()))
        assertEquals(3, folder.list()!!.size)
    }

    @Test
    fun withoutAFolderNothingIsSavedNorSaidToHaveFailed() {
        chosen = null
        export()
        window.waitFor("a folder is asked for") { asked.size == 1 }
        window.moment()
        assertEquals(emptyList(), folder.list().orEmpty().toList())
        assertFalse(window.onUi { window.shows(FAILED) })
    }

    @Test
    fun aFolderThatDoesNotTakeItIsToldOf() {
        chosen = folder.resolve("gone")
        export()
        window.waitFor("it is said") { window.shows(FAILED) }
    }

    /** The dialog is that of the system, which may break. */
    @Test
    fun aDialogThatBreaksIsToldOfAndMayBeAskedForAgain() {
        pickingFails = IllegalStateException("no dialog")
        export()
        window.waitFor("it is said") { window.shows(FAILED) }
        pickingFails = null
        window.click("Exporter les chaînes")
        window.waitFor("the file") { saved.exists() && window.shows(saved.path) }
    }

    @Test
    fun aFolderThatMayNotBeWrittenInIsToldOf() {
        chosen = object : File(folder.path) {
            override fun toPath(): Path = throw SecurityException("forbidden")
        }
        export()
        window.waitFor("it is said") { window.shows(FAILED) }
        assertEquals(emptyList(), folder.list().orEmpty().toList())
    }

    @Test
    fun fromAChildsProfileItAsksForThePinFirst() {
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
        window.waitFor("the file") { saved.exists() && "Gamma" in saved.readText() }
    }

    private companion object {
        const val FAILED = "Rien n’a été enregistré. Réessayez."
    }
}
