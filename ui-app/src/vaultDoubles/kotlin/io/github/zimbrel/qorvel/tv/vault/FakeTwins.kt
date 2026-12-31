package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.TwinAccess
import io.github.zimbrel.qorvel.core.sync.TwinMerge
import io.github.zimbrel.qorvel.core.sync.TwinProfiles
import io.github.zimbrel.qorvel.core.sync.TwinSources
import io.github.zimbrel.qorvel.core.sync.Twins
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** What a household has twice, [pairs], each gone once it is decided of; a merge ends as [ends] says, one after the other, then well. [calls] is what was asked, in order. */
internal class FakeTwins(vararg pairs: TwinPair, private val lockedBy: String? = null) : HouseholdTwins {
    var pairs: List<TwinPair>? = pairs.toList()
    val ends = ArrayDeque<TwinMerge?>()
    val calls = mutableListOf<String>()

    /** Of the next merges, which end when the test says so. */
    var held: CompletableDeferred<TwinMerge?>? = null

    override val areThere = flowOf(true)

    /** Whether they are still to be told of, and how many times they were. */
    override val toTell = MutableStateFlow(false)
    var told = 0

    override fun told() {
        told++
    }

    override suspend fun find(): FoundTwins? = pairs?.let { FoundTwins(it, lockedBy) }

    override fun merge(twins: Twins, access: TwinAccess?, passes: Collection<PinPass>) = decide("merge ${twins.goneId} into ${twins.keptId}" + access?.let { " $it" }.orEmpty(), twins)

    override fun keepBoth(twins: Twins, passes: Collection<PinPass>) = decide("keep ${twins.keptId} and ${twins.goneId}", twins)

    private fun decide(call: String, twins: Twins): CompletableDeferred<TwinMerge?> {
        calls += call
        held?.let { return it }
        val end = if (ends.isEmpty()) TwinMerge.DONE else ends.removeFirst()
        if (end == TwinMerge.DONE || end == TwinMerge.NOT_TWINS) pairs = pairs?.filter { it.twins != twins }
        return CompletableDeferred(end)
    }

    override fun pin(profileId: String) = PinSource(attempt = { null }, waitLeft = { Duration.ZERO })

    companion object {
        private val MARCH = Instant.parse("2026-03-12T19:05:00Z")
        val JULY = Instant.parse("2026-07-14T08:30:00Z")

        fun sources(kept: String = "Panneau", gone: String = "Panneau du salon", goneAt: Instant = JULY, isBySerial: Boolean = false) =
            TwinPair(TwinSources("one", "two"), Twin("one", kept, MARCH), Twin("two", gone, goneAt), isBySerial)

        fun profiles(name: String = "Léa", hasPin: Boolean = false) =
            TwinPair(TwinProfiles("first", "second"), Twin("first", name, MARCH), Twin("second", name, JULY, hasPin))
    }
}
