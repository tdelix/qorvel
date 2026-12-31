package io.github.zimbrel.qorvel.core.net

import io.ktor.http.Url
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Told where each redirect of a request leads, before anything is asked there. Carried by the context: a download is several steps away from who knows.
 * The address may name an account: it is looked at, never kept nor logged.
 */
internal class RedirectWatch(val onRedirect: (to: Url) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RedirectWatch>
}

/** Runs [ask], stopped before a redirect leads it to an address that [isRefused]: false then. A failure of its own goes to the caller. */
internal suspend fun unlessLedTo(isRefused: (to: Url) -> Boolean, ask: suspend () -> Unit): Boolean {
    var isLed = false
    try {
        coroutineScope {
            withContext(RedirectWatch { to -> if (isRefused(to)) { isLed = true; this@coroutineScope.cancel() } }) { ask() }
        }
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        if (!isLed) throw e
        return false
    }
    return true
}
