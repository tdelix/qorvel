package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.desktop.KeyringException.Reason
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.Collections
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A key store in memory, that fails as real ones do. */
internal class FakeKeyring : Keyring {
    val held: MutableMap<String, ByteArray> = Collections.synchronizedMap(mutableMapOf())
    val threads: MutableSet<Thread> = Collections.synchronizedSet(mutableSetOf())
    var absent = false
    var locked = false
    var refuses = false
    var losesWrites = false
    var altersWrites = false
    var questions = 0

    override fun read(name: String, mayAsk: Boolean): ByteArray? {
        threads += Thread.currentThread()
        if (absent) throw KeyringException(Reason.ABSENT)
        if (locked) {
            if (!mayAsk) throw KeyringException(Reason.LOCKED)
            questions++
            if (refuses) throw KeyringException(Reason.REFUSED)
            locked = false
        }
        return held[name]?.copyOf()
    }

    override fun write(name: String, key: ByteArray) {
        if (absent) throw KeyringException(Reason.ABSENT)
        if (locked) throw KeyringException(Reason.LOCKED)
        if (!losesWrites) held[name] = key.copyOf().also { if (altersWrites) it[0] = (it[0] + 1).toByte() }
    }
}

/** No assertion here shows a key: they compare what was sealed, or say yes or no. */
class KeyringDeviceKeyTest {
    private val folder: Path = Files.createTempDirectory("keyring-test")
    private val keyFile = folder.resolve(KeyringDeviceKey.KEY_FILE)
    private val note = folder.resolve(KeyringDeviceKey.NOTE_FILE)
    private val keyring = FakeKeyring()
    private var later = Duration.ZERO
    private val clock = object : Clock {
        override fun now(): Instant = Clock.System.now() + later
    }

    @AfterTest
    fun stop() {
        folder.toFile().deleteRecursively()
    }

    private fun launch() = KeyringDeviceKey(folder, keyring, clock)

    private fun opens(cipher: VaultCipher?, sealed: ByteArray) = cipher != null && cipher.open(sealed).contentEquals(SECRET)

    /** A key made and moved to the key store, its file gone; gives what it sealed. */
    private fun keptInTheKeyring(): ByteArray {
        val sealed = launch().create().seal(SECRET)
        later += KeyringDeviceKey.SETTLED + 1.minutes
        assertTrue(opens(launch().existing(), sealed))
        assertFalse(Files.exists(keyFile))
        return sealed
    }

    private fun assertOutOfReach(reason: Reason) {
        val key = launch()
        assertEquals(reason, assertFailsWith<KeyringException> { key.existing() }.reason)
        assertEquals(KeyPlace.OUT_OF_REACH, key.place.value)
        assertFailsWith<IOException>("never a new key in its place") { key.create() }
        assertFalse(Files.exists(keyFile))
    }

    @Test
    fun aPcThatNeverHadAKeyHasNone() {
        assertNull(launch().existing())
        assertTrue(keyring.held.isEmpty())
    }

    @Test
    fun theKeyOfAFileGoesToTheKeyStoreAndItsFileOnlyAtALaterLaunch() {
        val sealed = FileDeviceKey(keyFile).create().seal(SECRET)
        val first = launch()
        assertNull(first.place.value)
        assertTrue(opens(first.existing(), sealed))
        assertEquals(KeyPlace.KEYRING, first.place.value)
        assertFalse(first.isInFile)
        assertEquals(1, keyring.held.size)
        assertTrue(Files.exists(keyFile), "a store may write to the disk after it answers")
        assertTrue(opens(launch().existing(), sealed))
        assertTrue(Files.exists(keyFile), "not yet")
        later = KeyringDeviceKey.SETTLED + 1.minutes
        repeat(2) { assertTrue(opens(launch().existing(), sealed)) }
        assertFalse(Files.exists(keyFile))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(note)))
    }

    @Test
    fun withoutAKeyStoreTheKeyStaysInItsFileAndGoesWhenThereIsOne() {
        keyring.absent = true
        val first = launch()
        val sealed = first.create().seal(SECRET)
        assertEquals(KeyPlace.FILE, first.place.value)
        assertTrue(first.isInFile)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(keyFile)))
        later = KeyringDeviceKey.SETTLED + 1.minutes
        assertTrue(opens(launch().existing(), sealed))
        assertFalse(Files.exists(note))
        keyring.absent = false
        assertTrue(opens(launch().existing(), sealed))
        assertEquals(1, keyring.held.size)
    }

    @Test
    fun aLockedKeyStoreIsNotOpenedOnlyToMoveAKey() {
        keyring.locked = true
        val key = launch()
        val sealed = key.create().seal(SECRET)
        assertTrue(opens(launch().existing(), sealed))
        assertEquals(KeyPlace.FILE, key.place.value)
        assertEquals(0, keyring.questions)
    }

    @Test
    fun aKeyStoreThatKeepsNothingOrSomethingElseLeavesTheFile() {
        val sealed = FileDeviceKey(keyFile).create().seal(SECRET)
        later = KeyringDeviceKey.SETTLED + 1.minutes
        for (fails in listOf<(Boolean) -> Unit>({ keyring.losesWrites = it }, { keyring.altersWrites = it })) {
            fails(true)
            repeat(2) {
                val key = launch()
                assertTrue(opens(key.existing(), sealed))
                assertEquals(KeyPlace.FILE, key.place.value)
                assertFalse(Files.exists(note))
            }
            fails(false)
        }
        assertTrue(Files.exists(keyFile))
    }

    @Test
    fun aMoveCutBeforeItsNoteIsMadeAgainWithoutASecondCopy() {
        val sealed = FileDeviceKey(keyFile).create().seal(SECRET)
        launch().existing()
        Files.delete(note)
        later = KeyringDeviceKey.SETTLED + 1.minutes
        assertTrue(opens(launch().existing(), sealed))
        assertTrue(Files.exists(note))
        assertEquals(1, keyring.held.size)
    }

    @Test
    fun aMoveCutBeforeTheFileWentKeepsTheFileWhenTheKeyStoreIsNotThereOrWasEmptiedSince() {
        val sealed = FileDeviceKey(keyFile).create().seal(SECRET)
        launch().existing()
        later = KeyringDeviceKey.SETTLED + 1.minutes
        keyring.absent = true
        assertTrue(opens(launch().existing(), sealed))
        assertTrue(Files.exists(keyFile))
        keyring.absent = false
        keyring.held.clear()
        Files.setLastModifiedTime(note, java.nio.file.attribute.FileTime.fromMillis(0))
        later = Duration.ZERO
        assertTrue(opens(launch().existing(), sealed))
        assertTrue(Files.exists(keyFile), "copied again: the wait starts over")
        assertEquals(1, keyring.held.size)
    }

    @Test
    fun aKeyStoreLockedAtTheNextLaunchIsAskedForAndGivesTheSameKey() {
        val sealed = keptInTheKeyring()
        keyring.locked = true
        assertTrue(opens(launch().existing(), sealed))
        assertEquals(1, keyring.questions)
    }

    @Test
    fun aKeyThatOnlyTheKeyStoreHasIsNeverReplacedWhateverItAnswers() {
        val sealed = keptInTheKeyring()
        keyring.absent = true
        assertOutOfReach(Reason.ABSENT)
        keyring.absent = false
        keyring.locked = true
        keyring.refuses = true
        assertOutOfReach(Reason.REFUSED)
        keyring.locked = false
        val kept = keyring.held.toMap()
        keyring.held.clear()
        assertOutOfReach(Reason.EMPTIED)
        keyring.held += kept.mapValues { ByteArray(it.value.size) }
        assertOutOfReach(Reason.ALTERED)
        keyring.held += kept
        assertTrue(opens(launch().existing(), sealed), "and it comes back with the store")
    }

    @Test
    fun aNoteThatIsNotOneIsAFailureOnceTheFileIsGoneAndIsWrittenAgainBefore() {
        val sealed = FileDeviceKey(keyFile).create().seal(SECRET)
        Files.writeString(note, "damaged")
        assertTrue(opens(launch().existing(), sealed))
        assertEquals(keyring.held.keys.single(), Files.readString(note))
        Files.delete(keyFile)
        Files.writeString(note, "")
        assertFailsWith<IOException> { launch().existing() }
    }

    @Test
    fun aFileThatIsNoKeyIsAFailureAndIsLeftAsItIs() {
        Files.write(keyFile, ByteArray(5))
        assertFailsWith<IOException> { launch().existing() }
        assertFailsWith<IOException> { launch().create() }
        assertEquals(5, Files.size(keyFile))
        assertTrue(keyring.held.isEmpty())
    }

    /** Both saw no key before either made one. */
    @Test
    fun twoThatSawNoKeyMakeOne() {
        val both = listOf(launch(), launch())
        both.forEach { assertNull(it.existing()) }
        val sealed = Collections.synchronizedList(mutableListOf<ByteArray>())
        both.map { thread { sealed += it.create().seal(SECRET) } }.forEach { it.join() }
        assertEquals(2, sealed.size)
        assertTrue(sealed.all { opens(launch().existing(), it) })
    }

    @Test
    fun ofSeveralLaunchesAtOnceOneMakesAKeyAndTheOthersReachNone() {
        val others = List(3) { AnotherLaunch(folder, "makes a key", 30.seconds) }
        try {
            val said = others.associateWith { it.said() }
            assertEquals(listOf("First", "Shown", "Shown"), said.values.map { it.toString() }.sorted())
            val name = others.single { said[it] == "First" }.said()
            assertEquals(KeyringDeviceKey.nameOf(Files.readAllBytes(keyFile)), name)
        } finally {
            others.forEach { it.kill() }
        }
    }

    @Test
    fun aSystemWithoutASessionBusIsAFailureAndNotAnEmptyKeyStore() {
        val other = child(KeyringWithoutABus::class.java) {
            environment()["DBUS_SESSION_BUS_ADDRESS"] = "unix:path=$folder/no-bus"
            environment()["XDG_RUNTIME_DIR"] = folder.toString()
        }
        val answers = other.inputStream.bufferedReader().readLines()
        assertEquals(0, other.waitFor())
        assertEquals(3, answers.size)
        assertTrue(answers.all { it == "ABSENT" || it == "FAILED" }, answers.toString())
    }

    @Test
    fun onlyLinuxHasAKeyStoreHereAndTheOthersKeepTheFile() {
        assertTrue(systemKeyring("Linux") is SecretServiceKeyring)
        assertEquals(listOf<Keyring>(NoKeyring, NoKeyring), listOf(systemKeyring("Windows 11"), systemKeyring("Mac OS X")))
    }

    @Test
    fun theNoticeIsDueOnce() {
        val file = folder.resolve("told")
        val first = KeyNotice(file)
        assertTrue(first.due)
        first.shown()
        assertTrue(first.due, "for as long as this window is open")
        assertFalse(KeyNotice(file).due)
    }

    @Test
    fun theSourcesOutliveTheMoveAndALaunchWhereTheKeyStoreStayedClosed() = runBlocking {
        withTimeout(60_000) {
            val build = BuildDate(Instant.fromEpochSeconds(1_796_083_200), "0.0.15")
            suspend fun <T> opened(keyring: Keyring, use: suspend (DesktopSession) -> T): T =
                (OnlyInstance.take(folder) as Launch.First).instance.use { instance -> DesktopSession(instance, build, keyring = keyring).use { use(it) } }
            val address = "http://list.example.invalid/a.m3u"
            val id = opened(NoKeyring) { it.data.sources.await().add("List", null, SourceSecrets.M3u(address)) }
            suspend fun read() = opened(keyring) { (it.data.sources.await().open(id)?.secrets as? SourceSecrets.M3u)?.listUrl }
            assertEquals(address, read())
            Files.setLastModifiedTime(note, java.nio.file.attribute.FileTime.fromMillis(0))
            assertEquals(address, read())
            assertFalse(Files.exists(keyFile))
            keyring.locked = true
            keyring.refuses = true
            repeat(3) {
                opened(keyring) { session ->
                    session.data.vault.await()
                    assertEquals(KeyPlace.OUT_OF_REACH, session.key.place.value)
                }
            }
            keyring.refuses = false
            assertEquals(address, read())
            assertFalse(Thread.currentThread() in keyring.threads, "never on the thread of the one who opens the data")
        }
    }

    /** Said at the first launch, then in the settings, while the key is in its file alone: neither is so once the key store has it. */
    @Test
    fun theNoticeOfTheKeyIsThereOnlyWhereTheKeyStoreIsOfNoUse() {
        fun said(keyring: Keyring): List<Boolean> = WindowOnScene({ NoEngine() }, keyring).use { window ->
            window.launch()
            runBlocking { withTimeout(60_000) { window.session.data.vault.await() } }
            window.moment()
            val atFirst = window.onUi { window.shows(NOTICE) }
            window.menu(5)
            window.waitFor("the settings") { window.shows("Clavier et souris") }
            listOf(atFirst, window.onUi { window.shows(NOTICE) })
        }
        keyring.locked = true
        assertEquals(listOf(true, true), said(keyring), "locked")
        assertTrue(keyring.held.isEmpty())
        keyring.locked = false
        assertEquals(listOf(false, false), said(keyring), "in the key store")
        assertEquals(1, keyring.held.size)
    }

    private fun child(main: Class<*>, vararg args: String, set: ProcessBuilder.() -> Unit = {}): Process =
        ProcessBuilder(listOf(Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"), main.name) + args)
            .redirectError(ProcessBuilder.Redirect.INHERIT).apply(set).start()

    private companion object {
        val SECRET = "secret".toByteArray()
        const val NOTICE = "gardée dans un fichier de votre compte"
    }
}

/** What the key store of the system answers to each call where no bus can be reached. */
object KeyringWithoutABus {
    @JvmStatic
    fun main(args: Array<String>) {
        val keyring = SecretServiceKeyring()
        val calls = listOf<() -> Unit>({ keyring.read("none", mayAsk = false) }, { keyring.read("none", mayAsk = true) }, { keyring.write("none", ByteArray(32)) })
        calls.forEach { call ->
            try {
                call()
                println("answered")
            } catch (e: KeyringException) {
                println(e.reason)
            }
        }
        System.exit(0)
    }
}
