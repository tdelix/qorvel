package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.signedJson
import io.github.zimbrel.qorvel.core.crypto.toCounters
import io.github.zimbrel.qorvel.core.crypto.toJson
import io.github.zimbrel.qorvel.core.db.QorvelDatabase

/** The entries whose content this device has, by their numbers. Every call is to run in a transaction of its caller. */
internal class JournalCounters(private val database: QorvelDatabase) {
    /** Those it read, its own that came back included. */
    private fun read(): Map<Identifier, SeenCounters> = database.entrySeenQueries.selectAllCounters().executeAsList()
        .groupBy({ Identifier(it.author) }, { it.counter }).mapValues { (_, counters) -> seenCountersOf(counters) }

    /** Those that a snapshot or a backup stood for. */
    fun covered(): Map<Identifier, SeenCounters> = database.countersCoveredQueries.selectAll().executeAsList()
        .associate { row -> Identifier(row.author) to checkNotNull(signedJson(row.seen.encodeToByteArray())?.toCounters()) }

    /** Both, as a keyring that revokes an author keeps them. */
    fun held(): Map<Identifier, SeenCounters> = read() + covered()

    /** All of them, those that [self], this device, wrote included. */
    fun known(self: Identifier): Map<Identifier, SeenCounters> = held() + writtenBy(self)

    /** Those of [self], this device, sent or not. */
    fun writtenBy(self: Identifier): Map<Identifier, SeenCounters> = when (val last = database.vaultQueries.selectOne().executeAsOne().last_counter) {
        0L -> emptyMap()
        else -> mapOf(self to SeenCounters(last))
    }

    /**
     * Notes that an entry of this device came back with the number [counter]. Its files may have gone back to before it wrote it, after a cut of the
     * current: the numbers it gives go on from there, for one given twice would have the others leave the second entry out.
     */
    fun noteOwn(counter: Long) {
        val vault = database.vaultQueries.selectOne().executeAsOneOrNull() ?: return
        if (counter > vault.last_counter) database.vaultQueries.updateLastCounter(counter)
    }

    /** Notes that this device has the content of the entries [counters]. */
    fun cover(counters: Map<Identifier, SeenCounters>) {
        val covered = covered()
        counters.forEach { (author, seen) ->
            val whole = covered[author]?.let { it + seen } ?: seen
            if (whole != covered[author]) database.countersCoveredQueries.replace(author.toByteArray(), whole.toJson().toString())
        }
    }
}

internal operator fun Map<Identifier, SeenCounters>.plus(other: Map<Identifier, SeenCounters>): Map<Identifier, SeenCounters> =
    (keys + other.keys).associateWith { author -> listOfNotNull(this[author], other[author]).reduce { one, more -> one + more } }

/** Whether nothing of [other] is missing here. */
internal infix fun Map<Identifier, SeenCounters>.covers(other: Map<Identifier, SeenCounters>): Boolean =
    other.all { (author, seen) -> seen.max == 0L || this[author]?.let { it + seen == it } == true }

internal operator fun SeenCounters.contains(counter: Long): Boolean = counter in 1..max && gaps.none { counter in it }

/** What is here and not in [other]; an author of whom nothing is left is not there. */
internal fun Map<Identifier, SeenCounters>.without(other: Map<Identifier, SeenCounters>): Map<Identifier, SeenCounters> =
    mapValues { (author, seen) -> other[author]?.let(seen::without) ?: seen }.filterValues { it.max > 0 }

private fun SeenCounters.without(other: SeenCounters): SeenCounters {
    val left = other.gaps + listOf(other.max + 1..Long.MAX_VALUE)
    return ofRuns(runs().flatMap { run -> left.map { maxOf(run.first, it.first)..minOf(run.last, it.last) } }.filterNot { it.isEmpty() })
}

/** The counters of either. */
internal operator fun SeenCounters.plus(other: SeenCounters): SeenCounters {
    val runs = mutableListOf<LongRange>()
    (runs() + other.runs()).sortedBy { it.first }.forEach { run ->
        val last = runs.lastOrNull()
        if (last != null && run.first <= last.last + 1) runs[runs.lastIndex] = last.first..maxOf(last.last, run.last) else runs += run
    }
    return ofRuns(runs)
}

private fun SeenCounters.runs(): List<LongRange> =
    (listOf(0L..0L) + gaps + listOf(max + 1..max + 1)).zipWithNext { before, next -> before.last + 1..<next.first }.filterNot { it.isEmpty() }

/** [runs] are in order and never touch. */
private fun ofRuns(runs: List<LongRange>) = SeenCounters(
    max = runs.lastOrNull()?.last ?: 0,
    gaps = (listOf(0L..0L) + runs).zipWithNext { before, next -> before.last + 1..<next.first }.filterNot { it.isEmpty() }.map { it.first..it.last },
)

/** [counters] are in order, each once. */
internal fun seenCountersOf(counters: List<Long>): SeenCounters = SeenCounters(
    max = counters.lastOrNull() ?: 0,
    gaps = (listOf(0L) + counters).zipWithNext { before, next -> before + 1..<next }.filterNot { it.isEmpty() }.map { it.first..it.last },
)
