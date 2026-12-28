package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.VaultMember
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a try that came to nothing leaves to the next one: `a` was taken out, `b` went with it, and `c` was taken out by itself. Both came by `a`. */
class DevicePlacesTest {
    private val devices = listOf("a", "b", "c").map { VaultDevice(it, it, "tv") }
    private val members = listOf("a" to null, "b" to "a", "c" to "a").map { (id, by) -> VaultMember(id, id, "tv", isActive = true, isThisOne = false, addedBy = by) }
    private val all = setOf("a", "b", "c")
    private val places = DevicePlaces()

    private fun proposed(from: DevicesFrom = DevicesFrom.STORAGE, returning: Set<String> = emptySet(), members: List<VaultMember> = this.members, outSince: Set<String> = emptySet()) = places.propose(
        devices, from, returning, leaving = all, answered = all, cameBy = setOf("b", "c"), members = members, outSince = outSince, along = setOf("b"),
    )

    @Test
    fun theOneThatWentAlongStaysWithWhoeverLetItInAndNotTheOther() {
        proposed()
        assertEquals(all to setOf("b"), places.without to places.along)
        assertEquals(setOf("b", "c"), places.guests)
        places.answer(devices[0], isKept = true)
        assertEquals(setOf("c") to emptySet(), places.without to places.along)
        assertEquals(emptySet(), places.guests, "nobody is out that let them in")
    }

    /** It leaves for a reason of its own now. */
    @Test
    fun oneThatIsBackInTheListDoesNotStayWithAnother() {
        proposed(returning = setOf("b"))
        places.answer(devices[0], isKept = true)
        assertEquals(setOf("b", "c"), places.without)
    }

    /** Nothing was said of it, and there each device is answered for. */
    @Test
    fun oneThatWentAlongIsAskedAboutWhereNothingIsProposed() {
        proposed(DevicesFrom.SPOILED_STORAGE)
        assertEquals(setOf("b"), places.unanswered)
        places.answer(devices[0], isKept = true)
        assertEquals(setOf("b", "c"), places.without)
    }

    @Test
    fun oneThatCameByADeviceThatIsOutForGoodStaysOut() {
        proposed(members = members.map { it.copy(addedBy = "z".takeIf { _ -> it.id == "b" }) } + VaultMember("z", "z", "tv", isActive = false, isThisOne = false, addedBy = null), outSince = setOf("z"))
        places.answer(devices[0], isKept = true)
        assertEquals(setOf("b", "c"), places.without)
        assertEquals(setOf("b"), places.guests)
    }
}
