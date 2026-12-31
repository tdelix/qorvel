package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.StoredGuideChannel
import io.github.zimbrel.qorvel.core.epg.StoredProgramme
import io.github.zimbrel.qorvel.core.epg.StoredProgramme.Companion.LONGEST_WITHOUT_END
import io.github.zimbrel.qorvel.core.epg.StoredText
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.refresh.GuideImporter
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import io.github.zimbrel.qorvel.core.text.searchable
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * An import of guide [guideId], opened at the address [addressCipher] stands for, with its [offsetMinutes]. What it writes belongs to
 * [contentId], which is no guide, until [GuideContentStore.swap].
 */
internal class GuideImport(val guideId: String, val addressCipher: ByteArray, val offsetMinutes: Int) {
    val contentId: String = newRecordId()
}

/** A programme and the `epg_channel.id` it belongs to. */
internal class StagedProgramme(val channelId: Long, val programme: StoredProgramme)

/**
 * Writes the content of the guides (tables `epg_channel`, `programme`, `programme_text`), and the titles that a search reads (`programme_fts`).
 *
 * An import writes beside the previous content, in the same tables, under an owner of its own: no read of a
 * guide sees it. [swap] then exchanges the owners of the channels; no programme moves. Batches and deletions are
 * transactions of [STEP] programmes at most, so that another write never waits for a whole guide.
 *
 * Each batch checks that the guide still exists at the same address, in its own transaction.
 */
class GuideContentStore(private val database: QorvelDatabase, private val ioContext: CoroutineContext) {
    private val guides = database.epgSourceQueries
    private val channels = database.epgChannelQueries
    private val programmes = database.programmeQueries
    private val titles = database.programmeFtsQueries
    private val settings = database.deviceSettingQueries
    private val ends = GuideEnds(database)

    /** Returns the channels written, those [staged] already has left out; null when the guide changed. */
    internal suspend fun stageChannels(staged: GuideImport, batch: List<StoredGuideChannel>): Int? = ifUnchanged(staged) {
        batch.sumOf { channels.insert(staged.contentId, it.xmltvId, it.displayNames).value }.toInt()
    }

    /** The `epg_channel.id` of the channels of [staged], by `xmltv_id`. */
    internal suspend fun channelIds(staged: GuideImport): Map<String, Long> = withContext(ioContext) {
        channels.selectIds(staged.contentId).executeAsList().associate { it.xmltv_id to it.id }
    }

    /** Returns the programmes written, those given twice left out; null when the guide changed. */
    internal suspend fun stageProgrammes(staged: GuideImport, batch: List<StagedProgramme>): Int? = ifUnchanged(staged) {
        // Given here rather than by SQLite: an ignored row would leave last_insert_rowid() on another programme.
        val last = programmes.selectLastId().executeAsOne().max ?: 0L
        val given = batch.mapIndexed { index, it -> NewRow(last + 1 + index, it.channelId, it.programme) }
        val inserted = insert(given)
        val isIn: (Long) -> Boolean = if (inserted == given.size) {
            { true }
        } else {
            programmes.selectIdsAfter(last).executeAsList().toSet()::contains
        }
        insertTexts(given.filter { isIn(it.id) })
        titles.insertLines(last, given.joinToString("") { row -> (if (isIn(row.id)) row.programme.words() else "") + "\n" })
        inserted
    }

    /** A programme about to be written under [id]. */
    private class NewRow(val id: Long, val channelId: Long, val programme: StoredProgramme)

    /** Returns the number of [rows] that are in. */
    private fun insert(rows: List<NewRow>): Int = rows.chunked(AT_ONCE).sumOf { some ->
        if (some.size == AT_ONCE) insertFive(some) else some.sumOf { insertOne(it) }
    }.toInt()

    private fun insertOne(row: NewRow): Long =
        with(row.programme) { programmes.insert(row.id, row.channelId, start, stop, categories, ratings).value }

    private fun insertFive(rows: List<NewRow>): Long {
        val (a, b, c, d, e) = rows
        return programmes.insertFive(
            a.id, a.channelId, a.programme.start, a.programme.stop, a.programme.categories, a.programme.ratings,
            b.id, b.channelId, b.programme.start, b.programme.stop, b.programme.categories, b.programme.ratings,
            c.id, c.channelId, c.programme.start, c.programme.stop, c.programme.categories, c.programme.ratings,
            d.id, d.channelId, d.programme.start, d.programme.stop, d.programme.categories, d.programme.ratings,
            e.id, e.channelId, e.programme.start, e.programme.stop, e.programme.categories, e.programme.ratings,
        ).value
    }

    private fun insertTexts(rows: List<NewRow>) {
        rows.flatMap { row -> row.programme.texts.map { row.id to it } }.chunked(AT_ONCE).forEach { some ->
            if (some.size == AT_ONCE) {
                insertFiveTexts(some)
            } else {
                some.forEach { (id, text) -> programmes.insertText(id, text.lang, text.title, text.subTitle, text.description) }
            }
        }
    }

    private fun insertFiveTexts(texts: List<Pair<Long, StoredText>>) {
        val (a, b, c, d, e) = texts
        programmes.insertFiveTexts(
            a.first, a.second.lang, a.second.title, a.second.subTitle, a.second.description,
            b.first, b.second.lang, b.second.title, b.second.subTitle, b.second.description,
            c.first, c.second.lang, c.second.title, c.second.subTitle, c.second.description,
            d.first, d.second.lang, d.second.title, d.second.subTitle, d.second.description,
            e.first, e.second.lang, e.second.title, e.second.subTitle, e.second.description,
        )
    }

    private fun StoredProgramme.words(): String = words(texts.mapNotNull { it.title })

    /** What finds a programme by its [given] titles, on one line; empty when nothing does. */
    private fun words(given: List<String>): String =
        given.map { it.searchable() }.filter { it.isNotEmpty() }.distinct().joinToString(" ")

    /** In a transaction: the programme [id] is found by its [given] titles from now on. */
    private fun index(id: Long, given: List<String>) {
        val words = words(given)
        if (words.isNotEmpty()) titles.insert(id, words)
    }

    /**
     * Indexes the titles that a former version of the app left in no index; nothing once all are. One step per transaction, each kept: a run that is
     * stopped goes on where it was. Never while an import runs.
     */
    internal suspend fun indexFormerTitles() {
        do {
            val isOver = withContext(ioContext) {
                database.transactionWithResult {
                    val done = settings.selectByKey(INDEXED_UNTIL).executeAsOneOrNull() ?: return@transactionWithResult true
                    val after = done.value_.toLongOrNull() ?: 0L
                    val until = titles.selectStepEnd(after, STEP).executeAsOne().max
                    if (until == null) {
                        settings.deleteByKey(INDEXED_UNTIL)
                    } else {
                        titles.selectMissing(after, until).executeAsList().groupBy({ it.id }, { it.title }).forEach { (id, given) -> index(id, given) }
                        settings.replace(INDEXED_UNTIL, until.toString(), done.updated_at)
                    }
                    until == null
                }
            }
        } while (!isOver)
    }

    /**
     * In a transaction: the channels of [staged] become those of the guide, the previous ones nobody's, for
     * [purgeOrphans], and the guide is dated [at], with the [validators] of this content. False, and nothing written, when
     * the guide changed.
     */
    internal fun swap(staged: GuideImport, at: Instant, validators: Validators): Boolean {
        val guide = guides.selectById(staged.guideId).executeAsOneOrNull()
        if (guide == null || !guide.url_cipher.contentEquals(staged.addressCipher)) return false
        // Another offset calls for other programmes: the next import is to find them.
        val kept = if (guide.offset_minutes == staged.offsetMinutes.toLong()) validators else Validators.NONE
        channels.changeOwner(new_owner = newRecordId(), old_owner = staged.guideId)
        channels.changeOwner(new_owner = staged.guideId, old_owner = staged.contentId)
        guides.updateRefreshed(at.toEpochMilliseconds(), staged.guideId)
        guides.updateValidators(kept.etag, kept.lastModified, staged.guideId)
        return true
    }

    /**
     * Dates the guide of [staged], found unchanged since [known], as an import does. False, and nothing written, when it lacks
     * something since it was asked for: its validators went then. Null when the guide changed.
     */
    internal suspend fun noteUnchanged(staged: GuideImport, known: Validators, at: Instant): Boolean? = ifUnchanged(staged) {
        val guide = guides.selectById(staged.guideId).executeAsOne()
        val holds = Validators(guide.etag, guide.last_modified) == known
        if (holds) guides.updateRefreshed(at.toEpochMilliseconds(), staged.guideId)
        holds
    }

    /**
     * Forgets what is known of every guide read by other [rules] than these: what is kept of a file depends on them. They are
     * all to be taken again at once when the former rules do not [suit], as from here nothing tells it any more.
     */
    internal suspend fun readBy(rules: String, at: Instant, suit: (former: String) -> Boolean) = withContext(ioContext) {
        database.readBy(rules, GUIDES_READ_BY, at) { former -> if (former == null || suit(former)) guides.forgetAllValidators() else expireAll() }
    }

    /** Has every guide taken again at once, whole, unless what is kept was read by rules that still [suit]. */
    internal suspend fun expireUnlessReadBy(suit: (rules: String) -> Boolean) = withContext(ioContext) {
        database.transaction {
            val rules = database.deviceSettingQueries.selectByKey(GUIDES_READ_BY).executeAsOneOrNull()?.value_
            if (rules != null && !suit(rules)) expireAll()
        }
    }

    private fun expireAll() = guides.selectAll().executeAsList().forEach { guides.expireNow(it.id) }

    /** Whether something of guide [guideId] is still to come after [now]. */
    internal suspend fun lastsAfter(guideId: String, now: Instant): Boolean = withContext(ioContext) {
        (programmes.selectLastStart(guideId).executeAsOne().max ?: 0L) > now.toEpochMilliseconds()
    }

    /** Keeps when guide [guideId], imported at [now], ends, for [GuideStore.hasEnded]. */
    internal suspend fun keepEnd(guideId: String, now: Instant) = withContext(ioContext) { database.transaction { ends.keep(guideId, now.toEpochMilliseconds()) } }

    /**
     * Counts an import that gave nothing [at] that time, unless the guide changed: the wait before the next one grows. It is
     * at once the longest when the import is [hopeless].
     */
    internal suspend fun fail(staged: GuideImport, at: Instant, failure: RefreshFailure, hopeless: Boolean) {
        ifUnchanged(staged) {
            val failures = guides.selectById(staged.guideId).executeAsOne().failures + 1
            guides.updateFailed(at.toEpochMilliseconds(), if (hopeless) maxOf(failures, RefreshPlan.HOPELESS) else failures, failure, staged.guideId)
        }
    }

    /** Deletes the programmes of [channelIds] and returns their number. */
    internal suspend fun deleteProgrammes(channelIds: Collection<Long>): Int = channelIds.sumOf { deleteProgrammes(it) }

    private suspend fun deleteProgrammes(channelId: Long): Int {
        var total = 0
        do {
            // One step per call: a cancellation is heard between two of them.
            val deleted = withContext(ioContext) {
                database.transactionWithResult {
                    titles.deleteFirstByChannel(channelId, STEP)
                    programmes.deleteFirstTextsByChannel(channelId, STEP)
                    programmes.deleteFirstByChannel(channelId, STEP).value
                }
            }
            total += deleted.toInt()
        } while (deleted == STEP)
        return total
    }

    /**
     * Deletes the programmes of every guide that were over [at] that time, beyond what [kept] tells to keep of each channel of a
     * guide; nothing of the past for the others, which no list shows.
     */
    internal suspend fun purgeOver(at: Instant, kept: (guideId: String) -> Map<String, KeptWindow>) {
        withContext(ioContext) { database.transaction { forgetPurgeAfter(at) } }
        withContext(ioContext) { guides.selectAll().executeAsList() }.forEach { guide ->
            deleteOver(withContext(ioContext) { database.transactionWithResult { over(guide, at, kept(guide.id)) } }, at)
        }
    }

    /**
     * A purge dated later than [at] went by a clock ahead of time, and deleted too much: each guide is to be asked for whole, the
     * server seeing no change in it.
     */
    private fun forgetPurgeAfter(at: Instant) {
        val last = settings.selectByKey(PURGED_AT).executeAsOneOrNull()?.value_?.toLongOrNull() ?: return
        if (last <= at.toEpochMilliseconds()) return
        guides.forgetAllValidators()
        settings.deleteByKey(PURGED_AT)
    }

    /** Programmes of channel [channelId] that end by [from] are not to be kept. */
    private class Over(val channelId: Long, val from: Long)

    private fun over(guide: Epg_source, at: Instant, kept: Map<String, KeptWindow>): List<Over> {
        val now = at - guide.offset_minutes.minutes
        fun from(past: Duration) = (now - past).toEpochMilliseconds()
        val latest = from(kept.values.minOfOrNull { it.past }?.coerceAtMost(Duration.ZERO) ?: Duration.ZERO)
        return channels.selectWithOver(guide.id, latest, LONGEST_WITHOUT_END).executeAsList()
            .map { Over(it.id, from(kept[it.xmltv_id]?.past ?: Duration.ZERO)) }
    }

    private suspend fun deleteOver(all: List<Over>, at: Instant) {
        val left = ArrayDeque(all)
        while (left.isNotEmpty()) {
            // One step per call: a cancellation is heard between two of them.
            withContext(ioContext) {
                database.transaction {
                    var room = STEP
                    while (room > 0L) {
                        val over = left.firstOrNull() ?: break
                        titles.deleteOver(over.channelId, over.from, LONGEST_WITHOUT_END, room)
                        programmes.deleteOverTexts(over.channelId, over.from, LONGEST_WITHOUT_END, room)
                        room -= programmes.deleteOver(over.channelId, over.from, LONGEST_WITHOUT_END, room).value
                        if (room > 0L) left.removeFirst()
                    }
                    if (room < STEP) at.toEpochMilliseconds().let { settings.replace(PURGED_AT, it.toString(), it) }
                }
            }
        }
    }

    /** Deletes what belongs to no guide: replaced contents, imports that failed. Never while an import runs. */
    internal suspend fun purgeOrphans() {
        val orphans = withContext(ioContext) { channels.selectOrphans().executeAsList() }
        if (orphans.isEmpty()) return
        deleteProgrammes(withContext(ioContext) { orphans.filter { programmes.selectAnyByChannel(it).executeAsOneOrNull() != null } })
        withContext(ioContext) { channels.deleteOrphans() }
    }

    private suspend fun <T : Any> ifUnchanged(staged: GuideImport, write: () -> T): T? = withContext(ioContext) {
        database.transactionWithResult { if (isUnchanged(staged)) write() else null }
    }

    private fun isUnchanged(staged: GuideImport): Boolean =
        guides.selectById(staged.guideId).executeAsOneOrNull()?.url_cipher.contentEquals(staged.addressCipher)

    private companion object {
        /** Programmes deleted in one transaction. */
        const val STEP = GuideImporter.BATCH.toLong()

        /** The rows of `insertFive` and `insertFiveTexts`. */
        const val AT_ONCE = 5

        /** The version of the app and the languages the guides were read by. */
        const val GUIDES_READ_BY = "guides_read_by"

        /** The last purge that deleted programmes that were over. */
        const val PURGED_AT = "guides_purged_at"

        /** The last programme whose titles are indexed, written by the migration that made the index. */
        const val INDEXED_UNTIL = "titles_indexed_until"
    }
}
