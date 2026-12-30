package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fictive values only. */
class GuideOffersTest {

    private fun offer(id: String, vararg names: String) = GuideOffer(GuideChannel("guide", id), names.toList(), host = null)

    private val offers = listOf(offer("zeta.fr", "Zeta"), offer("news24.be", "News 24", "N24"), offer("news.fr", "Les News"), offer("alpha.fr", "Alpha"))

    private fun List<GuideOffer>.ids() = map { it.channel.xmltvId }

    @Test
    fun thoseThatLookLikeTheChannelComeFirstThenTheOthersByName() {
        assertEquals(listOf("news24.be", "news.fr", "alpha.fr", "zeta.fr"), offers.lookingLike("BE| NEWS 24 HD").ids())
        assertEquals(listOf("alpha.fr", "news.fr", "news24.be", "zeta.fr"), offers.lookingLike("Nobody").ids())
    }

    @Test
    fun whatIsTypedIsLookedForInTheNamesAndTheId() {
        assertEquals(listOf("news24.be", "news.fr"), offers.named("néw").ids())
        assertEquals(listOf("news24.be"), offers.named("n24").ids())
        assertEquals(listOf("alpha.fr"), offers.named("alpha.fr").ids())
        assertEquals(listOf("news24.be"), offers.named("24 news").ids())
        assertEquals(emptyList(), offers.named("news zeta").ids())
        assertEquals(offers, offers.named("  ! "))
    }
}
