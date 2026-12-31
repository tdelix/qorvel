package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.classify.ageOf
import io.github.zimbrel.qorvel.core.epg.shownAt
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A programme as a screen shows it, the offsets of its guide and source added to its times. */
data class ShownProgramme(
    val start: Instant,
    /** The start of the next one when the guide gives no end; null when it has neither. */
    val stop: Instant?,
    val title: String?,
    /** On one line; the subtitle when there is no description. */
    val summary: String?,
    val categories: List<String>,
    /** From which it is meant to be seen, 0 for everyone; null when its guide gives no rating that can be read. */
    val age: Int? = null,
)

/**
 * What a channel shows now: [current], null in a hole of the guide, and the [next] ones, two at most. [guideChannel]
 * is the identifier its guide gives the channel; null when no guide has it: there is then nothing else, or what the provider says.
 */
data class OnAir(val guideChannel: String?, val current: ShownProgramme?, val next: List<ShownProgramme>) {
    companion object {
        val NOTHING = OnAir(guideChannel = null, current = null, next = emptyList())

        /** The programmes shown after the current one. */
        internal const val NEXT = 2
    }
}

/** A programme among those of a channel. [stop] is the start of the next one when the guide gives no end, and a guess for the last. */
data class ListedProgramme(val start: Instant, val stop: Instant, val title: String?)

/** The programmes of one channel, read from the guide kept for it (`epg_match`). */
class ChannelGuide(
    private val database: QorvelDatabase,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
) {
    private val matches = database.epgMatchQueries
    private val programmes = database.programmeQueries
    private val channels = database.channelQueries
    private val guides = database.epgSourceQueries
    private val links = database.sourceEpgQueries
    private val lists = database.effectiveListQueries
    private val settings = database.deviceSettingQueries

    /**
     * What channel [key] of [sourceId] shows, its texts in [language] (BCP 47, its region ignored) where the guide
     * has them. Emits again when a programme ends, when the clock is set, and when a guide comes, goes or is shifted:
     * a guide imported while the channel plays shows without being asked for.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun onAir(sourceId: String, key: String, language: String): Flow<OnAir> =
        matches.selectGuideOf(sourceId, key).changes().transformLatest {
            while (true) {
                val from = clock.now()
                val read = read(sourceId, key, language.language(), from)
                emit(read.shown)
                // In short steps: a box sets its clock long after it started.
                while (clock.now().let { it >= from && (read.until == null || it < read.until) }) {
                    delay(read.until?.let { (it - clock.now()).coerceIn(1.seconds, CLOCK_CHECK) } ?: CLOCK_CHECK)
                }
            }
        }.distinctUntilChanged()

    /**
     * The programmes of channel [key] of [sourceId] from [BEFORE] ago to [AFTER] ahead, as [onAir] reads them: the first may have
     * started before. Emits again as time goes by, when the clock is set, and when a guide comes, goes or is shifted.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun around(sourceId: String, key: String, language: String): Flow<List<ListedProgramme>> =
        matches.selectGuideOf(sourceId, key).changes().transformLatest {
            while (true) {
                val from = clock.now()
                val read = readAround(sourceId, key, language.language(), from)
                emit(read.shown)
                val until = listOfNotNull(from + AROUND_REREAD, read.until).min()
                while (clock.now() in from..<until) delay((until - clock.now()).coerceIn(1.seconds, CLOCK_CHECK))
            }
        }.distinctUntilChanged()

    /**
     * The programme of channel [key] of [sourceId] that starts at [start], as the times are shown, with all that its guide says of it; null
     * when there is none.
     */
    suspend fun programme(sourceId: String, key: String, start: Instant, language: String): ShownProgramme? = withContext(ioContext) {
        database.transactionWithResult {
            val guide = matches.selectGuideOf(sourceId, key).executeAsOneOrNull() ?: return@transactionWithResult null
            val rows = programmes.selectFrom(guide.id, (start - guide.offset()).toEpochMilliseconds(), count = 2).executeAsList()
            rows.firstOrNull()?.shown(followedBy = rows.getOrNull(1), language.language(), guide::timeOf)?.takeIf { it.start == start }
        }
    }

    /**
     * What channel [key] of [sourceId] shows, for the cap of a profile: its programme of now, as [onAir] follows it, or the one that started
     * at [start]. What the provider alone says of it has no rating. One that is unknown is told [awaited][RatedProgramme.isAwaited]
     * first, for [FIRST_GUIDE_WAIT] at most, while the first content of a guide is on its way: a cap would be passed by being quick.
     */
    fun rated(sourceId: String, key: String, start: Instant? = null): Flow<RatedProgramme> = rated(sourceId, key, start, isAdult(sourceId, key))

    /**
     * What the line of [channel] shows to the profile [profileId], in the same way, read in the guide of [guideFrom], the quality it takes its
     * programmes from. It is told on an adult channel once any of its qualities is one: each of them may be played, by the viewer or by itself.
     */
    fun ratedLine(profileId: String, channel: Channel, guideFrom: Channel, start: Instant?): Flow<RatedProgramme> =
        rated(guideFrom.sourceId, guideFrom.key, start, isAdultLine(profileId, channel))

    /** Whether the line of [channel] is an adult one for the profile [profileId], as its list is: once any of its qualities is. */
    fun isAdultLine(profileId: String, channel: Channel): Flow<Boolean> {
        val qualities = lists.selectHasAdultQuality(profileId, channel.sourceId, channel.key)
        val hasAdultQuality = qualities.changes().map { withContext(ioContext) { qualities.executeAsOne() } }
        return combine(isAdult(channel.sourceId, channel.key), hasAdultQuality) { itself, another -> itself || another }.distinctUntilChanged()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun rated(sourceId: String, key: String, start: Instant?, isAdult: Flow<Boolean>): Flow<RatedProgramme> = flow {
        // Once told, never awaited again: what plays would stop for a guide that ran out.
        var isTold = false
        // Read anew once the guide is there: what was read before it says nothing.
        emitAll(
            isGuideOnItsWay(sourceId).flatMapLatest { isOnItsWay ->
                ratedNow(sourceId, key, start, isAdult).transformLatest { programme ->
                    if (isOnItsWay && !isTold && programme.start == null && !programme.isOnAdultChannel) {
                        emit(programme.copy(isAwaited = true))
                        delay(FIRST_GUIDE_WAIT)
                    }
                    isTold = true
                    emit(programme)
                }
            },
        )
    }.distinctUntilChanged()

    /**
     * Whether a guide of [sourceId] without any programme is due, which is then imported whatever plays, or those the source announces are
     * still to be added. Not one that failed, until it is tried again, nor one that failed twice in a row.
     */
    private fun isGuideOnItsWay(sourceId: String): Flow<Boolean> =
        merge(guides.selectPlans().changes(), settings.selectByKey(guidesAddedKey(sourceId)).changes()).map {
            withContext(ioContext) {
                database.transactionWithResult {
                    val linked = links.selectBySource(sourceId).executeAsList().map { it.epg_source_id }.toSet()
                    if (linked.isEmpty()) return@transactionWithResult settings.selectByKey(guidesAddedKey(sourceId)).executeAsOneOrNull() == null
                    guides.selectPlans { id, interval, refreshedAt, checkedAt, failures -> RefreshPlan(id, interval, refreshedAt, createdAt = null, checkedAt, failures) }
                        .executeAsList().any { it.id in linked && !it.hasFailedTwice && it.isDue(clock.now()) && programmes.selectLastStart(it.id).executeAsOne().max == null }
                }
            }
        }.distinctUntilChanged()

    private fun ratedNow(sourceId: String, key: String, start: Instant?, isAdult: Flow<Boolean>): Flow<RatedProgramme> {
        val programme = if (start == null) {
            onAir(sourceId, key, language = "").map { it.current }
        } else {
            flow {
                var known: ShownProgramme? = null
                matches.selectGuideOf(sourceId, key).changes().collect {
                    // Gone from the guide meanwhile, as what is over goes: it is still what plays.
                    known = programme(sourceId, key, start, language = "") ?: known
                    emit(known)
                }
            }
        }
        return combine(programme, isAdult) { shown, isOnAdult -> RatedProgramme(shown?.start, shown?.age, isOnAdult) }.distinctUntilChanged()
    }

    /** In doubt, for a channel nothing is known of, it is one. */
    private fun isAdult(sourceId: String, key: String): Flow<Boolean> {
        val known = channels.selectLastKnown(sourceId, key)
        return known.changes().map { withContext(ioContext) { known.executeAsOneOrNull()?.is_adult ?: true } }.distinctUntilChanged()
    }

    /** In a transaction: this programme and its texts, its times made by [timeOf]. */
    private fun SelectFrom.shown(followedBy: SelectFrom?, language: String, timeOf: (Long) -> Instant): ShownProgramme {
        val texts = programmes.selectTexts(id).executeAsList().sortedBy { if (it.lang.language() == language) 0 else 1 }
        return ShownProgramme(
            start = timeOf(start),
            stop = (stop ?: followedBy?.start)?.let(timeOf),
            title = texts.firstNotNullOfOrNull { it.title },
            summary = texts.firstNotNullOfOrNull { it.description.onOneLine() } ?: texts.firstNotNullOfOrNull { it.sub_title },
            categories = categories?.lines().orEmpty(),
            age = ageOf(ratings),
        )
    }

    /** [shown] holds until [until], null when nothing known ends it. */
    private class Read<T>(val shown: T, val until: Instant?)

    private suspend fun read(sourceId: String, key: String, language: String, now: Instant): Read<OnAir> = withContext(ioContext) {
        // One transaction: an import may swap the content of the guide between two reads.
        database.transactionWithResult {
            val guide = matches.selectGuideOf(sourceId, key).executeAsOneOrNull() ?: return@transactionWithResult Read(OnAir.NOTHING, null)
            val shown = guide::timeOf
            val guideNow = (now - guide.offset()).toEpochMilliseconds()
            val rows = programmes.selectFrom(guide.id, guideNow, OnAir.NEXT + 1L).executeAsList()
            val read = rows.mapIndexed { index, row -> row.shown(followedBy = rows.getOrNull(index + 1), language, shown) }
            val current = read.firstOrNull()?.takeIf { it.start <= now && now < it.end() }
            val next = read.filter { it.start > now }.take(OnAir.NEXT)
            Read(OnAir(guide.xmltv_id, current, next), listOfNotNull(current?.end(), next.firstOrNull()?.start).minOrNull())
        }
    }

    private suspend fun readAround(sourceId: String, key: String, language: String, now: Instant): Read<List<ListedProgramme>> = withContext(ioContext) {
        database.transactionWithResult {
            val guide = matches.selectGuideOf(sourceId, key).executeAsOneOrNull() ?: return@transactionWithResult Read(emptyList(), null)
            val offset = guide.offset()
            val from = (now - BEFORE - offset).toEpochMilliseconds()
            val until = (now + AFTER - offset).toEpochMilliseconds()
            val rows = programmes.selectAround(guide.id, from, until).executeAsList().groupBy { it.start }.values.toList()
            var supposedEnd: Instant? = null
            val listed = rows.mapIndexedNotNull { index, texts ->
                val start = texts.first().start
                val stop = texts.first().stop ?: rows.getOrNull(index + 1)?.first()?.start
                    ?: programmes.selectNextStart(guide.id, until).executeAsOne().min
                val shownStart = Instant.fromEpochMilliseconds(start) + offset
                // Without an end it is over or not, and nobody knows which: it is not said to be there to see again.
                val shownStop = stop?.let { Instant.fromEpochMilliseconds(it) + offset } ?: (shownStart + OPEN_ENDED).takeIf { it > now }?.also { supposedEnd = it }
                ListedProgramme(
                    shownStart,
                    stop = shownStop?.takeIf { it > now - BEFORE } ?: return@mapIndexedNotNull null,
                    title = texts.sortedBy { if (it.lang?.language() == language) 0 else 1 }.firstNotNullOfOrNull { it.title },
                )
            }
            Read(listed, supposedEnd)
        }
    }

    /** A programme that nothing ends is the last of a guide not refreshed since: it does not stay on air for days. */
    private fun ShownProgramme.end(): Instant = stop ?: (start + OPEN_ENDED)

    internal companion object {
        /** How far [around] goes. */
        val BEFORE = 3.hours
        val AFTER = 4.hours

        /** What a programme lasts that nothing ends. */
        val OPEN_ENDED = 6.hours

        /** How long a programme nobody knows yet waits for the first download of a guide: a provider may be slow, or never answer. */
        val FIRST_GUIDE_WAIT = 30.seconds

        /** How far a read may lag behind a clock that was set. */
        val CLOCK_CHECK = 30.seconds

        /** How far the programmes around may be behind the time. */
        private val AROUND_REREAD = 15.minutes
        private val BLANKS = Regex("\\s+")

        private fun String?.onOneLine(): String? = this?.replace(BLANKS, " ")?.trim()?.takeIf { it.isNotEmpty() }
    }
}

/** The language of a BCP 47 tag, as a guide or a setting writes it, its region left out. */
internal fun String.language(): String = trim().lowercase().substringBefore('-').substringBefore('_')

/** When what the guide says is [at] is shown. */
internal fun SelectGuideOf.timeOf(at: Long): Instant = shownAt(at, guide_offset_minutes.toInt(), source_offset_minutes.toInt())

/** How much later than the guide tells its programmes are shown. */
internal fun SelectGuideOf.offset(): Duration = (guide_offset_minutes + source_offset_minutes).minutes
