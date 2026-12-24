package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.util.Properties

actual class DriverFactory(private val path: String) {
    actual fun createDriver(): SqlDriver =
        forgettingFailedBegin(JdbcSqliteDriver("jdbc:sqlite:$path", Properties(), QorvelDatabase.Schema))
}
