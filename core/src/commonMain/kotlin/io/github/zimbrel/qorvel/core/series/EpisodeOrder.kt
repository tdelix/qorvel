package io.github.zimbrel.qorvel.core.series

import io.github.zimbrel.qorvel.core.sources.EpisodeEntry

/** Which episode of a series comes after which: by season then by number, the order they are kept in. The specials follow nothing, and nothing follows them but another one. */
object EpisodeOrder {

    /** The season of the specials. */
    const val SPECIALS = 0

    /** The episode that follows [key] in [episodes], in the next season after the last one of a season; null after the last of all, and for one that is not there. */
    fun after(episodes: List<EpisodeEntry>, key: String): EpisodeEntry? {
        val index = episodes.indexOfFirst { it.key == key }
        if (index < 0) return null
        return episodes.getOrNull(index + 1)?.takeIf { (it.season == SPECIALS) == (episodes[index].season == SPECIALS) }
    }

    /**
     * The episode to go on with, null when there is none: the [last] one watched unless it is among those [seen], then the one that follows it,
     * or itself after the last of all. Without one watched, or when it is no longer there, the first one that is no special.
     */
    fun toWatch(episodes: List<EpisodeEntry>, last: String?, seen: Set<String>): EpisodeEntry? {
        val watched = episodes.firstOrNull { it.key == last } ?: return episodes.firstOrNull { it.season != SPECIALS } ?: episodes.firstOrNull()
        return if (watched.key in seen) after(episodes, watched.key) ?: watched else watched
    }
}
