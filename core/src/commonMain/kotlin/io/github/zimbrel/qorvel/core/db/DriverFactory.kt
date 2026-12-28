package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.SqlDriver

/**
 * Opens the platform SQLite driver on the database file, creating or migrating the schema to
 * [QorvelDatabase.Schema]'s version. Android uses the system SQLite; the JVM uses sqlite-jdbc.
 */
expect class DriverFactory {
    fun createDriver(): SqlDriver
}
