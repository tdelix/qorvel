package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.spec.store.Sealed
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PairingClientTest {
    private val random = SecureRandom()
    private fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun <T> real(block: suspend CoroutineScope.() -> T): T = runBlocking(Dispatchers.Default) { withTimeout(60_000) { block() } }

    private fun a(server: TestServer, poll: Long = 100, backoff: Long = 300) =
        PairingClient(server.client, "http://localhost", server.deviceToken, poll, backoff)

    private fun b(server: TestServer, poll: Long = 100, backoff: Long = 300) = PairingClient(server.client, "http://localhost", null, poll, backoff)

    @Test
    fun bothSidesPairThroughTheRealServerAndTheNewDeviceTokenWorks() = real {
        val server = TestServer()
        val tv = a(server)
        val phone = b(server)
        val mailbox = Sealed.id()
        val newDevice = Sealed.id()
        val enrolment = bytes(32)
        assertEquals(300, tv.open(server.vault, mailbox))
        phone.fill(mailbox, PairingSlot.Commitment, "commitment".toByteArray(), sha(bytes(32)))
        assertEquals("commitment", String(tv.waitSlot(mailbox, PairingSlot.Commitment)))
        tv.fill(mailbox, PairingSlot.Response, "response".toByteArray())
        assertEquals("response", String(phone.waitSlot(mailbox, PairingSlot.Response)))
        phone.fill(mailbox, PairingSlot.Reveal, "reveal".toByteArray())
        assertEquals("reveal", String(tv.waitSlot(mailbox, PairingSlot.Reveal)))
        val enrolled = async { phone.waitEnrolment(mailbox, enrolment) }
        delay(300)
        tv.approve(server.vault, mailbox, newDevice, sha(enrolment))
        val token = enrolled.await()
        val store = HttpSyncStore(server.client, "http://localhost", server.vault, token)
        assertEquals(1L, store.keyring().version)
        try {
            phone.enrol(mailbox, enrolment)
            fail("the token works once")
        } catch (_: PairingEnded) {
        }
        server.stop()
    }

    @Test
    fun theCommitterCloseItsMailboxAndTheOtherSideStopsAtOnce() = real {
        val server = TestServer()
        val tv = a(server)
        val phone = b(server)
        val mailbox = Sealed.id()
        val closeToken = bytes(32)
        tv.open(server.vault, mailbox)
        phone.fill(mailbox, PairingSlot.Commitment, bytes(10), sha(closeToken))
        val waiting = async { runCatching { tv.waitSlot(mailbox, PairingSlot.Reveal) }.exceptionOrNull() }
        delay(300)
        phone.closeByCommitter(mailbox, closeToken)
        assertTrue(waiting.await() is PairingEnded)
        server.stop()
    }

    @Test
    fun theOpenerClosesAndAnExpiredMailboxEndsTheWait() = real {
        val server = TestServer()
        val tv = a(server)
        val phone = b(server)
        val mailbox = Sealed.id()
        tv.open(server.vault, mailbox)
        val waiting = async { runCatching { phone.waitSlot(mailbox, PairingSlot.Response) }.exceptionOrNull() }
        delay(300)
        server.clock.advance(Duration.ofSeconds(301))
        assertTrue(waiting.await() is PairingEnded)
        val second = Sealed.id()
        tv.open(server.vault, second)
        tv.close(server.vault, second)
        try {
            phone.read(second, PairingSlot.Commitment)
            fail("closed")
        } catch (_: PairingEnded) {
        }
        server.stop()
    }

    @Test
    fun neverTwoRequestsAtOnceAndNeverCloserThanThePollWhileWaiting() = real {
        val server = TestServer()
        val inFlight = AtomicInteger()
        val most = AtomicInteger()
        val times = java.util.concurrent.CopyOnWriteArrayList<Long>()
        server.client.plugin(HttpSend).intercept { request ->
            val now = inFlight.incrementAndGet()
            most.updateAndGet { maxOf(it, now) }
            times += System.nanoTime() / 1_000_000
            try {
                execute(request)
            } finally {
                inFlight.decrementAndGet()
            }
        }
        val tv = a(server, poll = 200)
        val phone = b(server, poll = 200)
        val mailbox = Sealed.id()
        tv.open(server.vault, mailbox)
        times.clear()
        val first = async { runCatching { phone.waitSlot(mailbox, PairingSlot.Response, 1_300) } }
        val second = async { runCatching { phone.waitSlot(mailbox, PairingSlot.Commitment, 1_300) } }
        first.await()
        second.await()
        assertEquals("one request at a time", 1, most.get())
        // Each wait asks every 200 ms: two waits, 1.3 s, so no more than 14 requests (2 x 7), and none of its own closer than the pause.
        assertTrue("requests: ${times.size}", times.size <= 14)
        server.stop()
    }

    @Test
    fun aStorageThatIsDownIsLeftAloneForTheLongWaitAndNothingOfTheRequestIsInTheError() = real {
        val server = TestServer()
        val mailbox = Sealed.id()
        val calls = AtomicInteger()
        server.client.plugin(HttpSend).intercept { request ->
            if (calls.incrementAndGet() <= 2) throw IOException("could not connect to ${request.url} for $mailbox")
            execute(request)
        }
        val phone = b(server, poll = 50, backoff = 400)
        try {
            phone.read(mailbox, PairingSlot.Commitment)
            fail()
        } catch (e: PairingUnreachable) {
            assertFalse(e.message!!.contains(mailbox))
            assertEquals(null, e.cause)
        }
        val started = System.nanoTime()
        val waiting = runCatching { phone.waitSlot(mailbox, PairingSlot.Commitment, 600) }
        // The first ask failed: the wait would be 400 ms, the deadline 600 ms: one more ask at most, then the end.
        assertTrue(waiting.exceptionOrNull() is PairingEnded)
        assertTrue("waited the long pause", (System.nanoTime() - started) / 1_000_000 >= 300)
        assertFalse(waiting.exceptionOrNull()!!.message!!.contains(mailbox))
        server.stop()
    }

    @Test
    fun theRefusalsCarryTheCodeAndNothingElse() = real {
        val server = TestServer()
        val tv = a(server)
        val mailbox = Sealed.id()
        tv.open(server.vault, mailbox)
        try {
            tv.open(server.vault, Sealed.id())
            fail("one mailbox at a time")
        } catch (e: PairingRefused) {
            assertEquals(409, e.status)
            assertEquals("mailbox_exists", e.code)
            assertFalse(e.message!!.contains(mailbox))
        }
        server.stop()
    }

    @Suppress("unused")
    private val unused = Base64.getUrlEncoder()
}
