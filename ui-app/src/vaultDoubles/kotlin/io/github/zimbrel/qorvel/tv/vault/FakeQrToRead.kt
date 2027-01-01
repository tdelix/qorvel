package io.github.zimbrel.qorvel.tv.vault

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

/** A QR code that nobody reads but the test. It opens nothing. */
internal class FakeQrToRead(override val text: String = "QORVEL:FICTIVE") : QrToRead {
    override val isAnswered = MutableStateFlow(false)

    /** What comes over the local network. */
    val heard = CompletableDeferred<CodeOutcome>()

    /** Its time is over. */
    val end = CompletableDeferred<Unit>()

    /** What comes of each address that is typed. */
    var byAddress: suspend (origin: String) -> CodeOutcome = { CodeOutcome.Expired }
    val typed = mutableListOf<String>()

    /** What fails as nobody waits by it any more, null for nothing. */
    var failingOnceLeft: Exception? = null

    /** What runs now: never two at a time. */
    val running = mutableListOf<String>()
    var isClosed = false
        private set

    private suspend fun <T> alone(what: String, act: suspend () -> T): T {
        check(running.isEmpty()) { "$running goes on" }
        running += what
        try {
            return act()
        } catch (e: CancellationException) {
            throw failingOnceLeft ?: e
        } finally {
            running -= what
        }
    }

    override suspend fun listen(): CodeOutcome = alone("listen") { heard.await() }

    override suspend fun keep(): CodeOutcome = alone("keep") {
        end.await()
        CodeOutcome.Expired
    }

    override suspend fun meetAt(origin: String): CodeOutcome = alone("meet") {
        typed += origin
        byAddress(origin)
    }

    override fun close() {
        isClosed = true
    }

    /** Whether nothing is kept for it any more. */
    var isGivenUp = false
        private set

    override suspend fun giveUp() {
        close()
        isGivenUp = true
    }
}
