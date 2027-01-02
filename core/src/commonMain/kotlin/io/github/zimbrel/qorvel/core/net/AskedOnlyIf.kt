package io.github.zimbrel.qorvel.core.net

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/** Carried by the context, as [RedirectWatch] is: a request is several steps away from who knows. */
private class Permission(val isGiven: () -> Boolean) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<Permission>
}

/**
 * Runs [ask], whose requests leave only if [isAllowed] says so then, each redirect included: they may have waited for their turn since it was asked before. One
 * that does not leave fails with [NetException.Withheld]. [isAllowed] is asked on any thread.
 */
suspend fun <T> askedOnlyIf(isAllowed: () -> Boolean, ask: suspend () -> T): T = withContext(Permission(isAllowed)) { ask() }

/** To be called as a request leaves, once it waits for nothing more. */
internal suspend fun ensureStillAllowed() {
    if (currentCoroutineContext()[Permission]?.isGiven?.invoke() == false) throw NetException.Withheld()
}
