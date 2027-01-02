package io.github.zimbrel.qorvel.ui.guide

import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.ui.live.withRecent
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * A list as a provider delivers one: several countries, a region, a group of the provider, names too long, one missing, channels no guide
 * covers. The channels are numbered from [firstNumber] on. Every name and title is made up.
 */
internal class SampleGuide(channelsInFirstGroup: Int = NAMES.size, firstNumber: Int = 1, qualityOfTheSecond: Channel? = null, recent: List<Int> = emptyList(), hasReplay: Boolean = true, val now: Instant = Instant.parse("2026-12-23T19:47:00Z")) {
    val clock = object : Clock { override fun now() = this@SampleGuide.now }

    fun channel(index: Int) = Channel("s", "$index")

    private val first = List(channelsInFirstGroup) { channel(it) }

    private val others = List(8) { channel(10_000 + it) }

    private val details = (first + others).mapIndexed { index, it ->
        val name = NAMES.getOrNull(index) ?: "Chaîne $index"
        it to EffectiveChannel(name, firstNumber + index, CountryTheme("FR", "general"), hasReplay = hasReplay && index % 3 == 0, replayDays = null,
            variants = qualityOfTheSecond?.takeIf { index == 1 }?.let { other -> listOf(channel(1), other).map { Variant(it, name, 2, false, null) } }.orEmpty(),
        )
    }.toMap()

    val list = EffectiveList(
        listOf(
            EffectiveGroup(OrderContainer.Favourites, null, first.take(3)),
            EffectiveGroup(Country("FR"), null, first),
            EffectiveGroup(Country("BE"), null, others.take(3)),
            EffectiveGroup(CountryTheme("BE", "news"), null, others.take(2)),
            EffectiveGroup(ProviderGroup("s", "g1"), "Bouquet du fournisseur au nom bien trop long pour une ligne", others.drop(3)),
            EffectiveGroup(ProviderGroup("s", "g2"), "", others.drop(6)),
            EffectiveGroup(Country("LATAM"), null, others.drop(4)),
            EffectiveGroup(Country(null), null, others.drop(7)),
        ),
        details, isCurrent = true, TimeSource.Monotonic.markNow(), showsNumbers = false,
    ).withRecent(recent.map(::channel))

    fun source(onWindow: (GuideWindow) -> Unit = {}, hasGuide: Boolean = true, reminders: ReminderSource = ReminderSource.NONE, time: Flow<Instant> = flowOf(now)) = GuideSource(
        list = { flowOf(list) },
        windows = { shown -> shown.map { window -> onWindow(window); GuideRows(window, window.channels.map { if (hasGuide) rowOf(it, window) else emptyList() }) } },
        programme = { channel, start -> rowOf(channel, GuideWindow(listOf(channel), start, start + 1.minutes)).firstOrNull { it.start == start }?.let { ShownProgramme(it.start, it.stop, it.title, SUMMARY, listOf("Magazine")) } },
        now = time,
        clock = clock,
        reminders = reminders,
    )

    /** A schedule that repeats, shifted from a channel to the next, from the day it begins; before it, the nearest one alone. */
    private fun rowOf(channel: Channel, window: GuideWindow): List<ListedProgramme> {
        val index = channel.key.toInt()
        if (index % 7 == 4) return emptyList()
        val origin = Instant.parse("2026-12-20T00:00:00Z") + (index % 4 * 15).minutes
        val all = generateSequence(0) { it + 1 }.map { turn ->
            val at = origin + (CYCLE * (turn / TITLES.size)).minutes + LENGTHS.take(turn % TITLES.size).sum().minutes
            ListedProgramme(at, at + LENGTHS[turn % TITLES.size].minutes, TITLES[(turn + index) % TITLES.size])
        }
        return all.dropWhile { it.stop < window.from - 1.hours }.takeWhile { it.start < window.until + 1.hours }.toList().ifEmpty { listOf(all.first()) }
    }

    companion object {
        val NAMES = listOf("Hexa", "Info 24", "Stade+", "Chaîne nationale des territoires et de la mer", "Azur Littoral", "", "Écran Sept HD", "Mila", "Nord", "Boréal", "Studio Un", "Rétro")
        private val TITLES = listOf("Le Journal", "La Grande Évasion du chat", null, "Rugby : le Tournoi", "Météo", "Marées hautes")
        private val LENGTHS = listOf(30, 95, 45, 110, 10, 70)
        private val CYCLE = LENGTHS.sum()
        private val SUMMARY = "Résumé fictif : ce qu’il faut savoir avant de regarder. ".repeat(6).trim()
    }
}
