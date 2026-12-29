package io.github.zimbrel.qorvel.tv.player.mpv

import com.sun.jna.Native
import io.github.zimbrel.qorvel.desktop.DesktopEngines
import io.github.zimbrel.qorvel.tv.player.LocalStreams
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MpvLibraryTest {
    /** Whether the system of the tests has a libmpv or not: nothing but a library, or an exception to tell the user of. */
    @Test
    fun theLibraryIsFoundOrItsAbsenceSaidWithoutAFolder() {
        val found = runCatching { MpvLibrary.find() }
        val failure = found.exceptionOrNull() ?: return assertTrue(found.getOrThrow().mpv_client_api_version().toLong() >= MpvLibrary.OLDEST_API)
        assertTrue(failure is MpvMissingException, "$failure")
        assertFalse(failure.message!!.contains('/'), failure.message)
    }

    /** By what the system says of a file of this name that is no library, and of one that is not there. */
    @Test
    fun aLibraryThatDoesNotLoadIsNotOneThatLacks() {
        fun refusalOf(name: String) = assertFailsWith<UnsatisfiedLinkError> { Native.load(name, MpvLibrary::class.java) }.message!!
        val folder = Files.createTempDirectory("no-library")
        try {
            val broken = Files.write(folder.resolve("libmpv.so.2"), byteArrayOf(1, 2, 3))
            refusalOf(broken.toString()).let { assertTrue(MpvLibrary.isThere(it), it) }
            refusalOf("libmpv.so.99").let { assertFalse(MpvLibrary.isThere(it), it) }
        } finally {
            folder.toFile().deleteRecursively()
        }
        assertTrue(MpvLibrary.isThere("Unable to load library 'mpv':\nlibass.so.9: cannot open shared object file: No such file or directory"), "one that it needs")
        assertFalse(MpvLibrary.isThere("Unable to load library 'mpv':\nlibmpv.so: cannot open shared object file: No such file or directory\nNative library (linux-x86-64/libmpv.so) not found in resource path (/a:/b)"))
    }

    /** As where it cannot write its native part on the disk, in a process of its own, for JNA tries once. Whether there is a libmpv or not. */
    @Test
    fun whereJnaCannotLoadTheEngineIsMissingRatherThanTheAppFailing() {
        val notAFolder = Files.createTempFile("no-folder", null)
        try {
            val process = ProcessBuilder(
                Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "-Djna.tmpdir=$notAFolder", "-Djna.nosys=true",
                "-cp", System.getProperty("java.class.path"), WithoutJnaProgram::class.java.name,
            ).redirectErrorStream(true).start()
            val said = process.inputStream.bufferedReader().readText()
            assertEquals(0, process.waitFor(), said)
            assertEquals(listOf("closed", "no engine: libmpv cannot be called from here", "NoEngine"), said.lines().filter { it.isNotEmpty() })
        } finally {
            Files.delete(notAFolder)
        }
    }

    /** The real one, that of the C library of the system. */
    @Test
    fun theNumbersOfTheCLibraryAreWrittenWithADot() = CLibrary.writeNumbersInC()

    @Test
    fun nothingOfAStreamCanReachATerminalOrAFile() {
        val quiet = NativeMpvCore.QUIET + MpvPlaybackEngine.OPTIONS
        assertEquals("no", quiet["terminal"])
        assertEquals("all=no", quiet["msg-level"])
        assertEquals("no", quiet["config"])
        assertEquals("no", quiet["ytdl"])
        assertNull(quiet["log-file"])
    }

    /** mpv reads what an HLS list names as references: refused, no list opens at all. */
    @Test
    fun whatAListNamesMayBeOpened() = assertFalse("access-references" in NativeMpvCore.QUIET + MpvPlaybackEngine.OPTIONS)

    @Test
    fun theSegmentsOfAListAreAskedForOneAtATime() = assertTrue("http_multiple=0" in MpvPlaybackEngine.OPTIONS.getValue("demuxer-lavf-o").split(','))

    @Test
    fun theProxyOfTheEnvironmentIsNotForTheStreams() = assertEquals("none", MpvPlaybackEngine.OPTIONS["http-proxy"])

    @Test
    fun aLanguageIsNamedAsTheScreensCompareIt() {
        val named = mapOf(
            "fra" to "fr", "fre" to "fr", "FR" to "fr", "eng" to "en", "ger" to "de", "deu" to "de", "nld" to "nl", "dut" to "nl",
            "fr-BE" to "fr-BE", "fra_CA" to "fr-CA", "qaa" to "qaa", "und" to null, "" to null, " " to null,
        )
        assertEquals(named, named.mapValues { normalLanguage(it.key) })
        assertNull(normalLanguage(null))
    }
}

/** Asks for the engine of the app, and tells what comes of it. */
object WithoutJnaProgram {
    @JvmStatic
    fun main(args: Array<String>) {
        val streams = object : LocalStreams {
            override fun serve(item: PlaybackItem, received: AtomicLong, onFailure: (PlaybackState.Failed) -> Unit): String? = null
            override val givesParts: Boolean? = null
            override fun leave() = Unit
            override fun close() = println("closed")
        }
        println(DesktopEngines(::println).make(streams).javaClass.simpleName)
    }
}
