package io.github.zimbrel.qorvel.core.series

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry

/**
 * Which episode of a series comes after which: by season then by number, the order they are kept in. The specials follow nothing, and nothing follows them but another one.
 * The same one may be there several times, in several languages: none of them follows the others.
 */
object EpisodeOrder {

    /** The season of the specials. */
    const val SPECIALS = 0

    /** The episode that follows [key] in [episodes], in the next season after the last one of a season; null after the last of all, and for one that is not there. */
    fun after(episodes: List<EpisodeEntry>, key: String): EpisodeEntry? {
        val index = episodes.indexOfFirst { it.key == key }
        if (index < 0) return null
        val of = episodes[index]
        return episodes.drop(index + 1).firstOrNull { it.season != of.season || it.number == null || it.number != of.number }
            ?.takeIf { (it.season == SPECIALS) == (of.season == SPECIALS) }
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
