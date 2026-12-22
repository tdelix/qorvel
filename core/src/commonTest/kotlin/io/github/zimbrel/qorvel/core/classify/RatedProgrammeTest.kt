package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals

class RatedProgrammeTest {

    private fun isAbove(age: Int?, cap: Int, isOnAdultChannel: Boolean = false) = RatedProgramme(start = null, age, isOnAdultChannel).isAbove(cap)

    @Test
    fun aProgrammeIsAboveTheCapFromTheNextAgeOn() =
        assertEquals(listOf(false, false, true, true), listOf(0, 12, 13, 18).map { isAbove(age = it, cap = 12) })

    @Test
    fun aProgrammeWithoutARatingIsAboveAnyOnAnAdultChannelAlone() {
        for (cap in listOf(0, 12, 18)) assertEquals(listOf(false, true), listOf(false, true).map { isAbove(age = null, cap, isOnAdultChannel = it) })
        // Its rating has the last word.
        assertEquals(false, isAbove(age = 12, cap = 12, isOnAdultChannel = true))
    }
}
