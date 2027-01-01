package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.insert
import io.github.zimbrel.qorvel.core.overlay.record
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.sync.Outbox
import io.github.zimbrel.qorvel.core.text.searchable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What became of a programme in the guide since its reminder was set. */
enum class ReminderState {
    /** It is there still, or nothing can tell. */
    KEPT,

    /** It starts at another time, on the same channel. */
    MOVED,

    /** Something else is on at its time. */
    REPLACED,

    /** The guide has nothing left of it. */
    GONE,
}

/**
 * A programme of [channel] to be told of when it starts: from [start] to [stop], called [title], as the guide has it now. It was
 * [wantedTitle], from [wantedStart] to [wantedStop], when the reminder was set.
 *
 * @property channelName the last name of [channel], for a screen whose list lacks it; null for an adult one, whose programme is not to be named
 *   either, and for one nothing is known of any more, which may be.
 */
data class ShownReminder(
    val id: String,
    val channel: Channel,
    val state: ReminderState,
    val start: Instant,
    val stop: Instant,
    val title: String?,
    val wantedStart: Instant,
    val wantedStop: Instant,
    val wantedTitle: String?,
    val channelName: String? = null,
)

/** How setting a reminder ended; [WRONG_TIME]: the device has no idea of the time, and would not tell when. */
enum class ReminderEnd { DONE, WRONG_TIME, FAILED }

/**
 * The programmes each profile wants to be told of, on this device. The guide changes from one import to the next: what became of each is
 * looked for at every read, and nothing is taken off but by the viewer, with its source or its profile, or by [due] long after it is over: a
 * clock that was ahead for a while, as one may be when the device starts, costs none.
 *
 * @param buildTime the date of this build: a clock before it is wrong.
 * @param earliest the time of the device, or an earlier one when the storage gives it: what is over by then is told to no other device.
 */
class ReminderStore(
    private val database: QorvelDatabase,
    private val clock: Clock,
    private val buildTime: Instant,
    private val ioContext: CoroutineContext,
    private val isListPerSource: Boolean = IS_LIST_PER_SOURCE,
    private val earliest: () -> Instant = clock::now,
) {
    private val queries = database.reminderQueries
    private val matches = database.epgMatchQueries
    private val programmes = database.programmeQueries
    private val outbox = Outbox(database)

    /** When [due] last looked at the clock: what is over, for [follow], changes with it. */
    private val lookedAt = MutableStateFlow(Instant.DISTANT_PAST)

    /** Profile [profileId] wants to be told of [programme] of [channel], as it is shown. Once is enough; not for a source or a profile that is deleted. */
    suspend fun add(profileId: String, channel: Channel, programme: ListedProgramme): ReminderEnd = withContext(ioContext) {
        val now = clock.now()
        if (now < buildTime) return@withContext ReminderEnd.WRONG_TIME
        database.transactionWithResult {
            if (database.isGone(profileId, channel.sourceId)) return@transactionWithResult ReminderEnd.FAILED
            val start = programme.start.toEpochMilliseconds()
            // By its title too: another programme may have taken the time of one that moved.
            val isSet = queries.selectByProfile(profileId).executeAsList().any { it.source_id == channel.sourceId && it.channel_key == channel.key && it.start == start && it.title == programme.title }
            if (isSet) return@transactionWithResult ReminderEnd.DONE
            val reminder = Reminder(
                id = newRecordId(), profile_id = profileId, source_id = channel.sourceId, channel_key = channel.key,
                start, stop = programme.stop.toEpochMilliseconds(), title = programme.title,
                in_guide = guideOf(channel)?.around(programme.start).orEmpty().any { it.start == programme.start },
                created_at = now.toEpochMilliseconds(),
            )
            outbox.noting(reminder.record(), atMillis = reminder.created_at) { database.insert(reminder) }
            ReminderEnd.DONE
        }
    }

    /** The viewer takes [id] off, of profile [profileId]: on every device. */
    suspend fun remove(profileId: String, id: String): Unit = withContext(ioContext) {
        ifThere(profileId, id) { reminder ->
            outbox.noting(reminder.record(), atMillis = clock.now().toEpochMilliseconds()) { queries.deleteOne(profileId, id) }
        }
    }

    /** Those of [ids] that are over: each device sees to it by itself, and tells nobody. What waited to be told of them does not any more. */
    private suspend fun keepToItself(profileId: String, ids: Set<String>): Unit = withContext(ioContext) {
        database.transaction { queries.selectByProfile(profileId).executeAsList().filter { it.id in ids }.forEach { outbox.forget(it.record()) } }
    }

    /** [id] has been over for long: nobody is told that it goes. */
    private suspend fun forget(profileId: String, id: String): Unit = withContext(ioContext) {
        ifThere(profileId, id) { reminder ->
            outbox.forget(reminder.record())
            queries.deleteOne(profileId, id)
        }
    }

    private fun ifThere(profileId: String, id: String, change: (Reminder) -> Unit) = database.transaction {
        queries.selectByProfile(profileId).executeAsList().firstOrNull { it.id == id }?.let(change)
    }

    /**
     * Sets [gone], just taken off profile [profileId], again as it was: for the time and the programme it was set for, which the guide may no
     * longer have and nobody could choose there any more. Whatever the clock says: it was set already. The others, told that it was taken off,
     * are told that it is set again; one of them may have done so meanwhile.
     */
    suspend fun restore(profileId: String, gone: ShownReminder): ReminderEnd = withContext(ioContext) {
        database.transactionWithResult {
            if (database.isGone(profileId, gone.channel.sourceId)) return@transactionWithResult ReminderEnd.FAILED
            val start = gone.wantedStart
            val now = clock.now().toEpochMilliseconds()
            val reminder = Reminder(
                id = gone.id, profile_id = profileId, source_id = gone.channel.sourceId, channel_key = gone.channel.key,
                start.toEpochMilliseconds(), stop = gone.wantedStop.toEpochMilliseconds(), title = gone.wantedTitle,
                // What became of it was found in a guide.
                in_guide = gone.state != ReminderState.KEPT || guideOf(gone.channel)?.around(start).orEmpty().any { it.start == start },
                created_at = now,
            )
            val record = reminder.record()
            if (queries.selectByProfile(profileId).executeAsList().any { it.id == gone.id || it.record() == record }) return@transactionWithResult ReminderEnd.DONE
            outbox.noting(record, atMillis = now) { database.insert(reminder) }
            ReminderEnd.DONE
        }
    }

    /**
     * Those of [profileId] that are not over, by the time they were set for, as the guide has them now, their titles in [language] (BCP 47,
     * its region ignored) where it can; then each time that changes. Those of a source that is closed to a child's profile are left out, and come back once a parent allows it.
     */
    fun follow(profileId: String, language: String): Flow<List<ShownReminder>> = combine(kept(profileId, language), lookedAt) { kept, _ ->
        val now = clock.now()
        kept.open.filterNot { it.isOver(now) }
    }.distinctUntilChanged().flowOn(ioContext)

    /** Those of a profile, but for those of the sources [closed] to it once [open]. */
    private data class Kept(val all: List<ShownReminder>, val closed: ClosedSources) {
        val open: List<ShownReminder> get() = all.filter { it.channel.sourceId !in closed }
    }

    /** As [follow], with those that are over. */
    private fun kept(profileId: String, language: String): Flow<Kept> = merge(
        queries.selectByProfile(profileId).changes(),
        // Any channel will do: whoever changes a guide wakes all that listen to this query.
        matches.selectGuideOf("", "").changes(),
        // The names the user gives the channels, then those of an import, which dates its source.
        database.overlayFieldQueries.selectByRecord("").changes(),
        database.sourceQueries.selectAll().changes(),
        // What is adult: other words to tell it by have the lists made again.
        database.effectiveListQueries.selectLists(profileId).changes(),
    ).conflate().map {
        // One transaction: an import may swap the content of the guide between two reads.
        database.transactionWithResult { Kept(queries.selectByProfile(profileId).executeAsList().map { it.shown(language.language()) }, database.closedSources(profileId, isListPerSource)) }
    }.distinctUntilChanged().flowOn(ioContext)

    /**
     * Those of [profileId] whose programme is on, then each time that changes; the titles as [follow] gives them. One that has been over for
     * [KEPT_ONCE_OVER] is taken off: nobody was there to be told. Nothing is due as long as the device has no idea of the time.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun due(profileId: String, language: String): Flow<List<ShownReminder>> = kept(profileId, language).transformLatest { kept ->
        val all = kept.all
        while (true) {
            val now = clock.now()
            lookedAt.value = now
            val left = if (now < buildTime) emptyList() else kept.open.filterNot { it.isOver(now) }
            emit(left.filter { it.start <= now })
            val over = earliest().let { at -> all.filter { it.isOver(at) } }
            if (over.isNotEmpty()) keepToItself(profileId, over.mapTo(HashSet()) { it.id })
            all.filter { it.isOver(now - KEPT_ONCE_OVER) }.forEach { forget(profileId, it.id) }
            // By steps: the clock may be set meanwhile.
            delay((left.map { if (it.start > now) it.start else it.end }.minOrNull()?.minus(now) ?: LOOKS_EVERY).coerceAtMost(LOOKS_EVERY))
        }
    }.distinctUntilChanged().flowOn(ioContext)

    private fun ShownReminder.isOver(at: Instant) = at >= end

    /** Where its programme is no longer at its time, that is still told until the one it was would end. */
    private val ShownReminder.end: Instant get() = if (state == ReminderState.KEPT) stop else maxOf(stop, wantedStop)

    /** A programme of the guide, at the times it is shown, with its titles by language. */
    private class Aired(val start: Instant, val stop: Instant, val titles: List<Pair<String?, String>>) {
        fun isCalled(title: String) = title.searchable().let { wanted -> titles.any { (_, own) -> own.searchable() == wanted } }

        fun title(language: String): String? = (titles.firstOrNull { (lang, _) -> lang?.language() == language } ?: titles.firstOrNull())?.second
    }

    private fun guideOf(channel: Channel): SelectGuideOf? = matches.selectGuideOf(channel.sourceId, channel.key).executeAsOneOrNull()

    /** In a transaction: what this guide shows up to [NEARBY] before and after [time]. */
    private fun SelectGuideOf.around(time: Instant): List<Aired> {
        fun guideTime(at: Instant) = (at - offset()).toEpochMilliseconds()
        val rows = programmes.selectAround(id, from = guideTime(time - NEARBY), until = guideTime(time + NEARBY) + 1).executeAsList().groupBy { it.start }.values
        return rows.map { texts ->
            val start = texts.first().start
            val stop = texts.first().stop ?: programmes.selectNextStart(id, start + 1).executeAsOne().min
            Aired(timeOf(start), stop?.let(::timeOf) ?: (timeOf(start) + ChannelGuide.OPEN_ENDED), texts.mapNotNull { text -> text.title?.let { text.lang to it } })
        }
    }

    /** In a transaction: this reminder, and what became of its programme. */
    private fun Reminder.shown(language: String): ShownReminder {
        val channel = Channel(source_id, channel_key)
        val wanted = Instant.fromEpochMilliseconds(start)
        val wantedStop = Instant.fromEpochMilliseconds(stop)
        fun told(state: ReminderState, by: Aired?) = ShownReminder(
            id, channel, state, by?.start ?: wanted, by?.stop ?: wantedStop, title = if (by == null) title else by.title(language), wanted, wantedStop, wantedTitle = title, channelName = nameOf(channel),
        )
        if (!in_guide) return told(ReminderState.KEPT, by = null)
        val around = guideOf(channel)?.around(wanted) ?: return told(ReminderState.KEPT, by = null)
        val there = around.firstOrNull { it.start == wanted }
        val name = title
        if (there != null && (name == null || there.isCalled(name))) return told(ReminderState.KEPT, there)
        val elsewhere = name?.let { around.filter { it.isCalled(name) && (it.start - wanted).absoluteValue <= NEARBY }.minByOrNull { (it.start - wanted).absoluteValue } }
        return when {
            elsewhere != null -> told(ReminderState.MOVED, elsewhere)
            there != null -> told(ReminderState.REPLACED, there)
            else -> told(ReminderState.GONE, by = null)
        }
    }

    /** In a transaction. The name of an adult channel says nothing once the user gave it another: what its provider says of it counts. */
    private fun nameOf(channel: Channel): String? {
        val known = database.channelQueries.selectLastKnown(channel.sourceId, channel.key).executeAsOneOrNull()?.takeIf { !it.is_adult } ?: return null
        val fields = database.overlayFieldQueries.selectByRecord(OverlayRecord.ChannelMeta(channel).encode()).executeAsList()
        return ChannelCorrections.of(fields.map { it.toField() }.associateBy { it.field }).name ?: known.name
    }

    private companion object {
        /** How far a programme is looked for that left its time: beyond, it is another showing. */
        val NEARBY = 3.hours
        val LOOKS_EVERY = 30.seconds

        /** Longer than a clock stays wrong. */
        val KEPT_ONCE_OVER = 30.days
    }
}
