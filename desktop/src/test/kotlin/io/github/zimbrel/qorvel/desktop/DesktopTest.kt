package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.db.SetAsideException
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceState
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DesktopTest {
    private val folder: Path = Files.createTempDirectory("desktop-test")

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
            val id = DesktopSession(folder, build).use { session ->
                session.data.sources.await().add("List", null, SourceSecrets.M3u("http://list.example.invalid/a.m3u"))
            }
            DesktopSession(folder, build).use { session ->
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
            DesktopSession(folder, BuildDate(kotlin.time.Instant.fromEpochSeconds(1_796_083_200), "0.0.15")).use { session ->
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

    /** It would go on writing in the files moved: two windows are two processes. */
    @Test
    fun aDatabaseAnotherWindowHasOpenIsNotSetAside() {
        val lock = folder.resolve(DesktopSession.LOCK_FILE)
        val moves = java.util.concurrent.atomic.AtomicInteger()
        DataUse(lock).use { use ->
            val other = ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"), OtherWindow::class.java.name, lock.toString())
                .redirectError(ProcessBuilder.Redirect.INHERIT).start()
            try {
                assertEquals("open", other.inputStream.bufferedReader().readLine())
                repeat(2) { assertFailsWith<SetAsideException> { use.alone { moves.incrementAndGet() } } }
                assertEquals(0, moves.get())
            } finally {
                other.outputStream.close()
                other.waitFor()
            }
            use.alone { moves.incrementAndGet() }
            assertEquals(1, moves.get())
        }
    }

    private fun question(language: String): String =
        Files.readAllLines(Paths.get("../resources/src/commonMain/composeResources/values$language/strings.xml")).single { "\"data_start_over_message\"" in it }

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
    fun theBuildDateComesFromTheBuild() {
        val built = BuildDate.read()
        assertTrue(built.time.epochSeconds > 1_796_083_200L, "a date later than 2026-12-01: ${built.time}")
        assertEquals(1_796_083_200L, BuildDate.parse(Properties().apply { setProperty("buildTimeEpochSeconds", "1796083200") }).time.epochSeconds)
    }

    @Test
    fun closingTheWindowStopsTheNetworkThreadsAndTheData() {
        val client = okhttp3.OkHttpClient()
        DesktopSession(folder, BuildDate(kotlin.time.Instant.fromEpochSeconds(1_796_083_200), "0.0.15"), okHttp = client).close()
        assertTrue(client.dispatcher.executorService.isShutdown, "no thread of the network is left")
        assertEquals(0, client.connectionPool.connectionCount())
    }
}

/** Another window of the app, for as long as nothing is written to it. */
object OtherWindow {
    @JvmStatic
    fun main(args: Array<String>) {
        DataUse(Paths.get(args[0])).use {
            println("open")
            System.`in`.read()
        }
    }
}
