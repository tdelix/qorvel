package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.capture
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.flowOf

/** The list of the channels at the widths of a phone, a tablet and a desktop window, from a source that is told: fictive values only. */
class ChannelListCaptureTest {
    private val now = Instant.fromEpochMilliseconds(1_797_069_600_000)
    private val clock = object : Clock { override fun now() = now }

    private fun channel(key: String) = Channel("s", key)

    private val groups = listOf(
        LiveGroup("g1", "France", listOf(LiveChannel(channel("1"), "Un", 1, hasReplay = true), LiveChannel(channel("2"), "Deux", 2), LiveChannel(channel("3"), "Trois", 3, hasReplay = true))),
        LiveGroup("g2", "Belgique", listOf(LiveChannel(channel("4"), "Quatre", 4))),
    )

    private fun source(all: List<LiveGroup>? = groups) = ChannelListSource(
        groups = { flowOf(all) },
        now = { if (it.key == "2") flowOf(null) else flowOf("Le journal") },
        programmes = {
            flowOf(
                listOf(
                    ListedProgramme(now - 90.minutes, now - 30.minutes, "Un film"),
                    ListedProgramme(now - 30.minutes, now + 30.minutes, "Le journal"),
                    ListedProgramme(now + 30.minutes, now + 90.minutes, null),
                ),
            )
        },
        clock = clock,
    )

    private fun shown(
        name: String, width: Int, height: Int = 640, state: ChannelListState<Channel> = ChannelListState(open = "g1"),
        fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, all: List<LiveGroup>? = groups, current: Channel? = channel("1"),
    ) = capture(name, width, height, fontScale, direction) {
        ChannelListScreen(source(all), current, {}, { _, _ -> }, {}, Modifier, HeldChannelList(state))
    }

    /** No channel plays: the group of the one that does opens by itself. */
    @Test fun groupsClosed360() = shown("list-closed-360", 360, state = ChannelListState(), current = null)

    @Test fun groupOpen360() = shown("list-open-360", 360)

    @Test fun programmes360() = shown("list-programmes-360", 360, state = ChannelListState(open = "g1", programmesOf = channel("1")))

    @Test fun programmesBeside840() = shown("list-programmes-840", 840, 520, ChannelListState(open = "g1", programmesOf = channel("1")))

    @Test fun programmes600() = shown("list-programmes-600", 600, state = ChannelListState(open = "g1", programmesOf = channel("3")))

    @Test fun allHidden360() = shown("list-hidden-360", 360, all = emptyList())

    @Test fun largeText360() = shown("list-open-360-text130", 360, fontScale = 1.3f)

    @Test fun rightToLeft360() = shown("list-open-360-rtl", 360, direction = LayoutDirection.Rtl)
}
