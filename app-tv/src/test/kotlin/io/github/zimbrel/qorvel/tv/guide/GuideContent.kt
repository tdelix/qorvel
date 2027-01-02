package io.github.zimbrel.qorvel.tv.guide

import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/** 20:41 in Paris, on the minute: the programmes of an evening are counted from there. */
private val MINUTE = Instant.fromEpochSeconds(SAMPLE_TIME.epochSeconds / 60 * 60)

/** [title] from [from] to [to], in minutes from 20:41. */
internal fun listed(from: Int, to: Int, title: String?) = ListedProgramme(MINUTE + from.minutes, MINUTE + to.minutes, title)

/** Programmes that follow each other from 18:30 on: each with its title and its length in minutes. */
private fun evening(vararg programmes: Pair<String, Int>): List<ListedProgramme> {
    var at = -131
    return programmes.map { (title, length) -> listed(at, at + length, title).also { at += length } }
}

/** Fictive channels of a list, and what their guide has for this evening. Number 21 has no guide, 22 has a hole from 20:30 to 21:30. */
internal object GuideSamples {
    val channels = listOf(
        ListedSample(1, "Canal Meuse", "BE", null, replayDays = 7), ListedSample(2, "Bruxelles Info", "BE", "news", replayDays = 7),
        ListedSample(3, "Arena 1", "BE", "sport", replayDays = 7), ListedSample(4, "Arena 2", "BE", "sport"), ListedSample(5, "Lagune Kids", "BE", "kids"),
        ListedSample(11, "Hexa", "FR", null, replayDays = 7), ListedSample(12, "Info 24", "FR", "news", replayDays = 7), ListedSample(13, "Stade+", "FR", "sport"),
        ListedSample(14, "Ciné Rive", "FR", "movies", replayDays = 7), ListedSample(15, "Doc Atlas", "FR", "documentary", replayDays = 7),
        ListedSample(21, "Albion One", "GB", null), ListedSample(22, "Albion News", "GB", "news"), ListedSample(23, "Pitch TV", "GB", "sport", replayDays = 3),
    )

    private val programmes = mapOf(
        1 to evening("Le 18 h 30" to 60, "Questions pour tous" to 90, "Le Grand Soir" to 150, "La Nuit du jazz" to 120),
        2 to evening("Météo" to 120, "Le Point éco" to 30, "Grand Reportage" to 30, "Le Débat" to 90, "Le Journal" to 60),
        3 to evening("Avant-match" to 60, "Rugby : le Tournoi" to 120, "Le Mag du foot" to 45, "Formule 1 : essais" to 60, "Fléchettes" to 60),
        4 to evening("Avant-match" to 90, "Football : Liège – Gand" to 120, "Les réactions" to 60, "Résumés du jour" to 60),
        5 to evening("Les Petits Curieux" to 90, "Mila et le dragon" to 120, "Cache-cache" to 45, "La Bande à Pixel" to 60),
        11 to evening("Cuisine à quatre" to 120, "Le Quiz du soir" to 30, "Les Voisins" to 30, "Questions de famille" to 90, "Variétés du samedi" to 120),
        12 to evening("Le 19 h" to 90, "Le Journal" to 60, "Le Grand Débat" to 60, "Face à face" to 45, "Météo" to 15, "Édition de la nuit" to 120),
        13 to evening("Cyclisme : le critérium" to 60, "Basket : Euroligue" to 60, "Rugby : le Tournoi" to 30, "Le Mag du foot" to 90, "Formule 1 : essais" to 120),
        14 to evening("Minuit à Lisbonne" to 90, "Orbitale" to 120, "Course contre la nuit" to 45, "Le Cartographe" to 120),
        15 to evening("Océans profonds" to 120, "La Route du sel" to 30, "Volcans" to 30, "Villes fantômes" to 90, "Les Alpes vues du ciel" to 60),
        22 to listOf(listed(-131, -11, "The Afternoon"), listed(49, 139, "The Late News")),
        23 to evening("A very long match" to 600),
    )

    fun programmesOf(channel: Channel): List<ListedProgramme> = programmes[channel.key.toIntOrNull()].orEmpty()

    fun channel(number: Int): Channel = channels.single { it.number == number }.channel

    const val SUMMARY = "Divertissement en famille, en direct du studio."
}

/** A guide that has [programmesOf] each channel, at once, and again at each of its [changes]. */
internal fun guideSource(
    level: RenderLevel = RenderLevel.STANDARD,
    clock: Clock = object : Clock { override fun now() = SAMPLE_TIME },
    summary: String? = GuideSamples.SUMMARY,
    asked: (Channel, Instant) -> Unit = { _, _ -> },
    reminders: ReminderSource = ReminderSource.NONE,
    levels: Flow<RenderLevel> = flowOf(level),
    logos: suspend () -> LogoLoader = { FakeLogoLoader() },
    organizer: ListOrganizer? = null,
    changes: Flow<Any?> = flowOf(null),
    logoUrl: suspend (Channel) -> String? = { null },
    programmesOf: (Channel) -> List<ListedProgramme> = GuideSamples::programmesOf,
) = GuideSource(
    windows = { shown, _ -> combine(shown, changes) { window, _ -> GuideRows(window, window.channels.map(programmesOf)) } },
    programme = { channel, start, _ ->
        asked(channel, start)
        programmesOf(channel).firstOrNull { it.start == start }?.let { ShownProgramme(it.start, it.stop, it.title, summary, emptyList()) }
    },
    logoUrl, logos, clock, renderLevel = levels, reminders,
    organizer = organizer ?: ListOrganizer(emptySet(), emptyFlow()) { CompletableDeferred(GestureEnd.Failed) },
)
