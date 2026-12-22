package io.github.zimbrel.qorvel.server.sync

import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.slf4j.LoggerFactory
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class CreationCodeTest {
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

    @Test
    fun withoutAConfiguredCodeOneIsDrawnLoggedOnceAndOnlyItsHashIsKept() = capturing { log, appender ->
        val directory = tempDirectory()
        val first = SyncDatabase.open(directory).use { db ->
            val store = SyncStore(db.database)
            val hash = CreationCode.resolve(null, store, log, random)
            val lines = appender.list.map { it.formattedMessage }
            assertEquals(1, lines.size)
            val code = lines.single().substringAfterLast(": ")
            assertTrue(code, shape.matches(code))
            assertArrayEquals(sha256(code.toByteArray()), hash)
            assertArrayEquals("the hash is what is kept", hash, store.setting("creation_code_hash"))
            hash
        }
        SyncDatabase.open(directory).use { db ->
            val again = CreationCode.resolve(null, SyncStore(db.database), log, random)
            assertArrayEquals("the same code in force at the next start", first, again)
        }
        assertEquals("the code is written once, not at the next start", 1, appender.list.size)
    }

    @Test
    fun aConfiguredCodeWinsIsNeverLoggedNorKept() = capturing { log, appender ->
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database)
            val hash = CreationCode.resolve("  my-own-creation-code  ", store, log, random)
            assertArrayEquals(sha256("my-own-creation-code".toByteArray()), hash)
            assertTrue(appender.list.isEmpty())
            assertNull(store.setting("creation_code_hash"))
        }
    }

    @Test
    fun aShortConfiguredCodeStopsTheStartWithoutEchoingIt() = capturing { log, appender ->
        SyncDatabase.open(tempDirectory()).use { db ->
            val failure = runCatching { CreationCode.resolve("abc-def-9", SyncStore(db.database), log, random) }.exceptionOrNull()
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
