package io.github.zimbrel.qorvel.core.export

import io.github.zimbrel.qorvel.core.classify.RadioNames
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin
import io.github.zimbrel.qorvel.core.db.ALL_SOURCES
import io.github.zimbrel.qorvel.core.db.SelectExported
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.closedSources
import io.github.zimbrel.qorvel.core.db.showsAdults
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Writes the channels of every source as [ChannelCsv] lines, with what the list of a profile hides of them: never an address, a host, a
 * logo nor anything the vault keeps. Each tells as well the guide it is matched to (how many programmes it keeps, how many with a category,
 * the first category most of them have), what made it a radio, and the name the lists show of it. The database is read a page at a time, on [ioContext], and let go of in between: an import in
 * between may move a channel to a page already written, or to one to come.
 */
class ChannelListExport(private val database: QorvelDatabase, private val ioContext: CoroutineContext, private val pageSize: Int = PAGE, private val isListPerSource: Boolean = IS_LIST_PER_SOURCE) {
    private val channels = database.channelQueries
    private val lists = database.effectiveListQueries
    private val programmes = database.programmeQueries
    private val radios = RadioNames()

    /**
     * Writes the header then a line per channel of profile [profileId] into [out], the adult ones only when [pass] shows them as the
     * screens do; returns how many channels it wrote. Those of a source that is closed to a child's profile are left out, and nothing tells so.
     */
    suspend fun write(profileId: String, pass: PinPass?, out: Appendable): Int {
        val (sources, showsAdults, headers) = withContext(ioContext) {
            val closed = database.transactionWithResult { database.closedSources(profileId, isListPerSource) }
            Triple(database.sourceQueries.selectAll().executeAsList().filter { it.id !in closed }, database.showsAdults(profileId, pass), lists.selectLists(profileId).executeAsList())
        }
        out.append(ChannelCsv.line(ChannelCsv.HEADER)).append('\n')
        var count = 0
        for (source in sources) {
            val list = headers.firstOrNull { it.source_id == source.id || it.source_id == ALL_SOURCES }
            val hasList = list?.list_id != null
            // A channel the list does not hold may have come since it was made.
            val isCurrent = list?.list_id != null && list.made_for == list.request
            val ranks = if (hasList) withContext(ioContext) { lists.selectListed(profileId, source.id).executeAsList().associate { it.channel_key to it.provider_position } } else emptyMap()
            var afterOrder = Long.MIN_VALUE
            var afterKey = ""
            do {
                val page = withContext(ioContext) {
                    channels.selectExported(source.id, afterOrder, afterKey, if (showsAdults) 1L else 0L, pageSize.toLong()).executeAsList()
                        .map { it to guideOf(it) }
                }
                page.forEach { (channel, guide) ->
                    val rank = ranks[channel.key]
                    val hidden = when {
                        !hasList -> null
                        rank != null -> yesNo(rank < 0)
                        isCurrent -> yesNo(true)
                        else -> null
                    }
                    val values = listOf(
                        source.name, channel.name, channel.group_name, channel.number?.toString(), channel.tvg_id,
                        channel.country, channel.country_origin?.name, channel.theme, channel.theme_origin?.name, yesNo(channel.adult != 0L), hidden,
                    ) + guide + radioOf(channel) + (channel.shown_name ?: channel.name)
                    out.append(ChannelCsv.line(values)).append('\n')
                }
                count += page.size
                page.lastOrNull()?.first?.let {
                    afterOrder = it.sort_order
                    afterKey = it.key
                }
            } while (page.size == pageSize)
        }
        return count
    }

    private fun yesNo(value: Boolean) = if (value) "yes" else "no"

    /** Whether it has a guide, its programmes, those with a category, and the first category most of them have; empty without guide. */
    private fun guideOf(channel: SelectExported): List<String?> {
        if (channel.has_guide == 0L) return listOf(null, null, null, null)
        val read = channel.epg_channel_id?.let { programmes.selectCategories(it).executeAsList() }.orEmpty()
        val categorised = read.filter { !it.categories.isNullOrBlank() }
        val first = categorised.groupBy({ it.categories.orEmpty().lineSequence().first() }) { it.programmes }
            .maxByOrNull { (_, counts) -> counts.sum() }?.key
        return listOf("yes", read.sumOf { it.programmes }.toString(), categorised.sumOf { it.programmes }.toString(), first)
    }

    /** What made it a radio: the provider, its name, or else the section it is in. */
    private fun radioOf(channel: SelectExported): String? = when {
        channel.theme_origin != ThemeOrigin.RADIO -> null
        channel.is_radio != 0L -> "yes: provider"
        radios.isRadio(channel.name) -> "yes: name"
        else -> "yes: section"
    }

    private companion object {
        const val PAGE = 1_000
    }
}
