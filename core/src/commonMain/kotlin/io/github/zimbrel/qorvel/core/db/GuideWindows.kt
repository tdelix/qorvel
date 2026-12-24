package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.transformLatest
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What a grid shows of the guide: the programmes of [channels], a line each, between [from] and [until], as the times are shown. */
data class GuideWindow(val channels: List<Channel>, val from: Instant, val until: Instant)

/**
 * The programmes of each channel of [window], in its order and by time: those on in the window, and at least the nearest one on each side, be
 * it hours away, for a cursor to go to. None for a channel without a guide.
 */
data class GuideRows(val window: GuideWindow, val rows: List<List<ListedProgramme>>)

/**
 * The guide as a grid reads it: a few lines over a few hours at a time, never the whole of it. Of programmes that overlap on one channel,
 * the two last started before the window are read, not a longer one under them: [ChannelGuide] too goes by the last started.
 */
class GuideWindows(private val database: QorvelDatabase, private val clock: Clock, private val ioContext: CoroutineContext) {
    private val matches = database.epgMatchQueries
    private val programmes = database.programmeQueries

    /**
     * What each of [windows] shows, the titles in [language] (BCP 47, its region ignored) where the guide has them. From one to the next only
     * what comes in is read, and one that another follows at once may be skipped. Emits again when a guide comes, goes or is shifted, and
     * when the last programme of one, that nothing ends, is supposed to be over. [standIns] tells the channels whose guide shows for another one.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun follow(windows: Flow<GuideWindow>, language: String, standIns: Flow<Map<Channel, Channel>> = flowOf(emptyMap())): Flow<GuideRows> = flow {
        var lines = emptyMap<Channel, Line>()
        var seen = 0
        // Any channel will do: whoever changes a guide wakes all that listen to this query.
        val changes = matches.selectGuideOf("", "").changes().runningFold(0) { count, _ -> count + 1 }
        val shown = combine(windows, changes, standIns, ::Triple).conflate().transformLatest { (window, changed, standIn) ->
            val known = lines
            val isChanged = changed != seen
            seen = changed
            val guided = window.channels.map { standIn[it] ?: it }
            // One transaction: an import may swap the content of the guide between two reads.
            lines = traced(READ_SECTION) {
                database.transactionWithResult {
                    guided.distinct().associateWith { known[it].moved(it, window, language.language(), isChanged) }
                }
            }
            while (true) {
                val from = clock.now()
                emit(GuideRows(window, guided.map { lines.getValue(it).shown(from) }))
                val until = lines.values.mapNotNull { it.supposedEnd() }.filter { it > from }.minOrNull()
                // In short steps: a box sets its clock long after it started.
                while (clock.now().let { it >= from && (until == null || it < until) }) {
                    delay(until?.let { (it - clock.now()).coerceIn(1.seconds, ChannelGuide.CLOCK_CHECK) } ?: ChannelGuide.CLOCK_CHECK)
                }
            }
        }
        emitAll(shown)
    }.distinctUntilChanged().flowOn(ioContext)

    /** What was last read of a channel, its times as in the guide. */
    private class Line(val guide: SelectGuideOf?, val run: Run)

    /** A [stop] is null when the guide gives none and nothing follows. */
    private data class Stored(val start: Long, val stop: Long?, val title: String?)

    /** Programmes that follow each other without a hole in between; whether nothing comes [isFirst] before them, and nothing [isLast] after. */
    private class Run(val programmes: List<Stored>, val isFirst: Boolean, val isLast: Boolean)

    /** In a transaction: the line of [channel] for [window], made from this one, the former. A guide that [isChanged] may be another one. */
    private fun Line?.moved(channel: Channel, window: GuideWindow, language: String, isChanged: Boolean): Line {
        val guide = if (this == null || isChanged) matches.selectGuideOf(channel.sourceId, channel.key).executeAsOneOrNull() else guide
        if (guide == null) return Line(null, NOTHING)
        val from = (window.from - guide.offset()).toEpochMilliseconds()
        val until = (window.until - guide.offset()).toEpochMilliseconds()
        // The rows of a guide never change under the same id: another import gives others.
        val kept = this?.takeIf { it.guide?.id == guide.id }?.run
        return Line(guide, GuideReads(guide.id, language).run(kept, from, until))
    }

    private inner class GuideReads(private val guideId: Long, private val language: String) {
        /** The programmes from [from] to [until] and the nearest ones, those of [kept] not read again. */
        fun run(kept: Run?, from: Long, until: Long): Run {
            val touching = kept?.takeIf { it.touches(from, until) }
                ?: read(from = from, until = until).let { Run(it, isFirst = it.hasNoneBefore(from), isLast = it.hasNoneFrom(until)) }
            val right = touching.right(until)
            return right.left(from).closed().cut(from, until)
        }

        private fun Run.right(until: Long): Run {
            if (isLast || !programmes.hasNoneFrom(until)) return this
            val next = programmes.last().start + 1
            val added = read(after = next, from = next, until = until)
            return Run(programmes + added, isFirst, isLast = added.hasNoneFrom(until))
        }

        private fun Run.left(from: Long): Run {
            if (isFirst || !programmes.hasNoneBefore(from)) return this
            val previous = programmes.first().start - 1
            val all = read(from = from, until = previous, before = previous) + programmes
            return Run(all, isFirst = all.hasNoneBefore(from), isLast)
        }

        /** Each one without an end stops where the next one starts, which may be one more read for the last. */
        private fun Run.closed(): Run = Run(
            programmes.mapIndexed { index, it ->
                if (it.stop != null) return@mapIndexed it
                val next = programmes.getOrNull(index + 1)?.start
                    ?: if (isLast) null else this@GuideWindows.programmes.selectNextStart(guideId, it.start + 1).executeAsOne().min
                it.copy(stop = next)
            },
            isFirst,
            isLast,
        )

        private fun read(from: Long, until: Long, after: Long = Long.MIN_VALUE, before: Long = Long.MAX_VALUE): List<Stored> =
            this@GuideWindows.programmes.selectWindow(epg_channel_id = guideId, after = after, from = from, until = until, before = before).executeAsList()
                .groupBy { it.start }.values.map { texts ->
                    val title = texts.sortedBy { if (it.lang?.language() == language) 0 else 1 }.firstNotNullOfOrNull { it.title }
                    Stored(texts.first().start, texts.first().stop, title)
                }
    }

    private fun Line.shown(now: Instant): List<ListedProgramme> {
        if (guide == null) return emptyList()
        // Without an end it is over or not, and nobody knows which: it is not said to be there to see again.
        val supposedEnd = supposedEnd()?.takeIf { it > now }
        return run.programmes.mapNotNull { ListedProgramme(guide.timeOf(it.start), it.stop?.let { stop -> guide.timeOf(stop) } ?: supposedEnd ?: return@mapNotNull null, it.title) }
    }

    /** When the last programme of the guide is taken to be over, null unless the guide gives it no end. */
    private fun Line.supposedEnd(): Instant? =
        guide?.let { run.programmes.lastOrNull()?.takeIf { last -> last.stop == null }?.let { last -> it.timeOf(last.start) + ChannelGuide.OPEN_ENDED } }

    private companion object {
        /** What a grid waits for when its window moves: the lines read again, for the bench to time. */
        const val READ_SECTION = "GuideWindow.read"

        val NOTHING = Run(emptyList(), isFirst = true, isLast = true)

        /** Whether the programmes from [from] to [until] and the nearest ones are in this run, or next to it. */
        fun Run.touches(from: Long, until: Long): Boolean =
            (isFirst || programmes.first().start < until) && (isLast || programmes.last().start >= from)

        /** Only what a window shows is kept: the next one is most often beside it. */
        fun Run.cut(from: Long, until: Long): Run {
            val first = (programmes.indexOfLast { it.start <= from } - 1).coerceAtLeast(0)
            val last = programmes.indexOfFirst { it.start >= until }.let { if (it < 0) programmes.lastIndex else it }
            return Run(programmes.subList(first, last + 1).toList(), isFirst && first == 0, isLast && last == programmes.lastIndex)
        }

        /** The one on at [from], or the last over, is not the nearest before the window: it takes another one. */
        fun List<Stored>.hasNoneBefore(from: Long): Boolean = count { it.start <= from } < 2

        fun List<Stored>.hasNoneFrom(until: Long): Boolean = none { it.start >= until }
    }
}
