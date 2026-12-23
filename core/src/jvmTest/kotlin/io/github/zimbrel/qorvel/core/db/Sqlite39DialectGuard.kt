package io.github.zimbrel.qorvel.core.db

import java.io.File

/**
 * Rejects SQL constructs the SQLite 3.9 of Android 7 does not run.
 *
 * SQLDelight compiles against the 3.18 dialect at best and the JVM driver of the tests embeds a recent SQLite:
 * neither catches them. The guard reads the sources as text, comments and literals blanked out first.
 */
object Sqlite39DialectGuard {

    enum class Rule(val label: String, val since: String, private val find: (String) -> Sequence<Int>) {
        UPSERT("upsert", "3.24", regex("""\bON\s+CONFLICT\s*(?:\([^)]*\)[^;]*?)?\bDO\s+(?:UPDATE|NOTHING)\b""")),
        WINDOW_FUNCTION("window function", "3.25", regex("""\bOVER\b\s*(?:\(|[A-Za-z_])""")),
        ROW_VALUE("row value", "3.15", ::rowValueOffsets),
        RENAME_COLUMN("rename column", "3.25", regex("""\bALTER\s+TABLE\s+(?:"[^"]*"|`[^`]*`|\S+)\s+RENAME\s+(?!TO\b)""")),
        JSON_FUNCTION("JSON function", "JSON1, absent", regex("""\bjsonb?(?:_\w+)?\s*\(""")),
        ;

        internal fun offsetsIn(code: String): Sequence<Int> = find(code)
    }

    data class Violation(val file: String, val line: Int, val rule: Rule) {
        override fun toString() = "$file:$line: ${rule.label} (SQLite ${rule.since})"
    }

    data class TreeResult(val filesRead: Int, val violations: List<Violation>)

    /** Violations of [sql], one per rule and line; [name] only labels them. */
    fun check(name: String, sql: String): List<Violation> {
        val code = blankCommentsAndLiterals(sql)
        return Rule.entries.flatMap { rule ->
            rule.offsetsIn(code).map { offset -> lineOf(code, offset) }.distinct()
                .map { line -> Violation(name, line, rule) }
        }.sortedWith(compareBy({ it.line }, { it.rule }))
    }

    /** Checks every .sq and .sqm file under [root], labelled by their path relative to it. */
    fun checkTree(root: File): TreeResult {
        val files = root.walkTopDown()
            .filter { it.isFile && (it.extension == "sq" || it.extension == "sqm") }
            .sortedBy { it.path }
            .toList()
        val violations = files.flatMap { check(it.relativeTo(root).invariantSeparatorsPath, it.readText()) }
        return TreeResult(files.size, violations)
    }

    private fun regex(pattern: String): (String) -> Sequence<Int> {
        val compiled = Regex(pattern, RegexOption.IGNORE_CASE)
        return { code -> compiled.findAll(code).map { it.range.first } }
    }

    private fun lineOf(code: String, offset: Int): Int = 1 + (0 until offset).count { code[it] == '\n' }

    /**
     * Replaces comments and string literals by spaces in a single pass, keeping line breaks so that line
     * numbers hold: two passes would let an apostrophe in a comment open a literal, or `'a--b'` end a line.
     * Quoted identifiers are kept as they are, only skipped over.
     */
    internal fun blankCommentsAndLiterals(sql: String): String {
        val out = StringBuilder(sql.length)
        var i = 0
        fun blankUntil(end: Int) {
            for (k in i until end) out.append(if (sql[k] == '\n') '\n' else ' ')
            i = end
        }
        while (i < sql.length) {
            when {
                sql.startsWith("--", i) -> blankUntil(sql.indexOf('\n', i).let { if (it < 0) sql.length else it })
                sql.startsWith("/*", i) -> blankUntil(sql.indexOf("*/", i + 2).let { if (it < 0) sql.length else it + 2 })
                sql[i] == '\'' -> blankUntil(endOfQuoted(sql, i, '\''))
                sql[i] == '"' || sql[i] == '`' -> endOfQuoted(sql, i, sql[i]).let { end ->
                    out.append(sql, i, end)
                    i = end
                }
                else -> out.append(sql[i++])
            }
        }
        return out.toString()
    }

    /** Index just past the quote closing the one at [start]; a doubled quote is an escaped one. */
    private fun endOfQuoted(sql: String, start: Int, quote: Char): Int {
        var i = start + 1
        while (i < sql.length) {
            if (sql[i] == quote) {
                if (i + 1 < sql.length && sql[i + 1] == quote) i += 2 else return i + 1
            } else {
                i++
            }
        }
        return sql.length
    }

    // Words after which a parenthesis opens an expression, not a function call, a column list or VALUES.
    private val expressionKeywords = setOf("WHERE", "AND", "OR", "NOT", "ON", "WHEN", "THEN", "ELSE", "HAVING", "SET", "CASE")
    private val comparisonAfter = Regex("""^\s*(?:==?|!=|<>|<=?|>=?|IS\b|NOT\s+IN\b|IN\b|BETWEEN\b)""", RegexOption.IGNORE_CASE)
    private val comparisonBefore = Regex("""(?:==?|!=|<>|<=?|>=?|\bIS|\bIS\s+NOT)\s*$""", RegexOption.IGNORE_CASE)
    private val trailingWord = Regex("""([A-Za-z_]\w*)\s*$""")
    private val subquery = Regex("""^\s*(?:SELECT|WITH)\b""", RegexOption.IGNORE_CASE)

    /**
     * Offsets of parenthesised lists of two or more values used in a comparison: `(a, b) = …`, `(a, b) IN …`,
     * or `… = (x, y)`. A parenthesis glued to a name is a function call (`coalesce(a, b)`), and a list on the
     * right of IN (`x IN (1, 2)`) is a plain list: neither counts.
     */
    private fun rowValueOffsets(code: String): Sequence<Int> = sequence {
        for (open in code.indices) {
            if (code[open] != '(') continue
            val close = matchingParenthesis(code, open) ?: continue
            val inner = code.substring(open + 1, close)
            if (!hasTopLevelComma(inner)) continue
            val before = code.substring(0, open)
            val previousWord = trailingWord.find(before)?.groupValues?.get(1)
            if (previousWord != null && previousWord.uppercase() !in expressionKeywords) continue
            val comparedOnLeft = comparisonAfter.containsMatchIn(code.substring(close + 1))
            val comparedOnRight = comparisonBefore.containsMatchIn(before) && !subquery.containsMatchIn(inner)
            if (comparedOnLeft || comparedOnRight) yield(open)
        }
    }

    private fun matchingParenthesis(code: String, open: Int): Int? {
        var depth = 0
        for (i in open until code.length) {
            when (code[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return i
            }
        }
        return null
    }

    private fun hasTopLevelComma(inner: String): Boolean {
        var depth = 0
        for (char in inner) {
            when (char) {
                '(' -> depth++
                ')' -> depth--
                ',' -> if (depth == 0) return true
            }
        }
        return false
    }
}
