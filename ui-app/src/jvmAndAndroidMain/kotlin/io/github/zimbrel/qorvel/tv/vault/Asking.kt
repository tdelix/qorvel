package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.vault.PairingUnderWayException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** What the storage gave, or null when it did not answer as it should. A defect of the app goes on its way, as does a code that has to wait for another one. */
suspend fun <T : Any> asking(act: suspend () -> T): T? = try {
    act()
} catch (_: CancellationException) {
    // A request that took too long is a failure like another.
    currentCoroutineContext().ensureActive()
    null
} catch (e: IllegalStateException) {
    throw e
} catch (e: PairingUnderWayException) {
    throw e
} catch (_: Exception) {
    null
}
