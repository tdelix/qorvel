package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.time.TimeSource

/** A fictive channel of a list made for a test. */
internal class ListedSample(val number: Int, val name: String, val country: String?, val theme: String?, val source: String = "s", val replayDays: Int? = null, val group: String = "all") {
    val channel = Channel(source, "$number")
}

/**
 * The lists of [samples], delivered in the group each has there, ranked as a profile without any correction has them: the countries and the
 * themes in the order they are met, what is not known of a channel last. [favourites] and [personal], by name, are numbers of channels.
 * [playlists] are as given.
 */
internal fun listsOf(
    samples: List<ListedSample>,
    favourites: List<Int> = emptyList(),
    personal: Map<String, List<Int>> = emptyMap(),
    isCurrent: Boolean = true,
    showsNumbers: Boolean = true,
    playlists: List<EffectivePlaylist> = emptyList(),
    channels: (Map<Channel, EffectiveChannel>) -> Map<Channel, EffectiveChannel> = { it },
): ChannelLists {
    val readAt = TimeSource.Monotonic.markNow()
    val byNumber = samples.associateBy { it.number }
    val details = channels(samples.associate { it.channel to EffectiveChannel(it.name, it.number, CountryTheme(it.country, it.theme), it.replayDays != null, it.replayDays) })
    val ofUser = listOf(OrderContainer.Favourites to favourites).filter { it.second.isNotEmpty() }.map { (container, of) -> EffectiveGroup(container, null, of.map { byNumber.getValue(it).channel }) } +
        personal.map { (name, of) -> EffectiveGroup(PersonalGroup(name), name, of.map { byNumber.getValue(it).channel }) }
    fun by(container: (ListedSample) -> OrderContainer) =
        EffectiveList(ofUser + samples.groupBy(container).entries.sortedBy { (it, _) -> it == Country(null) || it == Theme(null) }.map { (it, of) -> EffectiveGroup(it, (it as? ProviderGroup)?.key, of.map { one -> one.channel }) }, details, isCurrent, readAt, showsNumbers, playlists)
    val countries = samples.mapNotNull { it.country }.distinct() + null
    val themes = samples.mapNotNull { it.theme }.distinct() + null
    return ChannelLists.of(
        mapOf(
            ListGrouping.PROVIDER to by { ProviderGroup(it.source, it.group) },
            ListGrouping.COUNTRY to by { Country(it.country) },
            ListGrouping.THEME to by { Theme(it.theme) },
            ListGrouping.COUNTRY_THEME to EffectiveList(
                ofUser + samples.groupBy { CountryTheme(it.country, it.theme) }.entries
                    .sortedWith(compareBy({ countries.indexOf(it.key.country) }, { themes.indexOf(it.key.theme) })).map { (it, of) -> EffectiveGroup(it, null, of.map { one -> one.channel }) },
                details, isCurrent, readAt, showsNumbers,
            ),
        ),
    )
}

/** [channels] with the channel of [number] standing for three qualities of it, the best first: `FHD`, `HD`, `SD`. */
internal fun withQualities(channels: Map<Channel, EffectiveChannel>, number: Int, source: String = "s"): Map<Channel, EffectiveChannel> {
    val channel = Channel(source, "$number")
    val its = channels.getValue(channel)
    val qualities = listOf("FHD", "HD", "SD").mapIndexed { rank, mark ->
        Variant(if (rank == 0) channel else Channel(source, "$number-$mark"), "${its.name} $mark", if (rank == 0) number else number + 100 * rank, true, mark)
    }
    return channels + (channel to its.copy(variants = qualities))
}

/** A guide that gives each channel its [programmes], whatever the window. */
internal fun guideOf(programmes: (Channel) -> List<ListedProgramme>): (Flow<GuideWindow>, String) -> Flow<GuideRows> =
    { shown, _ -> shown.map { window -> GuideRows(window, window.channels.map(programmes)) } }

/** A list of which nothing can be changed. */
internal val NOTHING_CHANGES = ListOrganizer(emptySet(), flowOf(emptyList())) { error("Nothing is offered") }

/** The line of the channel [name] in the list: the title over its programmes, or what is said of it elsewhere, is not one. */
internal fun channelRow(name: String): SemanticsMatcher = hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)

/** Whether a text of the screen, or what is read aloud of it, has [number] as a word of its own. */
internal fun ComposeTestRule.said(number: Int): Boolean {
    val word = Regex("(?<![\\d:])$number(?![\\d:])")
    return listOf(SemanticsProperties.Text, SemanticsProperties.ContentDescription).any { key ->
        onAllNodes(SemanticsMatcher.keyIsDefined(key), useUnmergedTree = true).fetchSemanticsNodes().any { node ->
            node.config[key].any { word.containsMatchIn(it.toString()) }
        }
    }
}
