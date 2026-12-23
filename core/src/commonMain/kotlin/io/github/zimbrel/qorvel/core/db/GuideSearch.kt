package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.catchup.canReplay
import io.github.zimbrel.qorvel.core.catchup.replayFrom
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.search.SearchQuery
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** A programme found by its title, once for all the [channels] that show it, at least one, in the order of the providers. */
data class FoundProgramme(val channels: List<Channel>, val start: Instant, val stop: Instant, val title: String)

/** What a search finds in the guide: the programmes [onAir] and those [coming], the first to start first, the [past] ones there are to see again, the last one first. */
data class FoundProgrammes(val onAir: List<FoundProgramme>, val past: List<FoundProgramme>, val coming: List<FoundProgramme>) {
    companion object {
        val NONE = FoundProgrammes(emptyList(), emptyList(), emptyList())
    }
}

/**
 * Finds programmes by their titles, in every language the guides give them, among those that the list of a profile shows: what it hides is
 * never found, nor is an adult channel without the PIN. A channel of a hidden group is, by the playlist or the group the user put it in.
 */
class GuideSearch(private val database: QorvelDatabase, private val clock: Clock, private val ioContext: CoroutineContext) {
    private val index = database.programmeFtsQueries
    private val programmes = database.programmeQueries
    private val guides = database.epgSourceQueries

    /**
     * What [query] finds for profile [profileId], at most [count] programmes on, [count] to see again and [count] to come, their titles in
     * [language] (BCP 47, its region ignored) where the guide has them. Nothing until its list is made for the first time.
     * The adult channels count with [pass] alone, that of the PIN of the profile.
     */
    suspend fun programmes(profileId: String, query: SearchQuery, language: String, count: Int, pass: PinPass? = null): FoundProgrammes = withContext(ioContext) {
        val now = clock.now()
        // Not in a transaction: Android opens one in IMMEDIATE mode, on the connection that the writes use, and a search would wait for the batch of an
        // import. Read outside one, it takes a connection of its own. An import swaps the content of a guide between two reads: that is told by the mark of
        // the guides, read before and after, and the search is made again, once.
        val before = guides.selectContentMark().executeAsOne()
        val found = read(profileId, query, language, count, pass, now)
        if (guides.selectContentMark().executeAsOne() == before) found else read(profileId, query, language, count, pass, now)
    }

    private fun read(profileId: String, query: SearchQuery, language: String, count: Int, pass: PinPass?, now: Instant): FoundProgrammes {
        val at = now.toEpochMilliseconds()
        val longest = ChannelGuide.OPEN_ENDED.inWholeMilliseconds
        // As many again: those cut short by the next one, or too old for the replay of their channel, are left out below.
        val most = count * 2L
        val adults = if (database.showsAdults(profileId, pass)) 1L else 0L
        // Apart: a title on everywhere at once would otherwise leave no room for the others.
        val rows = index.selectOnAir(words = query.match, now = at, longest = longest, profile_id = profileId, shows_adults = adults, count = most, mapper = ::Row).executeAsList() +
            index.selectPast(words = query.match, longest = longest, now = at, profile_id = profileId, shows_adults = adults, count = most, mapper = ::Row).executeAsList() +
            index.selectComing(words = query.match, now = at, profile_id = profileId, shows_adults = adults, count = most, mapper = ::Row).executeAsList()
        val shownOn = HashMap<Long, List<SelectChannelsOf>>()
        val found = rows.distinct().flatMap { row ->
            row.shown(shownOn.getOrPut(row.channelId) { index.selectChannelsOf(profileId, row.channelId, adults).executeAsList() }, language.language())
        }
        return FoundProgrammes(
            onAir = found.filter { it.start <= now && it.end > now }.sortedBy { it.start }.take(count).map { it.on(it.channels) },
            past = found.sortedByDescending { it.start }.mapNotNull { it.toSeeAgain(now) }.take(count),
            coming = found.filter { it.start > now }.sortedBy { it.start }.take(count).map { it.on(it.channels) },
        )
    }

    private data class Row(val id: Long, val channelId: Long, val start: Long, val stop: Long?)

    /** A programme at the times some [channels] show it. Without a [stop], it is supposed to last a while. */
    private class Shown(val channels: List<SelectChannelsOf>, val start: Instant, val stop: Instant?, val title: String) {
        val end: Instant get() = stop ?: (start + ChannelGuide.OPEN_ENDED)

        fun on(some: List<SelectChannelsOf>) = FoundProgramme(some.map { Channel(it.source_id, it.key) }, start, end, title)

        fun toSeeAgain(now: Instant): FoundProgramme? =
            channels.filter { canReplay(start, stop, replayFrom(it.has_catchup != 0L, it.catchup_days?.toInt(), now), now) }.takeIf { it.isNotEmpty() }?.let(::on)
    }

    /** In a transaction: this programme, once for each time that [channels] show it at: their sources may have offsets of their own. */
    private fun Row.shown(channels: List<SelectChannelsOf>, language: String): List<Shown> {
        val title = programmes.selectTexts(id).executeAsList().sortedBy { if (it.lang.language() == language) 0 else 1 }.firstNotNullOfOrNull { it.title }
            ?: return emptyList()
        // Where the next one starts, as in the grid, whatever this one says.
        val stop = listOfNotNull(stop, programmes.selectNextStart(channelId, start + 1).executeAsOne().min).minOrNull()
        return channels.groupBy { it.guide_offset_minutes + it.source_offset_minutes }.map { (minutes, shifted) ->
            fun timeOf(at: Long) = Instant.fromEpochMilliseconds(at) + minutes.minutes
            Shown(shifted, timeOf(start), stop?.let(::timeOf), title)
        }
    }
}
