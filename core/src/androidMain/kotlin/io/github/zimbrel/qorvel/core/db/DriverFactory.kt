package io.github.zimbrel.qorvel.core.db

import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver

actual class DriverFactory(context: Context, private val name: String = DATABASE_NAME) {
    // The driver lives as long as the app: never hold an Activity.
    private val appContext: Context = context.applicationContext

    private val files by lazy { DatabaseFiles(appContext.getDatabasePath(name)) }

    /**
     * A damaged database fails with [SQLiteDatabaseCorruptException], here or at its first use, and stays as it
     * is: [setAside] is the user's choice. One where a damage was found since the last opening is read through
     * first, as it may open and fail later only.
     */
    actual fun createDriver(): SqlDriver {
        files.recover()
        val driver = AndroidSqliteDriver(QorvelDatabase.Schema, appContext, name, callback = Callback(files))
        if (files.isDamageNoted) {
            try {
                driver.checkIntegrity()
            } catch (e: Exception) {
                driver.close()
                throw e
            }
            files.clearDamage()
        }
        return OpenedBeforeTransactions(driver)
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

    private fun SqlDriver.checkIntegrity() {
        val answer = executeQuery(
            null,
            "PRAGMA integrity_check(1)",
            { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null) },
            0,
        ).value
        if (answer != "ok") throw SQLiteDatabaseCorruptException("integrity check failed")
    }

    private class Callback(private val files: DatabaseFiles) : AndroidSqliteDriver.Callback(QorvelDatabase.Schema) {
        /**
         * Reads go on while an import writes. Without it Android keeps a single connection, which a
         * transaction holds to its end.
         */
        override fun onConfigure(db: SupportSQLiteDatabase) {
            db.enableWriteAheadLogging()
        }

        /** Not the default, which deletes the file: whoever opens or reads the database gets the exception. */
        override fun onCorruption(db: SupportSQLiteDatabase) = files.noteDamage()
    }

    companion object {
        const val DATABASE_NAME = "qorvel.db"
    }
}
