package io.github.zimbrel.qorvel.server.sync

import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class CreationCodeTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val random = SecureRandom()
    private val shape = Regex("^([a-hjkmnp-z2-9]{5}-){4}[a-hjkmnp-z2-9]{5}$")

    private fun <T> capturing(block: (LogbackLogger, ListAppender<ILoggingEvent>) -> T): T {
        val logger = LoggerFactory.getLogger("qorvel.setup.test.${System.nanoTime()}") as LogbackLogger
        val appender = ListAppender<ILoggingEvent>().apply {
            context = logger.loggerContext
            start()
        }
        logger.addAppender(appender)
        return block(logger, appender)
    }

    @Test
    fun aDrawnCodeHasTheShapeAndDiffers() {
        val a = CreationCode.draw(random)
        val b = CreationCode.draw(random)
        assertTrue(a, shape.matches(a))
        assertNotEquals(a, b)
    }

    private fun resolve(directory: java.nio.file.Path, log: LogbackLogger, configured: String? = null, file: java.nio.file.Path? = null) =
        SyncDatabase.open(directory).use { db ->
            CreationCode.resolve(configured, file, SyncStore(db.database), log, random, directory.resolve(CreationCode.FILE_NAME))
        }

    @Test
    fun withoutAConfiguredCodeOneIsDrawnWrittenToAFileOfTheOwnerAndNeverToTheLog() = capturing { log, appender ->
        val directory = tempDirectory()
        val hash = SyncDatabase.open(directory).use { db ->
            val store = SyncStore(db.database)
            val hash = CreationCode.resolve(null, null, store, log, random, directory.resolve(CreationCode.FILE_NAME))
            assertArrayEquals("the hash is what the database keeps", hash, store.setting("creation_code_hash"))
            hash
        }
        val file = directory.resolve(CreationCode.FILE_NAME)
        val code = Files.readString(file).trim()
        assertTrue(code, shape.matches(code))
        assertArrayEquals(sha256(code.toByteArray()), hash)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        assertEquals("no other file is left beside it", setOf(CreationCode.FILE_NAME), Files.list(directory).use { l -> l.map { it.fileName.toString() }.filter { !it.startsWith("qorvel.db") }.toList().toSet() })
        val lines = appender.list.map { it.formattedMessage }
        assertEquals(1, lines.size)
        assertTrue("the log says where: ${lines.single()}", file.toString() in lines.single())
        assertTrue("the log never holds the code", appender.list.none { code in it.formattedMessage || code in it.toString() })
    }

    @Test
    fun theNextStartKeepsTheCodeAndTheFileAndSaysNothing() = capturing { log, appender ->
        val directory = tempDirectory()
        val first = resolve(directory, log)
        val file = directory.resolve(CreationCode.FILE_NAME)
        val written = Files.readAllBytes(file)
        val again = resolve(directory, log)
        assertArrayEquals("the same code in force", first, again)
        assertArrayEquals("the file is not written again", written, Files.readAllBytes(file))
        assertEquals("said once, at the draw", 1, appender.list.size)
    }

    @Test
    fun aFileTheUserRemovedIsNotWrittenAgainAndTheCodeStaysInForceAndIsSaidGone() = capturing { log, appender ->
        val directory = tempDirectory()
        val first = resolve(directory, log)
        val file = directory.resolve(CreationCode.FILE_NAME)
        val code = Files.readString(file).trim()
        Files.delete(file)
        val again = resolve(directory, log)
        assertArrayEquals("the hash kept is still the one in force", first, again)
        assertTrue("no new code drawn behind the back of the user", !Files.exists(file))
        assertEquals(2, appender.list.size)
        assertTrue(file.toString() in appender.list.last().formattedMessage)
        assertTrue(appender.list.none { code in it.formattedMessage })
        // Another code is given by the configuration, which wins.
        assertArrayEquals(sha256("a-code-of-my-own".toByteArray()), resolve(directory, log, configured = "a-code-of-my-own"))
    }

    @Test
    fun aCodeInAFileWinsOverTheKeptOneIsTrimmedAndNeverLoggedNorKept() = capturing { log, appender ->
        val directory = tempDirectory()
        resolve(directory, log)
        appender.list.clear()
        val secret = tempDirectory().resolve("secret").also { Files.writeString(it, "  the-code-of-the-orchestrator\n") }
        assertArrayEquals(sha256("the-code-of-the-orchestrator".toByteArray()), resolve(directory, log, file = secret))
        assertTrue(appender.list.isEmpty())
        val configured = resolve(directory, log, configured = "the-env-code-wins", file = secret)
        assertArrayEquals("the variable comes before the file", sha256("the-env-code-wins".toByteArray()), configured)
    }

    @Test
    fun aFileThatIsMissingOrShortStopsTheStartWithoutEchoingIt() = capturing { log, appender ->
        val directory = tempDirectory()
        val missing = directory.resolve("nowhere")
        val short = tempDirectory().resolve("short").also { Files.writeString(it, "abc-def-9") }
        listOf(missing, short).forEach { file ->
            val failure = runCatching { resolve(tempDirectory(), log, file = file) }.exceptionOrNull()
            assertTrue("$failure", failure is IllegalArgumentException)
            assertTrue("abc-def-9" !in failure!!.message.orEmpty())
        }
        assertTrue(appender.list.isEmpty())
    }

    @Test
    fun aConfiguredCodeWinsIsNeverLoggedNorKept() = capturing { log, appender ->
        val directory = tempDirectory()
        SyncDatabase.open(directory).use { db ->
            val store = SyncStore(db.database)
            val hash = CreationCode.resolve("  my-own-creation-code  ", null, store, log, random, directory.resolve(CreationCode.FILE_NAME))
            assertArrayEquals(sha256("my-own-creation-code".toByteArray()), hash)
            assertTrue(appender.list.isEmpty())
            assertNull(store.setting("creation_code_hash"))
            assertTrue("no file either", !Files.exists(directory.resolve(CreationCode.FILE_NAME)))
        }
    }

    @Test
    fun aShortConfiguredCodeStopsTheStartWithoutEchoingIt() = capturing { log, appender ->
        val directory = tempDirectory()
        SyncDatabase.open(directory).use { db ->
            val failure = runCatching { CreationCode.resolve("abc-def-9", null, SyncStore(db.database), log, random, directory.resolve(CreationCode.FILE_NAME)) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertTrue("abc-def-9" !in failure!!.message.orEmpty())
            assertTrue(appender.list.isEmpty())
        }
    }

    private class FakeClock(var now: Long) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant(): Instant = Instant.ofEpochMilli(now)
    }

    @Test
    fun anAddressIsBlockedAfterTooManyFailuresUntilTheyLeaveTheWindow() {
        val clock = FakeClock(0)
        val limiter = FailureLimiter(3, 60_000, clock)
        repeat(2) { limiter.recordFailure("a") }
        assertNull(limiter.retryAfterSeconds("a"))
        clock.now = 10_000
        limiter.recordFailure("a")
        assertEquals(50L, limiter.retryAfterSeconds("a"))
        assertNull("another address is free", limiter.retryAfterSeconds("b"))
        clock.now = 60_001
        assertNull("the two oldest failures left the window", limiter.retryAfterSeconds("a"))
    }

    @Test
    fun comparisonIsOnTheWholeArrayAndOnlyEqualArraysMatch() {
        assertTrue(constantTimeEquals(byteArrayOf(1, 2, 3), byteArrayOf(1, 2, 3)))
        assertTrue(!constantTimeEquals(byteArrayOf(1, 2, 3), byteArrayOf(1, 2, 4)))
        assertTrue(!constantTimeEquals(byteArrayOf(1, 2, 3), byteArrayOf(1, 2)))
    }
}
