package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.epg.VariantProposal
import io.github.zimbrel.qorvel.core.epg.VariantReason
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a profile is told of the channels of several sources. Fictive values only. */
class SameChannelsTest {

    private val one = ListedSample(1, "Un", "FR", null)
    private val other = ListedSample(2, "Un HD", "FR", null, source = "t")
    private val third = ListedSample(3, "Un", "FR", null, source = "u")
    private val names = mapOf("s" to "Lumen", "t" to "Orage", "u" to "Brume")

    private fun told(vararg shown: ListedSample, variants: List<ChannelVariant> = emptyList(), proposals: List<VariantProposal>? = emptyList(), sources: Map<String, String> = names) =
        SameChannels(variants, sources).shownIn(listsOf(shown.toList(), channels = { if (one in shown) withQualities(it, 1) else it }).channels, proposals)

    private fun proposal(vararg of: ListedSample, accepted: List<Channel> = emptyList()) = VariantProposal(of.map { it.channel }, VariantReason.NAME, accepted)
    private fun accepted(vararg of: ListedSample) = ChannelVariant("v", of.map { it.channel })

    @Test
    fun aQuestionComesBeforeWhatIsKnown() {
        val all = told(one, other, third, variants = listOf(accepted(one, other)), proposals = listOf(proposal(one, other, third, accepted = listOf(one.channel, other.channel))))
        assertEquals(listOf(null, "v"), all.items.map { it.variant })
        assertEquals(1, all.asked)
        assertEquals("the one to answer about", "Brume", all.othersOf(one.channel))
        assertEquals("Lumen, Orage", all.othersOf(third.channel))
    }

    /** Neither its name nor where it is: it may be hidden, or for adults while they are locked. */
    @Test
    fun oneTheProfileDoesNotShowHasNoNameAndIsNoReserve() {
        val its = told(one, variants = listOf(accepted(one, other))).items.single()
        assertEquals(listOf("Un", null), its.members.map { it.name })
        assertEquals("still to be separated", "Orage", told(one, variants = listOf(accepted(one, other))).othersOf(one.channel))
        assertTrue(told(third, variants = listOf(accepted(one, other))).items.isEmpty())
        assertTrue("nor is it proposed", told(one, proposals = listOf(proposal(one, other))).items.isEmpty())
    }

    /** The proposals are those of the list just before: one of its channels was hidden, or locked, since. */
    @Test
    fun oneThatIsNoLongerShownIsNoLongerAskedAbout() {
        val two = listOf(proposal(one, other))
        assertEquals("Orage", told(one, other, proposals = two).othersOf(one.channel))
        val after = told(one, third, proposals = two)
        assertNull(after.othersOf(one.channel))
        assertEquals(0, after.asked)
        val three = told(one, third, proposals = listOf(proposal(one, other, third)))
        assertTrue("nor with the others it is one with", three.items.isEmpty())
    }

    @Test
    fun aQualityIsToldWithItsLine() {
        val quality = Channel("s", "1-HD")
        val all = told(one, other, variants = listOf(ChannelVariant("v", listOf(quality, other.channel))))
        assertEquals("Orage", all.othersOf(one.channel))
    }

    /** None is not said before it is known. */
    @Test
    fun whatIsLookedForIsNotNone() {
        val before = told(one, other, proposals = null)
        assertTrue(before.isSearching)
        assertNull(before.asked)
        val known = told(one, other, variants = listOf(accepted(one, other)), proposals = null)
        assertEquals("what was accepted is told meanwhile", listOf("v"), known.items.map { it.variant })
        assertNull(known.asked)
        assertEquals(0, told(one, other).asked)
        assertFalse(told(one, other).isSearching)
    }

    @Test
    fun oneSourceAloneHasNothing() {
        assertTrue(told(one, other, proposals = listOf(proposal(one, other)), sources = mapOf("s" to "Lumen")).items.isEmpty())
        assertNull(told(one, other).othersOf(one.channel))
    }
}
