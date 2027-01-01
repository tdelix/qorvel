package io.github.zimbrel.qorvel.core.series

import io.github.zimbrel.qorvel.core.classify.EpisodeVersion
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry

/**
 * Which episode of a series comes after which: by season then by number, the order they are kept in. The specials follow nothing, and nothing
 * follows them but another one.
 *
 * The same one may be there several times, in several languages: none of them follows the others, and what follows one is in its language if
 * it is there, else the first version there is. Two are the same under one number when their titles are, but for the language; or, in a season
 * that has other numbers, when their languages are not, be one of them unsaid: a title may be translated. A provider that gives one number to all of a season, or to
 * two episodes by mistake, has them follow one another.
 */
object EpisodeOrder {

    /** The season of the specials. */
    const val SPECIALS = 0

    /** The episode that follows [key] in [episodes], in the next season after the last one of a season; null after the last of all, and for one that is not there. */
    fun after(episodes: List<EpisodeEntry>, key: String): EpisodeEntry? {
        val told = versions(episodes)
        val index = told.indexOfFirst { versions -> versions.any { it.key == key } }
        if (index < 0) return null
        val of = told[index].first { it.key == key }
        val next = told.getOrNull(index + 1)?.takeIf { (it.first().season == SPECIALS) == (of.season == SPECIALS) } ?: return null
        if (next.size == 1) return next.single()
        val wanted = EpisodeVersion.of(of.title)
        val offered = next.map { it to EpisodeVersion.of(it.title) }
        return (offered.firstOrNull { it.second.mark == wanted.mark } ?: offered.firstOrNull { it.second.speaksAs(wanted) } ?: offered.first()).first
    }

    /** [episodes] in their order, the versions of each together. The titles are read only where several have one number. */
    private fun versions(episodes: List<EpisodeEntry>): List<List<EpisodeEntry>> {
        val counts = episodes.groupingBy { it.season to it.number }.eachCount()
        val numbers = counts.keys.filter { it.second != null }.groupingBy { it.first }.eachCount()
        val told = mutableListOf<MutableList<EpisodeEntry>>()
        val shared = mutableMapOf<Pair<Int, Int?>, MutableList<Versions>>()
        for (episode in episodes) {
            val place = episode.season to episode.number
            if (episode.number == null || counts[place] == 1) {
                told += mutableListOf(episode)
                continue
            }
            val version = EpisodeVersion.of(episode.title)
            val isNumbered = numbers.getValue(episode.season) > 1
            val there = shared.getOrPut(place) { mutableListOf() }
            val same = there.firstOrNull { it.hasTitleOf(version, isNumbered) } ?: there.firstOrNull { isNumbered && it.lacksLanguageOf(version) }
            if (same != null) {
                same.read += version
                same.episodes += episode
            } else {
                val first = mutableListOf(episode)
                told += first
                there += Versions(first, mutableListOf(version))
            }
        }
        return told
    }

    /** The versions of one episode, and what their titles say. */
    private class Versions(val episodes: MutableList<EpisodeEntry>, val read: MutableList<EpisodeVersion>) {
        /** Where the number says nothing, one title alone does not either: it may be that of the series. */
        fun hasTitleOf(other: EpisodeVersion, isNumbered: Boolean) = read.any { it.isTitledAs(other) } && (isNumbered || read.none { it.mark == other.mark })

        /** One of the two may leave its language unsaid. */
        fun lacksLanguageOf(other: EpisodeVersion) = read.all { it.mark != other.mark && !it.speaksAs(other) && !it.isElsewhereThan(other) }
    }

    /**
     * The episode to go on with, null when there is none: the [last] one watched unless it is among those [seen], then the one that follows it,
     * or itself after the last of all. When it is not known, or no longer there, the one begun last of those that [resumes] says where they
     * stopped; else what follows the furthest one seen, the specials apart, or itself; else the first one that is no special.
     * A special that was seen says nothing of where the series is: it is as if it was not known.
     */
    fun toWatch(episodes: List<EpisodeEntry>, last: String?, seen: Set<String>, resumes: Map<String, MovieResume>): EpisodeEntry? {
        val latest = episodes.firstOrNull { it.key == last }
        if (latest != null && latest.season == SPECIALS && latest.key in seen && latest.key !in resumes) {
            val others = episodes.filter { it.season != SPECIALS }
            if (others.isNotEmpty()) return toWatch(others, last = null, seen, resumes)
        }
        val watched = latest
            ?: episodes.filter { it.key in resumes }.maxByOrNull { resumes.getValue(it.key).updatedAt }
            ?: episodes.lastOrNull { it.season != SPECIALS && it.key in seen }
            ?: return episodes.firstOrNull { it.season != SPECIALS } ?: episodes.firstOrNull()
        return if (watched.key in seen && watched.key !in resumes) after(episodes, watched.key) ?: watched else watched
    }
}
