package io.github.zimbrel.qorvel.core.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteReadOnlyDatabaseException
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import java.io.File

/** @param warn what is told of a damage that could not be noted: no name, nothing of the data. */
actual class DriverFactory(
    context: Context,
    private val name: String = DATABASE_NAME,
    private val warn: (String) -> Unit = { Log.w(LOG_TAG, it) },
) {
    // The driver lives as long as the app: never hold an Activity.
    private val appContext: Context = context.applicationContext

    private val files by lazy { DatabaseFiles(appContext.getDatabasePath(name)) }

    /**
     * A damaged database fails with [SQLiteDatabaseCorruptException], here or at its first use, and stays as it
     * is: [setAside] is the user's choice. One where a damage was found since the last opening is read through
     * first, before anything migrates it, as it may open and fail later only.
     */
    actual fun createDriver(): SqlDriver {
        files.recover()
        if (files.isDamageNoted) {
            checkIntegrity()
            files.clearDamage()
        }
        return OpenedBeforeTransactions(AndroidSqliteDriver(QorvelDatabase.Schema, appContext, name, callback = Callback(files, warn)))
    }

    /**
     * Keeps the files of the database apart, in place of those kept before, so that the next opening makes an
     * empty one. No driver may have it open. Fails with [SetAsideException], the database still in place.
     */
    fun setAside() = files.setAside()

    /** The copy that [setAside] keeps, null without one. It blocks on the storage, as [deleteCopy] does. */
    fun copy(): SetAsideCopy? = files.copy()

    /** Deletes it for good; false when it could not be. */
    fun deleteCopy(): Boolean = files.deleteCopy()

    /**
     * For reading alone: nothing is written in a damaged file, and nothing is made of one that is gone. A transaction cut short alone asks for
     * more: its journal is to be rolled back before anything can be read, and nothing else is written. One that cannot be read for another
     * reason fails with that one: a full storage is no damage.
     */
    private fun checkIntegrity() {
        val path = appContext.getDatabasePath(name)
        if (!path.exists()) return
        try {
            checkIntegrity(path, SQLiteDatabase.OPEN_READONLY)
        } catch (_: SQLiteReadOnlyDatabaseException) {
            // Without the collators, whose table Android would write.
            checkIntegrity(path, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        }
    }

    private fun checkIntegrity(path: File, flags: Int) {
        // Not the default handler, which deletes the file.
        SQLiteDatabase.openDatabase(path.path, null, flags) { }.use { db ->
            val answer = db.rawQuery("PRAGMA integrity_check(1)", null).use { if (it.moveToFirst()) it.getString(0) else null }
            if (answer != "ok") throw SQLiteDatabaseCorruptException("integrity check failed")
        }
    }

    private class Callback(private val files: DatabaseFiles, private val warn: (String) -> Unit) : AndroidSqliteDriver.Callback(QorvelDatabase.Schema) {
        /**
         * Reads go on while an import writes. Without it Android keeps a single connection, which a
         * transaction holds to its end.
         */
        override fun onConfigure(db: SupportSQLiteDatabase) {
            db.enableWriteAheadLogging()
        }

        /** Not the default, which deletes the file: whoever opens or reads the database gets the exception. */
        override fun onCorruption(db: SupportSQLiteDatabase) {
            if (!files.noteDamage()) warn("a damage of the database could not be noted")
        }
    }

    companion object {
        const val DATABASE_NAME = "qorvel.db"
        private const val LOG_TAG = "QorvelDatabase"
    }
}
