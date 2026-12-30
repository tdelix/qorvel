package io.github.zimbrel.qorvel.tv.work

import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.util.Log

internal const val LOG_TAG = "QorvelWork"

/** Whether a failure of the Android database may pass (locked, busy), and not stay (damaged, full). */
internal fun androidStorageMayPass(failure: Throwable): Boolean {
    val causes = generateSequence(failure) { it.cause }
    return causes.any { it is SQLiteException } && causes.none { it is SQLiteDatabaseCorruptException || it is SQLiteFullException }
}

/** [endOf] with what Android knows: its database failures and its log. */
internal suspend fun androidEndOf(waitsByItself: (Exception) -> Boolean = { false }, refresh: suspend () -> Unit): RefreshEnd =
    endOf(waitsByItself, ::androidStorageMayPass, { Log.w(LOG_TAG, it) }, refresh)
