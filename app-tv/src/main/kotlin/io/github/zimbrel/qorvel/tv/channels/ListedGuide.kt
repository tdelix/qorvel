package io.github.zimbrel.qorvel.tv.channels

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.catchup.canReplay
import io.github.zimbrel.qorvel.core.catchup.replayFrom
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.tv.guide.GuideProgramme
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/**
 * Reads what the rows show beside their name, once the remote rests: through a list that scrolls, nothing is asked for rows that
 * are already gone. What was read last is kept, to be shown at once when its row comes back.
 */
@Stable
internal class RowReads(
    private val onAirOf: (channel: Channel, language: String) -> Flow<OnAir>,
    private val logoUrlOf: suspend (channel: Channel) -> String?,
) {
    private val moves = MutableStateFlow(0)
    private val rests = MutableStateFlow(true)
    private val onAir = LruCache<Channel, OnAir>(KEPT)

    /** The last read, of a channel that may no longer be the selected one. */
    var last: Pair<Channel, OnAir>? by mutableStateOf(null)
        private set

    private class Address(val url: String?)

    /** Those of one list: another one may have other logos. */
    @Stable
    class Logos {
        private val addresses = LruCache<Channel, Address>(KEPT)

        fun cached(channel: Channel): String? = addresses[channel]?.url

        suspend fun read(channel: Channel, read: suspend () -> String?): String? = (addresses[channel] ?: Address(read()).also { addresses.put(channel, it) }).url
    }

    /** To be called at each key that moves the list. */
    fun onMove() {
        rests.value = false
        moves.value++
    }

    /** Tells when the remote rests, until cancelled. */
    suspend fun run(): Unit = moves.collectLatest {
        if (it > 0) delay(RESTS_AFTER)
        rests.value = true
    }

    suspend fun awaitRest() {
        rests.first { it }
    }

    /** What [channel] shows, null until it is known. */
    @Composable
    fun onAir(channel: Channel, language: String): State<OnAir?> = produceState(remember(channel, language) { onAir[channel] }, channel, language) {
        awaitRest()
        onAirOf(channel, language).collect {
            onAir.put(channel, it)
            last = channel to it
            value = it
        }
    }

    @Composable
    fun logoUrl(channel: Channel, logos: Logos): State<String?> = produceState(remember(channel) { logos.cached(channel) }, channel, logos) {
        awaitRest()
        value = logos.read(channel) { logoUrlOf(channel) }
    }

    private companion object {
        /** Several screens of rows. */
        const val KEPT = 64

        /** Longer than between two repeats of a key held down. */
        val RESTS_AFTER = 150.milliseconds
    }
}

/** The programmes read for [channel], as the reducer and the column take them. Those [gone] from its guide keep their line until their time. */
internal class ReadProgrammes(val channel: Channel, private val details: EffectiveChannel?, read: List<ListedProgramme>, gone: List<ListedProgramme> = emptyList()) {
    private val lost = gone.map { it.start }.toSet() - read.map { it.start }.toSet()
    private val programmes = if (lost.isEmpty()) read else (read + gone.filter { it.start in lost }).distinctBy { it.start }.sortedBy { it.start }
    private val times = programmes.map { GuideProgramme(it.start.toEpochMilliseconds(), it.stop.toEpochMilliseconds()) }
    private val byStart = programmes.associateBy { it.start.toEpochMilliseconds() }

    private fun replayFrom(now: Instant): Instant? = details?.let { replayFrom(it.hasReplay, it.replayDays, now) }

    /** What was read at [time], which has to last for some of it to be seen. */
    fun of(time: GuideProgramme): ListedProgramme? = byStart[time.start]?.takeIf { it.stop > it.start }

    fun at(now: Instant) = ChannelProgrammes(if (lost.isEmpty()) times else times.filter { time -> Instant.fromEpochMilliseconds(time.start).let { it > now || it !in lost } }, replayFrom(now)?.toEpochMilliseconds())

    /** What the column shows at [now]: at most [size] programmes around the selected one. */
    fun shown(state: ChannelListState<Channel>, now: Instant, size: Int): ShownProgrammes {
        val known = at(now)
        val listed = known.listed(now.toEpochMilliseconds())
        val selected = known.selectedBy(state, now.toEpochMilliseconds())
        val oldest = replayFrom(now)
        val window = windowOf(listed.size, listed.indexOf(selected).coerceAtLeast(0), size)
        // Where programmes overlap, one alone is on air.
        val onAir = listed.lastOrNull { now.toEpochMilliseconds() in it.start until it.end }
        return ShownProgrammes(
            listed.slice(window).map { time ->
                val programme = byStart.getValue(time.start)
                val kind = when {
                    time == onAir -> ProgrammeKind.ON_AIR
                    canReplay(programme.start, programme.stop, oldest, now) -> ProgrammeKind.REPLAYABLE
                    programme.stop <= now -> ProgrammeKind.OVER
                    else -> ProgrammeKind.TO_COME
                }
                ShownProgrammes.Line(programme, kind, isSelected = time == selected)
            },
        )
    }
}

internal enum class ProgrammeKind { REPLAYABLE, OVER, ON_AIR, TO_COME }

internal data class ShownProgrammes(val lines: List<Line>) {
    data class Line(val programme: ListedProgramme, val kind: ProgrammeKind, val isSelected: Boolean)
}
