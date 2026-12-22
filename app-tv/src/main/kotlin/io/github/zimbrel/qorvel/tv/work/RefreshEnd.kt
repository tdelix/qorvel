package io.github.zimbrel.qorvel.tv.work

import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.util.Log
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.logged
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
 * that [waitsByItself] planned its own next try: it is not for the task to try again.
 */
suspend fun endOf(waitsByItself: (Exception) -> Boolean = { false }, refresh: suspend () -> Unit): RefreshEnd = try {
    refresh()
    RefreshEnd.DONE
} catch (e: CancellationException) {
    throw e
} catch (_: NetException.Behind) {
    RefreshEnd.STOPPED
} catch (e: Exception) {
    Log.w(LOG_TAG, "not refreshed: ${e.logged()}")
    if (!waitsByItself(e) && e.mayPass()) RefreshEnd.TRY_AGAIN else RefreshEnd.DONE
}

/**
 * Not what the provider refuses, which asking again may get the account blocked for, nor what waits for the user: a damaged
 * database, a full storage, which would have the list downloaded each time for nothing.
 */
private fun Exception.mayPass(): Boolean = when (this) {
    is NetException.Transport, is NetException.ConnectTimeout, is NetException.ReadTimeout, is NetException.RequestTimeout -> true
    is NetException.HttpStatus -> code >= SERVER_ERROR
    else -> {
        val causes = generateSequence<Throwable>(this) { it.cause }
        causes.any { it is SQLiteException } && causes.none { it is SQLiteDatabaseCorruptException || it is SQLiteFullException }
    }
}

private const val SERVER_ERROR = 500

internal const val LOG_TAG = "QorvelWork"
