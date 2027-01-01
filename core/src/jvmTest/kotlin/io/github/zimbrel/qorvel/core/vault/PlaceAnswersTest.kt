package io.github.zimbrel.qorvel.core.vault

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaceAnswersTest {
    /** Each device with the one that let it in, `me` being this one, and those that are out in capitals. */
    private fun members(vararg devices: Pair<String, String?>) =
        devices.map { (id, by) -> VaultMember(id, id, "tv", isActive = id.first().isLowerCase(), isThisOne = id == "me", addedBy = by) }

    private val chain = members("x" to null, "a" to "x", "b" to "a", "other" to null)

    private fun PlaceAnswers.out(device: String, among: List<VaultMember> = chain, outSince: Set<String> = emptySet()) = answered(among, outSince, device, isKept = false, doubts = emptySet())

    private fun PlaceAnswers.kept(device: String, isConfirmed: Boolean = false, outSince: Set<String> = emptySet()) = answered(chain, outSince, device, isKept = true, doubts = if (isConfirmed) setOf(Doubt.GUEST) else emptySet())

    @Test
    fun allThatItLetInGoWithItAndComeBackWithIt() {
        val out = PlaceAnswers().out("x")
        assertEquals(setOf("x", "a", "b"), out.without)
        assertEquals(setOf("a", "b"), out.along)
        assertEquals(PlaceAnswers(), out.kept("x"))
    }

    @Test
    fun theOneThatWasConfirmedStays() {
        val confirmed = PlaceAnswers().out("x").kept("a", isConfirmed = true)
        assertEquals(setOf("x", "b"), confirmed.without, "whoever that one let in owes its place to the first all the same")
        assertEquals(setOf("x", "b"), confirmed.kept("x").out("x").without)
        assertEquals(setOf("a", "b"), confirmed.takenAlong(chain, emptySet()), "still said to have come by it")
        assertEquals(setOf("x", "a", "b"), confirmed.out("a").without, "but it goes by a no of its own")
    }

    @Test
    fun aYesForOneThatLetItInIsNoneForTheNext() {
        val kept = PlaceAnswers().out("a").kept("b", isConfirmed = true)
        assertEquals(setOf(Doubt.GUEST), kept.kept("a").out("a").confirmed["b"], "the same one")
        val next = kept.out("x")
        assertEquals(setOf("x", "a") to emptySet(), next.without to next.confirmed["b"])
        assertEquals(setOf(Doubt.GUEST), next.kept("b", isConfirmed = true).kept("a").out("a").confirmed["b"])
    }

    /** What it was kept for is not what is news of it: it neither goes unsaid nor is said to have been asked about. */
    @Test
    fun oneThatWasConfirmedForAnotherReasonDoesNotGoWithWhoeverLetItIn() {
        val out = PlaceAnswers().answered(chain, emptySet(), "a", isKept = true, doubts = setOf(Doubt.LET_IN_BY)).out("x")
        assertEquals(setOf("x", "b") to mapOf("a" to setOf(Doubt.LET_IN_BY)), out.without to out.confirmed)
    }

    @Test
    fun oneThatWasTakenOutByItselfDoesNotComeBackWithAnother() {
        assertEquals(setOf("a", "b"), PlaceAnswers().out("a").out("x").kept("x").without)
        assertEquals(setOf("b"), PlaceAnswers().out("x").out("b").kept("x").without)
    }

    @Test
    fun oneThatGoesByTwoWaysComesBackOnceBothStay() {
        val both = PlaceAnswers().out("x").out("a")
        assertEquals(setOf("a", "b"), both.kept("x").without)
        assertEquals(emptySet(), both.kept("x").kept("a").without)
        assertEquals(setOf("a", "b"), both.kept("x", outSince = setOf("x")).without, "the one that let it in is out for good")
    }

    @Test
    fun nothingIsLookedForPastThisDevice() {
        val behind = members("x" to null, "me" to "x", "a" to "me", "B" to "x", "c" to "B")
        assertEquals(setOf("x", "c"), PlaceAnswers().out("x", behind).without, "through one that is out, but not through this one")
    }

    /** All are out for the only reason that the list is old: the user said nothing yet. */
    @Test
    fun whoeverIsOutUnsaidTakesNobodyAlong() {
        val all = setOf("x", "a", "b", "other")
        val old = PlaceAnswers(without = all, unsaid = all)
        assertEquals(emptySet(), old.takenAlong(chain, emptySet()))
        assertEquals(setOf("x", "b", "other"), old.kept("a").without)
        assertEquals(all, old.kept("a").out("x").without)
        assertEquals(setOf("a", "b"), old.kept("a").out("x").takenAlong(chain, emptySet()))
    }
}
