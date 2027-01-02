package io.github.zimbrel.qorvel.tv.vault

import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/**
 * Has a backup of the vault kept up to date while the app is [inFront]: nothing goes on without the app.
 *
 * @param keptAs the identifier of the device as long as it has a vault, null without one: no folder is then made for nothing.
 * @param keep never returns, and is started again each time that the identifier is another one: a device takes one as it joins a vault.
 */
internal class KeptBackup(
    private val inFront: Flow<Boolean>,
    private val keptAs: suspend () -> Flow<String?>,
    private val onFailed: (Exception) -> Unit,
    private val keep: suspend (deviceId: String) -> Unit,
) {
    /** Never returns. */
    suspend fun follow() = inFront.collectLatest { if (it) whileInFront() }

    private suspend fun whileInFront() {
        while (true) {
            try {
                keptAs().collectLatest { id -> if (id != null) keep(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailed(e)
                delay(RETRY)
            }
        }
    }

    private companion object {
        val RETRY = 5.minutes
    }
}
