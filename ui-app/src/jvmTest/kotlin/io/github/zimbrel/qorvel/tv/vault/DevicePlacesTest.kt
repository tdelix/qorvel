package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_device_cut
import io.github.zimbrel.qorvel.resources.vault_device_guest
import io.github.zimbrel.qorvel.resources.vault_device_maybe_cut
import io.github.zimbrel.qorvel.resources.vault_device_put_back_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back_let_in
import io.github.zimbrel.qorvel.resources.vault_device_put_back_by_remover
import io.github.zimbrel.qorvel.resources.vault_device_put_back_remover
import io.github.zimbrel.qorvel.resources.vault_devices_cut
import io.github.zimbrel.qorvel.resources.vault_devices_maybe_cut_after
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    /** The user kept it by its name, then took out the one that let it in: it neither goes nor stays unsaid. */
    @Test
    fun aSuspectThatWasKeptIsAskedAboutAgainOnceWhoeverLetItInIsTakenOut() {
        places.propose(devices, DevicesFrom.STORAGE, suspects = setOf("b"), members = members)
        places.keep("b")
        assertFalse(places.asksFirst())
        places.answer(devices[0], isKept = false)
        assertEquals(setOf("a", "c") to mapOf("b" to setOf(Doubt.SUSPECT)), places.without to places.confirmed)
        assertTrue(places.asksFirst())
        assertEquals("b" to listOf(Res.string.vault_device_put_back_by_remover, Res.string.vault_device_put_back_guest), places.toConfirm?.id to places.whyAsked(devices[1]))
        places.answer(devices[1], isKept = true)
        assertFalse(places.asksFirst())
        assertEquals(mapOf("b" to setOf(Doubt.SUSPECT, Doubt.GUEST)), places.confirmed)
    }

    /** Told as it is kept, and as it is asked about: with its place and no access, it exchanges nothing. */
    @Test
    fun oneThatTheStorageRefusesIsToBeAddedAgainOnceItIsKept() {
        places.propose(devices, DevicesFrom.STORAGE, leaving = setOf("a", "c"), cut = setOf("a", "c"), returning = setOf("c"), members = members)
        assertEquals(listOf(false, false, false), devices.map(places::isToAddAgain))
        assertEquals(emptyList(), places.toAddAgain(devices))
        places.answer(devices[0], isKept = true)
        assertEquals(listOf(true, false, false), devices.map(places::isToAddAgain))
        places.answer(devices[2], isKept = true)
        assertEquals(Res.string.vault_device_cut, places.whyAsked(devices[2]).last())
        places.answer(devices[2], isKept = true)
        assertEquals(listOf(Said(Res.string.vault_devices_cut, "a, c")), places.toAddAgain(devices))
    }

    /** `a` had let in `b`, which had let in `c`: that `c` stays though `a` is out says nothing of it once `b` is out too. */
    @Test
    fun aGuestThatWasKeptForOneIsAskedAboutOnceTheNextOneIsOut() {
        val chain = listOf("a" to null, "b" to "a", "c" to "b").map { (id, by) -> VaultMember(id, id, "tv", isActive = true, isThisOne = false, addedBy = by) }
        places.propose(devices, DevicesFrom.STORAGE, members = chain)
        places.answer(devices[0], isKept = false)
        for (guest in listOf(devices[1], devices[2])) repeat(2) { places.answer(guest, isKept = true) }
        assertFalse(places.asksFirst())
        places.answer(devices[1], isKept = false)
        assertEquals(setOf("a", "b"), places.without)
        assertEquals(null, places.agreed(), "there is a question first")
        assertEquals("c" to listOf(Res.string.vault_device_put_back_guest), places.toConfirm?.id to places.whyAsked(devices[2]))
        places.answer(devices[2], isKept = true)
        assertEquals(setOf("a", "b") to mapOf("c" to setOf(Doubt.GUEST)), places.agreed()?.let { it.without to it.confirmed })
    }

    /** The storage was asked, and did not say whether it refuses it. */
    @Test
    fun oneThatTheStorageMayRefuseIsSaidToBeInDoubt() {
        places.propose(devices, DevicesFrom.STORAGE, leaving = setOf("a", "c"), cut = setOf("a"), mayBeCut = setOf("c"), returning = setOf("c"), members = members)
        assertEquals(listOf(null, null, null), devices.map(places::accessOf))
        places.answer(devices[0], isKept = true)
        places.answer(devices[2], isKept = true)
        assertEquals(Res.string.vault_device_maybe_cut, places.whyAsked(devices[2]).last())
        places.answer(devices[2], isKept = true)
        assertEquals(listOf(Res.string.vault_device_cut, null, Res.string.vault_device_maybe_cut), devices.map(places::accessOf))
        assertEquals(listOf(Said(Res.string.vault_devices_cut, "a"), Said(Res.string.vault_devices_maybe_cut_after, "c")), places.toAddAgain(devices))
    }

    /** The user kept it as one that was let in by whoever took the device out: that it did so itself since is news. */
    @Test
    fun aDeviceThatWasKeptAsAGuestIsAskedAboutOnceItTookThisOneOut() {
        val kept = { remover: String, doubt: Doubt ->
            places.propose(devices, DevicesFrom.STORAGE, suspects = setOf("a", "b"), confirmed = mapOf("a" to setOf(doubt), "b" to setOf(Doubt.SUSPECT)), remover = remover)
        }
        kept("a", Doubt.SUSPECT)
        assertTrue(places.asksFirst())
        assertEquals("a" to listOf(Res.string.vault_device_put_back_remover), places.toConfirm?.id to places.whyAsked(devices[0]))
        places.answer(devices[0], isKept = true)
        assertFalse(places.asksFirst())
        assertEquals(setOf(Doubt.REMOVER), places.confirmed["a"])
        kept("a", Doubt.REMOVER)
        assertFalse(places.asksFirst())
        kept("c", Doubt.REMOVER)
        assertEquals(listOf(Res.string.vault_device_put_back_by_remover), places.whyAsked(devices[0]))
        assertTrue(places.asksFirst())
    }

    @Test
    fun whoeverLetInTheOneThatTookThisDeviceOutIsAskedAboutAgainOnceItsOwnSponsorIsOut() {
        val byB = VaultDevice("d", "d", "tv")
        places.propose(devices + byB, DevicesFrom.STORAGE, suspects = setOf("d"), letInBy = listOf("b", "a"), members = members + VaultMember("d", "d", "tv", isActive = true, isThisOne = false, addedBy = "b"))
        assertTrue(places.asksFirst())
        assertEquals("b" to listOf(Res.string.vault_device_put_back_let_in), places.toConfirm?.id to places.whyAsked(devices[1]))
        places.answer(devices[1], isKept = true)
        assertEquals("a", places.toConfirm?.id, "the next one follows")
        places.answer(devices[0], isKept = false)
        assertEquals("b", places.toConfirm?.id)
        assertEquals(listOf(Res.string.vault_device_put_back_guest, Res.string.vault_device_put_back_let_in), places.whyAsked(devices[1]))
        assertFalse("b" in places.without)
        places.answer(devices[1], isKept = false)
        assertFalse(places.asksFirst())
        assertEquals(setOf("a", "b", "c", "d"), places.without)
    }

    /** It is out for as long as the user does not say otherwise, and the user took nobody out. */
    @Test
    fun thoseThatCameByOneThatIsOnlyProposedToLeaveAreNotSaidToHaveComeByOneThatTheUserTookOut() {
        places.propose(devices, DevicesFrom.STORAGE, suspects = all, members = members)
        assertEquals(emptySet(), places.guests)
        assertEquals(listOf(Res.string.vault_device_put_back_by_remover), places.whyAsked(devices[1]))
        places.answer(devices[0], isKept = true)
        places.answer(devices[0], isKept = false)
        assertEquals(setOf("b", "c"), places.guests, "it is said now")
    }

    /** That one was out already, as this device knew. */
    @Test
    fun thoseThatCameByOneThatIsBackAreToldOfWithoutAQuestion() {
        places.propose(devices, DevicesFrom.STORAGE, returning = setOf("a"), suspects = setOf("b"), members = members)
        assertEquals(setOf("b", "c") to emptySet(), places.broughtIn to places.guests)
        assertEquals(listOf(Res.string.vault_device_put_back_by_remover, Res.string.vault_device_guest), places.whyAsked(devices[1]))
        assertFalse(places.asksFirst())
    }

    /** The yes was said of something else. */
    @Test
    fun aDeviceThatWasKeptIsAskedAboutOnceWhoeverLetItInIsBack() {
        places.propose(devices, DevicesFrom.STORAGE, returning = setOf("a"), suspects = setOf("b"), members = members, confirmed = mapOf("b" to setOf(Doubt.SUSPECT)))
        assertTrue(places.asksFirst())
        assertEquals("b", places.toConfirm?.id)
        places.answer(devices[1], isKept = true)
        assertFalse(places.asksFirst())
    }

    /** What the user agreed to by going on is told to the next try as what it was. */
    @Test
    fun oneThatWasOnlyProposedToLeaveIsNotTakenForOneThatTheUserTookOutByTheNextTry() {
        places.propose(devices, DevicesFrom.STORAGE, returning = setOf("a"), members = members)
        assertEquals(setOf("a") to setOf("a"), places.without to places.along)
        places.propose(devices, DevicesFrom.STORAGE, returning = setOf("a"), leaving = setOf("a"), along = setOf("a"), members = members)
        assertEquals(setOf("a") to emptySet(), places.without to places.guests)
    }

    /** It was kept by a former try: what is news of it is asked, and it does not leave unsaid. */
    @Test
    fun aDeviceThatWasKeptForAnotherReasonIsAskedAboutBeforeAnythingGoesOn() {
        places.propose(devices, DevicesFrom.STORAGE, suspects = setOf("b"), members = members, confirmed = mapOf("b" to setOf(Doubt.GUEST)))
        assertEquals(emptySet(), places.without)
        assertTrue(places.asksFirst())
        assertEquals("b", places.toConfirm?.id)
    }

    @Test
    fun whoeverLetInTheOneThatTookThisDeviceOutIsAskedAboutForThatReasonToo() {
        val kept = { doubt: Doubt -> places.propose(devices, DevicesFrom.STORAGE, letInBy = listOf("a"), confirmed = mapOf("a" to setOf(doubt))) }
        kept(Doubt.LET_IN_BY)
        assertFalse(places.asksFirst())
        kept(Doubt.GUEST)
        assertTrue(places.asksFirst())
        assertEquals("a", places.toConfirm?.id)
    }

    /** It keeps its place still: that the user says so again is no answer to what was not asked. */
    @Test
    fun aDeviceThatIsSaidToStayAgainIsAskedAboutFirst() {
        places.propose(devices, DevicesFrom.STORAGE, letInBy = listOf("a"))
        places.answer(devices[0], isKept = true)
        assertEquals("a" to emptyMap(), places.toConfirm?.id to places.confirmed)
    }

    private fun DevicePlaces.keep(id: String) {
        val device = devices.single { it.id == id }
        answer(device, isKept = true)
        assertEquals(device, toConfirm)
        answer(device, isKept = true)
    }

    @Test
    fun oneThatCameByADeviceThatIsOutForGoodStaysOut() {
        proposed(members = members.map { it.copy(addedBy = "z".takeIf { _ -> it.id == "b" }) } + VaultMember("z", "z", "tv", isActive = false, isThisOne = false, addedBy = null), outSince = setOf("z"))
        places.answer(devices[0], isKept = true)
        assertEquals(setOf("b", "c"), places.without)
        assertEquals(setOf("b"), places.guests)
    }
}
