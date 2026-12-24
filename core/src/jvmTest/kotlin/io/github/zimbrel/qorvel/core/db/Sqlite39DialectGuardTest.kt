package io.github.zimbrel.qorvel.core.db

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** The .sq and .sqm files must stay within what the SQLite 3.9 of Android 7 runs. */
class Sqlite39DialectGuardTest {

    private fun resource(path: String): File {
        val url = javaClass.classLoader.getResource("sqlite39/$path") ?: fail("missing test resource sqlite39/$path")
        return File(url.toURI())
    }

    private fun violationsOf(path: String): List<Sqlite39DialectGuard.Violation> {
        val file = resource(path)
        return Sqlite39DialectGuard.check(file.name, file.readText())
    }

    private fun assertRejected(path: String, rule: Sqlite39DialectGuard.Rule, vararg lines: Int) {
        val found = violationsOf(path)
        val linesOfRule = found.filter { it.rule == rule }.map { it.line }
        assertEquals(lines.toList(), linesOfRule, "violations of $rule in $path, all found: $found")
    }

    @Test
    fun upsertIsRejectedWithAndWithoutTarget() =
        assertRejected("forbidden/upsert.sq", Sqlite39DialectGuard.Rule.UPSERT, 6, 10)

    @Test
    fun windowFunctionsAreRejectedInlineAndNamed() =
        assertRejected("forbidden/window.sq", Sqlite39DialectGuard.Rule.WINDOW_FUNCTION, 5, 8)

    @Test
    fun rowValueComparisonIsRejected() =
        assertRejected("forbidden/row-values.sq", Sqlite39DialectGuard.Rule.ROW_VALUE, 5)

    @Test
    fun rowValueInSubqueryIsRejected() =
        assertRejected("forbidden/row-values-in.sq", Sqlite39DialectGuard.Rule.ROW_VALUE, 6)

    @Test
    fun apostropheInCommentDoesNotHideTheNextStatement() =
        assertRejected("forbidden/comment-quote.sq", Sqlite39DialectGuard.Rule.UPSERT, 6)

    @Test
    fun doubleDashInLiteralDoesNotHideTheRestOfTheLine() =
        assertRejected("forbidden/comment-quote.sq", Sqlite39DialectGuard.Rule.JSON_FUNCTION, 9)

    @Test
    fun renameColumnIsRejectedWithAndWithoutKeyword() =
        assertRejected("forbidden/rename-column.sqm", Sqlite39DialectGuard.Rule.RENAME_COLUMN, 2, 3)

    @Test
    fun jsonFunctionsAreRejected() =
        assertRejected("forbidden/json.sq", Sqlite39DialectGuard.Rule.JSON_FUNCTION, 5, 8)

    @Test
    fun violationNamesFileLineAndRule() {
        val violation = violationsOf("forbidden/row-values.sq").single()
        assertEquals("row-values.sq:5: row value (SQLite 3.15)", violation.toString())
    }

    @Test
    fun validLookAlikesAreAccepted() {
        assertEquals(emptyList(), violationsOf("allowed.sq"))
        assertEquals(emptyList(), violationsOf("allowed-migration.sqm"))
    }

    @Test
    fun projectSchemaStaysWithinSqlite39() {
        val root = File(System.getProperty(SCHEMA_DIR_PROPERTY) ?: fail("system property $SCHEMA_DIR_PROPERTY not set"))
        val result = Sqlite39DialectGuard.checkTree(root)
        assertTrue(result.filesRead > 0, "no .sq or .sqm file found under $root")
        assertEquals(emptyList(), result.violations)
    }

    private companion object {
        const val SCHEMA_DIR_PROPERTY = "qorvel.sqldelight.dir"
    }
}
