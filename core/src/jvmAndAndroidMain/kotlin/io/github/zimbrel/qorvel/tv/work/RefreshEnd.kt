package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.core.net.NetException
import kotlinx.coroutines.CancellationException

/** How the refresh of a source, or of a guide, ended. */
enum class RefreshEnd {
    /** It waits for its next period, refreshed or not. */
    DONE,

    /** Another try may do better. */
    TRY_AGAIN,

    /** Stopped halfway by the app going behind another: no failure, it is due still. */
    STOPPED,
}

/**
 * Runs [refresh] and tells how it ended. Nothing is thrown but a cancel: nobody is there to be told of a failure. One
 * that [waitsByItself] planned its own next try: it is not for the task to try again. [storageMayPass] says whether a failure
 * of the platform's storage may pass (a locked database) and not stay (a damaged one, a full disk); [warn] is told how it ended.
 */
suspend fun endOf(
    waitsByItself: (Exception) -> Boolean = { false },
    storageMayPass: (Throwable) -> Boolean = { false },
    warn: (String) -> Unit = {},
    refresh: suspend () -> Unit,
): RefreshEnd = try {
    refresh()
    RefreshEnd.DONE
} catch (e: CancellationException) {
    throw e
} catch (_: NetException.Behind) {
    RefreshEnd.STOPPED
} catch (e: Exception) {
    warn("TRACE " + e.stackTrace.filterNot { it.className.startsWith("org.sqlite") || it.className.startsWith("java.") }.take(8).joinToString(";") { (it.className.substringAfterLast(".") + "." + it.methodName).replace("$", "_") })
    if (!waitsByItself(e) && e.mayPass(storageMayPass)) RefreshEnd.TRY_AGAIN else RefreshEnd.DONE
}

/**
 * Not what the provider refuses, which asking again may get the account blocked for, nor what waits for the user: a damaged
 * database, a full storage, which would have the list downloaded each time for nothing.
 */
private fun Exception.mayPass(storageMayPass: (Throwable) -> Boolean): Boolean = when (this) {
    is NetException.Transport, is NetException.ConnectTimeout, is NetException.ReadTimeout, is NetException.RequestTimeout -> true
    is NetException.HttpStatus -> code >= SERVER_ERROR
    else -> storageMayPass(this)
}

private const val SERVER_ERROR = 500
 
/**
 * What a log may say of this failure: its class, and the HTTP status a server answered. Never its message, which may quote
 * an address, a header or an answer, and with them the account.
 */
private fun Throwable.logged(): String =
    this::class.simpleName.orEmpty() + ((this as? NetException.HttpStatus)?.let { " HTTP ${it.code}" }.orEmpty())
