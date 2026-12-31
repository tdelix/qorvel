package io.github.zimbrel.qorvel.core.vault

import kotlin.test.Test
import kotlin.test.assertEquals

class PlacesChosenTest {
    private val chosen = PlacesChosen("one", shown = setOf("a", "b"), leaving = setOf("a"))

    @Test
    fun theSameDevicesOfTheSameVaultNeedNoOtherAnswer() {
        assertEquals(setOf("a"), chosen.leavingAmong("one", setOf("b", "a")))
        assertEquals(setOf("a"), chosen.answeredAmong("one", setOf("b", "a")))
    }

    /** They are still to lose their place, but the user is to say so. */
    @Test
    fun aDeviceThatCameOrWentHasTheUserAskedAgain() {
        for (devices in listOf(setOf("a", "b", "c"), setOf("a"), setOf("a", "c"))) {
            assertEquals(setOf("a"), chosen.leavingAmong("one", devices))
            assertEquals(emptySet(), chosen.answeredAmong("one", devices))
        }
    }

    @Test
    fun anotherVaultThatHasTheSameDevicesIsNotConcerned() {
        assertEquals(emptySet(), chosen.leavingAmong("two", setOf("a", "b")))
        assertEquals(emptySet(), chosen.answeredAmong("two", setOf("a", "b")))
    }
}
