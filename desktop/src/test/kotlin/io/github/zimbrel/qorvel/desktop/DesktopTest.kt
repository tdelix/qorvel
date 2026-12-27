package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceState
import java.awt.Rectangle
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient

class DesktopTest {
    private val folder: Path = Files.createTempDirectory("desktop-test")

    private inline fun <T> opened(build: BuildDate, okHttp: OkHttpClient = OkHttpClient(), use: (DesktopSession) -> T): T =
        (OnlyInstance.take(folder) as Launch.First).instance.use { instance -> DesktopSession(instance, build, okHttp = okHttp).use(use) }

    @AfterTest
    fun stop() {
        folder.toFile().deleteRecursively()
    }

    @Test
    fun theDataLivesInTheFolderOfTheUserOfEachSystem() {
        val home = Paths.get("/h/u")
        assertEquals(Paths.get("/h/u/.local/share/qorvel"), DataFolder.of("Linux", home) { null })
        assertEquals(Paths.get("/data/qorvel"), DataFolder.of("Linux", home) { if (it == "XDG_DATA_HOME") "/data" else null })
        assertEquals(Paths.get("/h/u/.local/share/qorvel"), DataFolder.of("Linux", home) { if (it == "XDG_DATA_HOME") "relative" else null })
        assertEquals(Paths.get("/h/u/Library/Application Support/QorveL"), DataFolder.of("Mac OS X", home) { null })
        assertEquals(Paths.get("/roaming/QorveL"), DataFolder.of("Windows 11", home) { if (it == "APPDATA") "/roaming" else null })
        assertEquals(Paths.get("/h/u/AppData/Roaming/QorveL"), DataFolder.of("Windows 11", home) { null })
    }

    @Test
    fun theKeyIsInAFileOnlyItsUserCanReadAndOpensWhatItSealedAfterARestart() {
        val file = folder.resolve("device.key")
        val sealed = FileDeviceKey(file).run { assertNull(existing()); create() }.seal("secret".toByteArray())
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        assertContentEquals("secret".toByteArray(), FileDeviceKey(file).existing()!!.open(sealed))
    }

    @Test
    fun aKeyFileOthersCouldReadIsClosedAgainWhenItIsOpened() {
        val file = folder.resolve("device.key")
        FileDeviceKey(file).create()
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"))
        FileDeviceKey(file).existing()
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
    }

    @Test
    fun aFileThatIsNoKeyIsAnErrorAndNotNoKey() {
        val file = folder.resolve("device.key")
        Files.write(file, ByteArray(5))
        assertFailsWith<IOException> { FileDeviceKey(file).existing() }
    }

    @Test
    fun theSourcesAreReadAgainWithTheSameKeyAfterTheWindowWasClosedAndOpened() = runBlocking {
        withTimeout(60_000) {
            val build = BuildDate(kotlin.time.Instant.fromEpochSeconds(1_796_083_200), "0.0.15")
            val id = opened(build) { session ->
                session.data.sources.await().add("List", null, SourceSecrets.M3u("http://list.example.invalid/a.m3u"))
            }
            opened(build) { session ->
                val opened = session.data.sources.await().open(id)!!
                assertEquals("http://list.example.invalid/a.m3u", (opened.secrets as SourceSecrets.M3u).listUrl)
            }
            assertTrue(Files.exists(folder.resolve(DesktopSession.DATABASE_FILE)))
        }
    }

    /** The copy kept before gives its place to the last, as the question says in each language. */
    @Test
    fun aDamagedDatabaseIsStartedOverOnceAgreedToAndItsCopyReplacesTheOneBefore() = runBlocking {
        withTimeout(60_000) {
            val database = folder.resolve(DesktopSession.DATABASE_FILE)
            val aside = Files.createDirectories(folder.resolve("${DesktopSession.DATABASE_FILE}.aside")).resolve(DesktopSession.DATABASE_FILE)
            Files.writeString(aside, "an older copy")
            Files.writeString(database, "no database at all, ".repeat(400))
            opened(BuildDate(kotlin.time.Instant.fromEpochSeconds(1_796_083_200), "0.0.15")) { session ->
                val flow = session.data.sourceFlow
                assertTrue(session.data.canStartOver)
                flow.start("")
                assertEquals(DataFailure.DAMAGED, (flow.state.first { it is SourceState.Unavailable } as SourceState.Unavailable).reason)
                assertEquals("an older copy", Files.readString(aside), "never by itself")
                flow.startOver()
                flow.state.first { it is SourceState.Editing }
                assertTrue(Files.readString(aside).startsWith("no database at all"))
                assertEquals(emptyList(), session.data.sources.await().all())
            }
            val replaced = mapOf("" to "in place of an older copy", "-fr" to "à la place d’une copie plus ancienne", "-de" to "anstelle einer älteren Kopie", "-es" to "en lugar de una copia más antigua", "-nl" to "in plaats van een oudere kopie")
            assertEquals(setOf(true), replaced.map { (language, words) -> words in question(language) }.toSet())
        }
    }

    /** It would go on writing in the files moved. A second window cannot ask for that any more: it does not open. */
    @Test
    fun aDatabaseAnotherProcessHasOpenIsNeitherOpenedNorSetAside() {
        val database = folder.resolve(DesktopSession.DATABASE_FILE)
        Files.writeString(database, "no database at all")
        val other = AnotherLaunch(folder, "never answers", 10.seconds)
        try {
            assertEquals("First", other.said())
            assertEquals(Launch.Unanswered, OnlyInstance.take(folder, 500.milliseconds))
            assertEquals("no database at all", Files.readString(database))
            assertTrue(Files.notExists(folder.resolve("${DesktopSession.DATABASE_FILE}.aside")))
        } finally {
            other.kill()
        }
    }

    private fun question(language: String): String = text("data_start_over_message", language)

    private fun text(name: String, language: String): String =
        Files.readAllLines(Paths.get("../resources/src/commonMain/composeResources/values$language/strings.xml")).single { "\"$name\"" in it }

    /** It is said where the key store was tried, and was of no use. */
    @Test
    fun aKeyKeptInAFileIsSaidToBeThereForWantOfTheKeyStore() {
        val why = mapOf("" to "is missing, locked, or refused", "-fr" to "est absent, verrouillé, ou a refusé", "-de" to "fehlt, ist gesperrt oder hat", "-es" to "no existe, está bloqueado o ha rechazado", "-nl" to "ontbreekt, is vergrendeld of weigerde")
        assertEquals(emptyList(), why.filter { (language, words) -> words !in text("desktop_key_warning", language) }.keys.toList())
    }

    @Test
    fun theSizeOfTheWindowIsKeptAndWhatIsNotASizeIsNot() {
        val memory = WindowMemory(folder.resolve("window.properties"))
        assertEquals(WindowMemory.DEFAULT, memory.load())
        memory.save(WindowSize(420, 800))
        assertEquals(WindowSize(420, 800), WindowMemory(folder.resolve("window.properties")).load())
        memory.save(WindowSize(10, 10))
        assertEquals(WindowSize(420, 800), memory.load())
        Files.writeString(folder.resolve("window.properties"), "width=abc\nheight=700\n")
        assertEquals(WindowMemory.DEFAULT, memory.load())
    }

    @Test
    fun thePlaceOfTheWindowIsKeptWithItsSize() {
        val memory = WindowMemory(folder.resolve("window.properties"))
        memory.save(WindowSize(900, 700, -40, 25))
        assertEquals(WindowSize(900, 700, -40, 25), memory.load())
        memory.save(WindowSize(900, 700))
        assertEquals(WindowSize(900, 700), memory.load(), "one that is not known is not that of before")
    }

    @Test
    fun aWindowIsBroughtBackWhereItIsSeen() {
        val screens = listOf(Rectangle(0, 30, 1280, 770), Rectangle(1280, 0, 1920, 1080))
        fun seen(width: Int, height: Int, x: Int?, y: Int?) = WindowSize(width, height, x, y).seenOn(screens)
        assertEquals(WindowSize(900, 700, 100, 60), seen(900, 700, 100, 60), "one that is seen stays")
        assertEquals(WindowSize(1280, 770), seen(1282, 885, null, null), "larger than the screen")
        assertEquals(WindowSize(1280, 770, 0, 30), seen(2000, 1000, -900, 10))
        assertEquals(WindowSize(900, 700, 190, 65), seen(900, 700, 5000, 5000), "on a screen that is gone: in the middle of the main one")
        assertEquals(WindowSize(900, 700, 2300, 380), seen(900, 700, 3000, 800), "half out of the second one")
        assertEquals(WindowSize(900, 700), WindowSize(900, 700, 10, 10).seenOn(emptyList()))
    }

    @Test
    fun outOfTheFullscreenTheWindowIsWhatItWasBefore() {
        val state = WindowState(size = DpSize(1000.dp, 700.dp), position = WindowPosition(50.dp, 60.dp))
        val window = PlacedWindow(state, WindowMemory.DEFAULT)
        window.showFullscreen(true)
        assertEquals(WindowPlacement.Fullscreen, state.placement)
        // As the system tells it.
        state.size = DpSize(1920.dp, 1080.dp)
        state.position = WindowPosition(0.dp, 0.dp)
        assertEquals(WindowSize(1000, 700, 50, 60), window.kept, "closed there, it opens as it was")
        window.showFullscreen(false)
        assertEquals(WindowPlacement.Floating, state.placement)
        assertEquals(DpSize(1000.dp, 700.dp) to WindowPosition(50.dp, 60.dp), state.size to state.position)
        state.placement = WindowPlacement.Maximized
        window.showFullscreen(true)
        window.showFullscreen(false)
        assertEquals(WindowPlacement.Maximized, state.placement)
    }

    @Test
    fun theBuildDateComesFromTheBuild() {
        val built = BuildDate.read()
        assertTrue(built.time.epochSeconds > 1_796_083_200L, "a date later than 2026-12-01: ${built.time}")
        assertEquals(1_796_083_200L, BuildDate.parse(Properties().apply { setProperty("buildTimeEpochSeconds", "1796083200") }).time.epochSeconds)
    }

    @Test
    fun closingTheWindowStopsTheNetworkThreadsAndTheData() {
        val client = OkHttpClient()
        opened(BuildDate(kotlin.time.Instant.fromEpochSeconds(1_796_083_200), "0.0.15"), okHttp = client) {}
        assertTrue(client.dispatcher.executorService.isShutdown, "no thread of the network is left")
        assertEquals(0, client.connectionPool.connectionCount())
    }
}
