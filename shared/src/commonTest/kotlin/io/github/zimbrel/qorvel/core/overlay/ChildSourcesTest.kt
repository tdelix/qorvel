package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals

/** What a child is shown of a source beside the cases of spec/sync/merge-v1.json: a mark that is not written as it is to be, and what depends on the device that reads it. */
class ChildSourcesTest {
    private fun field(record: String, field: String, value: Any?, at: Long) = OverlayField(
        record, field,
        when (value) {
            null -> OverlayValue.Cleared
            is Int -> OverlayValue.Integer(value.toLong())
            else -> OverlayValue.Text(value as String)
        },
        if (at == 0L) Hlc(0, 0, "") else Hlc(at, 0, "a"),
    )

    private fun answer(source: String, value: Any?, at: Long, child: String = "P") = field("child_sources/$child", "allowed/$source", value, at)

    private fun mark(value: Any?, at: Long = 0, child: String = "P") = field("child_sources/$child", "sources_set", value, at)

    private fun merged(staying: String, gone: String, at: Long) = field("source_twins/$staying", "merged/$gone", 1, at)

    /** With a list for each source, unless [isListPerSource] says otherwise, on a device that held [before]. */
    private fun access(source: String, vararg said: OverlayField, before: HeldBefore? = null, isListPerSource: Boolean = true) =
        ChildSources.of(said.asList()).accessOf("P", source, before, isListPerSource)

    private val held = HeldBefore(setOf("P"), setOf("S"))

    @Test
    fun aMarkThatIsNotWrittenAsItIsToBeNamesNothing() {
        for (mark in listOf(mark(null, 5), mark(null), mark(1, 5), mark(1), mark("S", 5), mark("S/T", 5))) {
            assertEquals(ChildAccess.WAITING, access("S", mark, before = held), "$mark")
            assertEquals(ChildAccess.WAITING, access("S", mark, isListPerSource = false), "$mark, without a list for each source")
            assertEquals(ChildAccess.SHOWN, access("S", mark, answer("S", 1, 6)), "$mark, and a yes")
        }
        assertEquals(ChildAccess.SHOWN, access("a/b", mark("S/a%2Fb")))
    }

    @Test
    fun anAnswerThatThisVersionDoesNotKnowIsANoAndOneThatWasClearedIsNone() {
        for (unknown in listOf(2, -1, "1", "")) assertEquals(ChildAccess.REFUSED, access("S", mark("S"), answer("S", unknown, 1)), "$unknown")
        assertEquals(ChildAccess.SHOWN, access("S", mark("S"), answer("S", null, 1)))
        assertEquals(ChildAccess.WAITING, access("S", mark("T"), answer("S", null, 1)))
    }

    @Test
    fun aChildThatNobodySettledSeesWhatThisDeviceHadBefore() {
        assertEquals(ChildAccess.SHOWN, access("S", before = held))
        assertEquals(ChildAccess.WAITING, access("T", before = held))
        assertEquals(ChildAccess.WAITING, access("S", before = HeldBefore(setOf("Q"), setOf("S"))))
        assertEquals(ChildAccess.REFUSED, access("S", answer("S", 0, 1), before = held))
        assertEquals(ChildAccess.SHOWN, access("T", merged("T", "S", 1), before = held))
    }

    /** As long as there is no page to answer on, nobody is to be shut out; what was answered elsewhere holds all the same. */
    @Test
    fun withoutAListForEachSourceOnlyWhatWasAnsweredCloses() {
        fun access(vararg said: OverlayField) = access("S", *said, isListPerSource = false)
        assertEquals(ChildAccess.SHOWN, access())
        assertEquals(ChildAccess.REFUSED, access(answer("S", 0, 1)))
        assertEquals(ChildAccess.WAITING, access(mark("T")))
        val twin = field("profile_twins/P", "merged/Q", 1, 9)
        assertEquals(ChildAccess.WAITING, access(twin, mark("T", child = "Q")))
        assertEquals(ChildAccess.SHOWN, access(twin, mark("S", child = "Q")))
    }

    /** Every other profile that was settled is to have it: one that did not hear of it says nothing for it. */
    @Test
    fun aProfileThatTookTwoOthersSeesWhatBothSaw() {
        val twins = arrayOf(field("profile_twins/P", "merged/Q", 1, 9), field("profile_twins/P", "merged/R", 1, 9))
        assertEquals(ChildAccess.SHOWN, access("S", *twins, mark("S", child = "Q"), mark("", 2, child = "R"), answer("S", 1, 2, child = "R")))
        assertEquals(ChildAccess.WAITING, access("S", *twins, mark("S", child = "Q"), mark("", 2, child = "R")))
    }

    /** It comes back under another name, with what tells what it was. */
    @Test
    fun aSourceThatIsBroughtBackIsAnsweredAsItWas() {
        assertEquals(ChildAccess.REFUSED, access("N", mark("T"), answer("T", 0, 1), merged("N", "T", 5)))
        assertEquals(ChildAccess.SHOWN, access("N", mark(""), answer("T", 1, 1), merged("N", "T", 5)))
        assertEquals(ChildAccess.REFUSED, access("N", mark("S"), answer("A", 0, 1), answer("S", 1, 2), merged("S", "A", 3), merged("N", "S", 5)))
    }

    /** What a former version left of a snapshot: the refusals of the profile that went, and nothing that tells where. */
    @Test
    fun aRefusalOfAProfileThatAFormerVersionMergedHolds() {
        assertEquals(ChildAccess.REFUSED, access("S", mark("S"), answer("S", 0, 1, child = "Q"), field("profile_twins/P", "merged/Q", 1, 5)))
    }

    @Test
    fun whatWasMergedInACircleIsReadToItsEnd() {
        assertEquals(ChildAccess.REFUSED, access("S", answer("T", 0, 1), merged("S", "T", 2), merged("T", "S", 3)))
    }
}
