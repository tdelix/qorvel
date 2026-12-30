package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.JdbcCursor

/** Keeps the text of every statement, so that a test explains what really runs. */
internal class RecordingDriver(private val driver: SqlDriver) : SqlDriver by driver {
    val statements = mutableListOf<String>()

    /** Called as each transaction opens, nested ones included. */
    var beforeTransaction: (() -> Unit)? = null

    /** Called with the text of each read, before it runs. */
    var beforeRead: ((String) -> Unit)? = null

    /** Called with the text of each write, before it runs. */
    var beforeExecute: ((String) -> Unit)? = null

    /** Called with the text of a read for each row it gives. */
    var onRow: ((String) -> Unit)? = null

    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        beforeTransaction?.invoke()
        return driver.newTransaction()
    }

    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        statements += sql
        beforeExecute?.invoke(sql)
        return driver.execute(identifier, sql, parameters, binders)
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        statements += sql
        beforeRead?.invoke(sql)
        val onRow = onRow ?: return driver.executeQuery(identifier, sql, mapper, parameters, binders)
        return driver.executeQuery(identifier, sql, { cursor -> mapper(CountedCursor(cursor) { onRow(sql) }) }, parameters, binders)
    }
}

private class CountedCursor(private val cursor: SqlCursor, private val onRow: () -> Unit) : SqlCursor by cursor {
    override fun next(): QueryResult<Boolean> = cursor.next().also { if (it.value) onRow() }
}

/** Every row of [sql], its columns as text. */
internal fun SqlDriver.rows(sql: String): List<List<String?>> = executeQuery(
    identifier = null,
    sql = sql,
    mapper = { cursor ->
        val columns = (cursor as JdbcCursor).resultSet.metaData.columnCount
        val rows = mutableListOf<List<String?>>()
        while (cursor.next().value) rows += (0 until columns).map { cursor.getString(it) }
        QueryResult.Value(rows)
    },
    parameters = 0,
).value

/** The steps SQLite takes for [sql], its parameters left unbound. */
internal fun SqlDriver.planOf(sql: String): List<String> = rows("EXPLAIN QUERY PLAN $sql").map { it[3].orEmpty() }

/**
 * A step of a plan that reads a table from end to end (older versions write `SCAN TABLE x`); not the
 * sources, the guides and the profiles, of which a user has a few, nor an index of words read by a row (1) or by its words (2 and more).
 */
internal val FULL_SCAN = Regex("""^SCAN (?!.* VIRTUAL TABLE INDEX [1-9])(?:TABLE )?(?!epg_source\b|profile\b|source\b|TABLE\b)\w+""")

/**
 * The two statements allowed to read the overlay whole, when a source is deleted: the source is inside the element, or
 * after the profile, so that no index serves them. These tables grow by the gestures of the user, never by an import.
 */
internal val OVERLAY_SCANS = setOf(
    "SELECT record_id, field FROM overlay_field WHERE instr(record_id || ' ' || field, ?) > 0",
    "SELECT DISTINCT record_id, element FROM overlay_set WHERE instr(record_id || ' ' || element, ?) > 0",
)
