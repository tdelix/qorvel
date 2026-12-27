package io.github.zimbrel.qorvel.core.db

import java.io.File

/**
 * Checks that every query on a per-profile user table filters on profile_id.
 *
 * A table is per-profile when the comment above its CREATE TABLE carries [MARKER]; a table with a profile_id
 * column but no marker is reported, so that a forgotten marker cannot silence the check. Reads through FROM,
 * JOIN or UPDATE need profile_id in a WHERE or ON condition; an INSERT names profile_id in its column list, or
 * has none (the whole row is bound). Migrations (.sqm) are read for tables only: they rightly span profiles.
 */
object ProfileScopeGuard {

    const val MARKER = "qorvel:profile-scoped"

    enum class Reason { UNFILTERED, UNMARKED_TABLE }

    data class Violation(val file: String, val line: Int, val label: String, val reason: Reason) {
        override fun toString() = when (reason) {
            Reason.UNFILTERED -> "$file:$line: $label does not filter on profile_id"
            Reason.UNMARKED_TABLE -> "$file:$line: $label has a profile_id column but no $MARKER marker"
        }
    }

    data class TreeResult(val filesRead: Int, val violations: List<Violation>)

    /** Checks every .sq and .sqm file under [root], labelled by their path relative to it. */
    fun checkTree(root: File): TreeResult {
        val files = root.walkTopDown()
            .filter { it.isFile && (it.extension == "sq" || it.extension == "sqm") }
            .sortedBy { it.path }
            .map { SqlFile(it.relativeTo(root).invariantSeparatorsPath, it.extension == "sqm", it.readText()) }
            .toList()
        val tables = files.flatMap { it.tables() }
        val scoped = tables.filter { it.marked }.map { it.name.lowercase() }.toSet()
        val unmarked = tables.filter { it.hasProfileId && !it.marked }
            .map { Violation(it.file, it.line, it.name, Reason.UNMARKED_TABLE) }
        val unfiltered = files.filterNot { it.isMigration }.flatMap { file ->
            file.queries().filter { it.touches(scoped) && !it.isScoped(scoped) }
                .map { Violation(file.name, it.line, it.label, Reason.UNFILTERED) }
        }
        return TreeResult(files.size, unmarked + unfiltered)
    }

    private class Table(val file: String, val line: Int, val name: String, val marked: Boolean, val hasProfileId: Boolean)

    private class Statement(val label: String, val line: Int, val code: String)

    private class SqlFile(val name: String, val isMigration: Boolean, private val raw: String) {
        private val code = Sqlite39DialectGuard.blankCommentsAndLiterals(raw)

        /** Statements with the offset where each starts, the separating semicolon excluded. */
        private val chunks: List<Pair<Int, String>> = buildList {
            var start = 0
            for (end in code.indices.filter { code[it] == ';' } + code.length) {
                add(start to code.substring(start, end))
                start = end + 1
            }
        }

        fun tables(): List<Table> = chunks.mapNotNull { (start, chunk) ->
            val create = CREATE_TABLE.find(chunk) ?: return@mapNotNull null
            Table(
                file = name,
                line = lineOf(start + create.range.first),
                name = create.groupValues[1],
                marked = MARKER in raw.substring(start, start + create.range.first),
                hasProfileId = PROFILE_ID.containsMatchIn(chunk),
            )
        }

        fun queries(): List<Statement> = chunks.mapNotNull { (start, chunk) ->
            val match = LABELLED.find(chunk) ?: return@mapNotNull null
            val body = match.groups[2]!!
            Statement(match.groupValues[1], lineOf(start + body.range.first), chunk.substring(body.range.first))
        }

        private fun lineOf(offset: Int): Int = 1 + (0 until offset).count { code[it] == '\n' }
    }

    private fun Statement.touches(scoped: Set<String>): Boolean =
        (readTables() + insertTargets().map { it.groupValues[1] }).any { it.lowercase() in scoped }

    private fun Statement.isScoped(scoped: Set<String>): Boolean {
        val insertsOk = insertTargets().filter { it.groupValues[1].lowercase() in scoped }
            .all { it.groups[2] == null || PROFILE_ID.containsMatchIn(it.groupValues[2]) }
        val readsScoped = readTables().any { it.lowercase() in scoped }
        return insertsOk && (!readsScoped || conditions().any { PROFILE_ID.containsMatchIn(it) })
    }

    private fun Statement.insertTargets() = INSERT_INTO.findAll(code).toList()

    /** Tables read or updated: after FROM (comma lists included), JOIN or UPDATE. */
    private fun Statement.readTables(): List<String> =
        FROM.findAll(code).flatMap { from ->
            val rest = code.substring(from.range.last + 1)
            val clause = rest.substring(0, CLAUSE_END.find(rest)?.range?.first ?: rest.length)
            clause.split(',').mapNotNull { IDENTIFIER.find(it)?.value }
        }.toList() + JOIN_OR_UPDATE.findAll(code).map { it.groupValues[1] }

    /** Text of every WHERE or ON condition, each up to the next clause. */
    private fun Statement.conditions(): List<String> =
        CONDITION.findAll(code).map { start ->
            val rest = code.substring(start.range.last + 1)
            rest.substring(0, CONDITION_END.find(rest)?.range?.first ?: rest.length)
        }.toList()

    private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val CREATE_TABLE = regex("""\bCREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?(\w+)""")
    private val LABELLED = regex("""^\s*([A-Za-z_]\w*)\s*:\s*((?:SELECT|INSERT|REPLACE|UPDATE|DELETE|WITH)\b[\s\S]*)""")
    private val PROFILE_ID = regex("""\bprofile_id\b""")
    private val INSERT_INTO = regex("""\bINTO\s+(\w+)\s*(?:\(([^)]*)\))?""")
    private val FROM = regex("""\bFROM\b""")
    private val JOIN_OR_UPDATE = regex("""\b(?:JOIN|UPDATE)\s+(\w+)""")
    private val IDENTIFIER = Regex("""[A-Za-z_]\w*""")
    private val CLAUSE_END =
        regex("""\b(?:WHERE|GROUP|ORDER|LIMIT|HAVING|JOIN|LEFT|INNER|CROSS|NATURAL|ON|UNION|INTERSECT|EXCEPT)\b|\)""")
    private val CONDITION = regex("""\b(?:WHERE|ON)\b""")
    private val CONDITION_END =
        regex("""\b(?:WHERE|ON|GROUP|ORDER|LIMIT|HAVING|JOIN|LEFT|INNER|CROSS|NATURAL|UNION|INTERSECT|EXCEPT|RETURNING)\b""")
}
