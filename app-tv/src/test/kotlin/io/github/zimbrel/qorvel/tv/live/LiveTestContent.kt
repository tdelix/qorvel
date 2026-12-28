package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** 20:41 in Paris, when the sample programmes are on air. */
internal val SAMPLE_TIME = Instant.parse("2026-07-10T18:41:20Z")
internal const val SAMPLE_ZONE = "Europe/Paris"

/** The programmes of the sample channel, number 11. */
internal val SAMPLE_ON_AIR = OnAir(
    guideChannel = "hexa.fr",
    current = programme(from = -11, to = 19, "Le Quiz du soir", "Divertissement en famille, en direct du studio."),
    next = listOf(programme(from = 19, to = 49, "Les Voisins"), programme(from = 49, to = 79, "Questions pour tous")),
)

internal val SAMPLE_CHANNEL = EffectiveChannel("Hexa", 11, CountryTheme("FR", null), hasReplay = true, replayDays = 7)

/** [SAMPLE_CHANNEL] as the line of three qualities, [line] standing for its best: the qualities have their own channel and number. */
internal fun sampleQualities(line: Channel, marks: List<String?> = listOf("FHD", "HD", "SD")): EffectiveChannel = SAMPLE_CHANNEL.copy(
    variants = marks.mapIndexed { rank, mark ->
        Variant(if (rank == 0) line else Channel(line.sourceId, "${line.key}-$rank"), listOfNotNull("Hexa", mark).joinToString(" "), 11 + 100 * rank, true, mark)
    },
)

/** [from] and [to] in minutes from 20:41, [to] null without an end. */
internal fun programme(from: Int, to: Int?, title: String?, summary: String? = null, categories: List<String> = emptyList()): ShownProgramme {
    val minute = Instant.fromEpochSeconds(SAMPLE_TIME.epochSeconds / 60 * 60)
    return ShownProgramme(minute + from.minutes, to?.let { minute + it.minutes }, title, summary, categories)
}

/** For a screen whose history is not looked at. */
internal val NOTHING_WATCHED = WatchedChannels(emptyFlow()) { _, _ -> }

/** As if the PIN of [profileId] was given: the app only gets one from the PIN itself. */
internal fun passOf(profileId: String): PinPass = PinPass::class.java.getDeclaredConstructor(String::class.java).newInstance(profileId)

/** What a PIN never tells the app. */
private fun Pin.typed() = Pin::class.java.getDeclaredField("digits").apply { isAccessible = true }.get(this)

/** A cap of 12 years over a channel that shows [rated] in turn, its PIN being 4711. */
internal fun capOf(rated: Flow<RatedProgramme>) = RatingCap(
    "child", age = 12, rated = { _, _ -> rated },
    PinSource(attempt = { if (it.typed() == "4711") PinAttempt.Right(passOf("child")) else PinAttempt.Wrong(Duration.ZERO) }, waitLeft = { Duration.ZERO }),
)
