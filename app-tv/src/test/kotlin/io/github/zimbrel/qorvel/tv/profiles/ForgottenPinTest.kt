package io.github.zimbrel.qorvel.tv.profiles

import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration

/** Who can replace a forgotten PIN. Fictive values only. */
class ForgottenPinTest {

    private val parent = ViewerProfile("parent", "Parent", null)
    private val child = ViewerProfile("child", "Small", null, isChild = true, hasPin = true)
    private val sister = ViewerProfile("sister", "Sister", null, isChild = true, hasPin = true)
    private val other = ViewerProfile("other", "Other", null, hasPin = true)

    private fun way(of: ViewerProfile, current: ViewerProfile, vararg all: ViewerProfile): Any {
        val way = wayPast(of.id, current, all.toList()) { PinSource({ null }, { Duration.ZERO }) }
        return if (way is PinWay.Leaving) way.profiles.map { it.id } else way
    }

    @Test
    fun anAdultsProfileReplacesThatOfAnyOther() {
        listOf(child, other).forEach { assertEquals(PinWay.FromHere, way(it, parent, parent, child, other)) }
    }

    /** Another adult's one, with a PIN or not, can be used freely from there. */
    @Test
    fun itsOwnTakesAnotherAdults() {
        assertEquals(PinWay.FromAnother, way(other, other, parent, child, other))
        assertEquals(PinWay.None, way(other, other, child, sister, other))
    }

    /** One without a PIN would let the child out by itself. */
    @Test
    fun aChildsProfileIsLeftForAnAdultsThatHasAPinAlone() {
        assertEquals(listOf("other"), way(child, child, parent, child, sister, other))
        assertEquals(PinWay.None, way(child, child, parent, child, sister))
    }

    /** Asked for from a child's, whose own PIN was given: that one leads to any other adult's. */
    @Test
    fun thatOfAnAdultsIsReplacedFromAnyOtherAdults() {
        assertEquals(PinWay.FromAnother, way(other, child, parent, child, other))
        assertEquals(PinWay.None, way(other, child, child, sister, other))
        assertEquals(listOf("other"), way(parent.copy(hasPin = true), child, parent.copy(hasPin = true), child, other))
    }
}
