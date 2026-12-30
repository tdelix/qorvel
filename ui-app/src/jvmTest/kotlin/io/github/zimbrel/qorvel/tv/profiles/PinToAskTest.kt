package io.github.zimbrel.qorvel.tv.profiles

import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import kotlin.test.Test
import kotlin.test.assertEquals

/** The same rule under the profiles of the TV is `PinsAskedTest`. Fictive values only. */
class PinToAskTest {
    private val child = profile("mia", isChild = true, hasPin = true)
    private val adult = profile("anna", hasPin = true)
    private val open = profile("paul")

    private fun profile(id: String, isChild: Boolean = false, hasPin: Boolean = false, cap: Int? = null) =
        ViewerProfile(id, id, uiLanguage = null, isChild = isChild, hasPin = hasPin, ratingCap = cap)

    /** All the PINs asked for, each being given. */
    private fun asked(wanted: Wanted, current: ViewerProfile, all: List<ViewerProfile> = listOf(child, adult, open)): List<String> {
        val given = mutableListOf<String>()
        while (true) given += (pinToAsk(wanted, current, all, given.toSet()) ?: return given).id
    }

    private fun wantedOf(profile: ViewerProfile) = listOf(
        Wanted.Use(profile.id), Wanted.Rename(profile), Wanted.Add(isChild = false), Wanted.Add(isChild = true),
        Wanted.GivePin(profile), Wanted.Cap(profile), Wanted.Delete(profile), Wanted.ClearPin(profile),
    )

    @Test
    fun aChildIsAskedForItsPinFirstWhateverItWants() {
        wantedOf(open).forEach { assertEquals(listOf("mia"), asked(it, child), "$it") }
        wantedOf(child).forEach { assertEquals(listOf("mia"), asked(it, child), "$it, once") }
        assertEquals(listOf("mia", "anna"), asked(Wanted.Delete(adult), child))
        assertEquals(listOf("mia", "anna"), asked(Wanted.ClearPin(adult), child))
    }

    @Test
    fun anAdultWithoutAPinIsAskedForNoneButThatOfTheOneToChange() {
        wantedOf(open).forEach { assertEquals(emptyList(), asked(it, open), "$it") }
        wantedOf(adult).take(6).forEach { assertEquals(emptyList(), asked(it, open), "$it") }
        wantedOf(adult).drop(6).forEach { assertEquals(listOf("anna"), asked(it, open), "$it") }
    }

    @Test
    fun anAdultWithAPinIsAskedForItToGiveOne() {
        assertEquals(listOf("anna"), asked(Wanted.GivePin(open), adult))
        assertEquals(listOf("anna"), asked(Wanted.GivePin(adult), adult))
        listOf(Wanted.Use("paul"), Wanted.Rename(adult), Wanted.Add(isChild = true), Wanted.Cap(open), Wanted.Delete(open))
            .forEach { assertEquals(emptyList(), asked(it, adult), "$it") }
    }

    @Test
    fun aCapIsChangedWithThePinOfItsOwnProfileAlone() {
        val capped = profile("anna", hasPin = true, cap = 12)
        val other = profile("paul", hasPin = true, cap = 12)
        assertEquals(listOf("anna"), asked(Wanted.Cap(capped), capped, listOf(capped, other)))
        assertEquals(emptyList(), asked(Wanted.Cap(other), capped, listOf(capped, other)))
        assertEquals(emptyList(), asked(Wanted.Cap(adult), adult), "without one yet")
    }

    @Test
    fun aPinGivenSinceTheProfileWasShownCounts() {
        val since = profile("paul", hasPin = true)
        assertEquals(listOf("paul"), asked(Wanted.Delete(open), adult, listOf(adult, since)))
        assertEquals(listOf("paul"), asked(Wanted.GivePin(adult), open, listOf(adult, since)))
    }

    /** Asked who watches as the app opens. */
    @Test
    fun whoWatchesGivesThePinOfAnAdultKeptOrChosenAndThatOfTheChildLeft() {
        val all = listOf(child, adult, open)
        fun asked(wanted: ViewerProfile, current: ViewerProfile) = pinToWatch(wanted, current, all)?.id
        assertEquals("anna", asked(adult, adult), "kept")
        assertEquals("anna", asked(adult, open))
        assertEquals("anna", asked(adult, child), "its own leaves the child's")
        assertEquals("mia", asked(open, child))
        assertEquals(null, asked(child, child), "kept")
        assertEquals(null, asked(child, adult))
        assertEquals(null, asked(open, adult))
        assertEquals("paul", pinToWatch(open, open, listOf(profile("paul", hasPin = true)))?.id, "given since")
    }

    /** The profile of the child who watched was deleted elsewhere. */
    @Test
    fun withNoProfileInUseOnlyAnAdultWithAPinIsAskedForIt() {
        val all = listOf(child, adult, open)
        assertEquals(listOf(null, "anna", null), all.map { pinToWatch(it, null, all)?.id })
    }

    /** There is nobody whose screens could give another PIN. */
    @Test
    fun withNoProfileInUseAForgottenPinIsPassedByAnotherAdult() {
        val pin = { _: String -> error("not asked for") }
        val second = profile("lou", hasPin = true)
        assertEquals(listOf(second), (wayPast("anna", null, listOf(child, adult, open, second), pin) as PinWay.Leaving).profiles)
        assertEquals(PinWay.FromAnother, wayPast("anna", null, listOf(child, adult, open), pin))
        assertEquals(PinWay.None, wayPast("anna", null, listOf(child, adult), pin))
    }
}
