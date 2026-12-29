package io.github.zimbrel.qorvel.ui.series

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import io.github.zimbrel.qorvel.core.classify.EpisodeTitles
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.resume.ResumeRule
import io.github.zimbrel.qorvel.core.series.EpisodeOrder
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.series_episode
import io.github.zimbrel.qorvel.resources.series_episode_unnamed
import org.jetbrains.compose.resources.stringResource

/** What the profile in use did with the episodes of a series, by their keys: where it stopped them, and those [seen] to their end that it did not begin again. */
@Immutable
class EpisodeMarks(val resumes: Map<String, MovieResume>, everSeen: Set<String>) {
    val seen: Set<String> = everSeen - resumes.keys
}

/** What the profile in use did with a series: the key of the episode it watched [last], null for none, and its [marks]. */
@Immutable
class WatchedSeries(val last: String?, val marks: EpisodeMarks) {
    /** The one of [episodes] to go on with. */
    fun next(episodes: List<EpisodeEntry>): EpisodeEntry? = EpisodeOrder.toWatch(episodes, last, marks.seen, marks.resumes)

    /** Whether the one watched last is among [episodes]. A special that was seen is not where the series is. */
    fun hasLast(episodes: List<EpisodeEntry>): Boolean = episodes.any { it.key == last && (it.season != EpisodeOrder.SPECIALS || it.key !in marks.seen) }

    /** Whether [next], the one of [episodes] to go on with, was seen: nothing follows it. */
    fun isOver(next: EpisodeEntry, episodes: List<EpisodeEntry>): Boolean = next.key in marks.seen && (next.key == last || !hasLast(episodes))

    /** Whether the last one of its seasons was seen: that of a special says nothing of the series. */
    fun isSeriesOver(episodes: List<EpisodeEntry>): Boolean = next(episodes)?.let { it.season != EpisodeOrder.SPECIALS && isOver(it, episodes) } == true

    /** Whether any of it was watched, for what is said of the episode to go on with. */
    fun isBegun(episodes: List<EpisodeEntry>): Boolean = hasLast(episodes) || episodes.any { it.season != EpisodeOrder.SPECIALS && it.key in marks.seen }
}

/** Its place in the series. */
val EpisodeEntry.place: String get() = listOfNotNull("S$season", shortNumber).joinToString(" ")

/** Its place in its season, null for one without a number. */
val EpisodeEntry.shortNumber: String? get() = number?.let { "E$it" }

/** The seasons of [episodes] in the order they are listed in, the specials last. */
fun seasonsOf(episodes: List<EpisodeEntry>): List<Int> = episodes.map { it.season }.distinct().sortedBy { if (it == EpisodeOrder.SPECIALS) Int.MAX_VALUE else it }

/** Its title in the series named [series], empty when it has none. */
@Composable
fun titleOf(episode: EpisodeEntry, series: String): String = remember(episode, series) { EpisodeTitles.shown(episode.title, series) }

/** What an episode without a title is called. */
@Composable
fun unnamed(episode: EpisodeEntry): String = episode.number?.let { stringResource(Res.string.series_episode, it) } ?: stringResource(Res.string.series_episode_unnamed)

/** Its title, or what there is in its place. */
@Composable
fun nameOf(episode: EpisodeEntry, series: String): String = titleOf(episode, series).ifEmpty { unnamed(episode) }

/** What an episode is played as, as a movie is: after its series, [shown] as the screens name it and [named] by its provider. */
fun EpisodeEntry.playedName(shown: String, named: String): String = listOf(shown, place, EpisodeTitles.shown(title, named)).filter { it.isNotEmpty() }.joinToString(" · ")

/** Whether it was seen, left at [positionMs] of a stream of [durationMs]. */
fun EpisodeEntry.isSeenAt(positionMs: Long, durationMs: Long?): Boolean = !ResumeRule.isStandIn(durationMs, this.durationMs) && ResumeRule.isSeen(positionMs, durationMs)

/** Whether it is over, its stream having come to its end there: a stream that is cut does too, and only its length tells them apart. */
fun EpisodeEntry.isOverAt(positionMs: Long, durationMs: Long?): Boolean = isSeenAt(positionMs, durationMs) || (durationMs ?: 0) <= 0
