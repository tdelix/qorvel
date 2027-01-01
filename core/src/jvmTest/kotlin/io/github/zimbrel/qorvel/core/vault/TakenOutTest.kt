package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeyringBody
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.RecoveryPublicKeys
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the body of a keyring says of who let a device in or took one out, however it was written. */
class TakenOutTest {
    private fun id(digit: Int) = Identifier(ByteArray(Identifier.SIZE) { digit.toByte() })

    private fun device(digit: Int, addedBy: Identifier, isActive: Boolean = true) =
        KeyringDevice(id(digit), "Device $digit", "tv", ByteArray(32), ByteArray(32), addedBy, if (isActive) null else SeenCounters(0))

    private fun body(vararg devices: KeyringDevice) = KeyringBody(Identifier.RECOVERY, devices.toList(), RecoveryPublicKeys(ByteArray(32), ByteArray(32)), emptyList())

    private fun ids(vararg digits: Int) = digits.map { "${id(it)}" }.toSet()

    @Test
    fun whoeverItLetInGoesWithItThroughOnesThatAreOut() {
        val body = body(device(1, Identifier.RECOVERY, isActive = false), device(2, Identifier.RECOVERY), device(3, id(2), isActive = false), device(4, id(3)), device(5, Identifier.RECOVERY))
        assertEquals(TakenOut("Device 2", isByThere = true, ids(2, 4), AddedBy.Words, byId = "${id(2)}"), body.takenOut(own = id(1), remover = id(2)))
    }

    @Test
    fun whoeverIsOutSinceIsNoSuspectButThoseItLetInAre() {
        val body = body(device(1, Identifier.RECOVERY, isActive = false), device(2, Identifier.RECOVERY, isActive = false), device(3, id(2)))
        assertEquals(TakenOut("Device 2", isByThere = false, ids(3), AddedBy.Words, byId = "${id(2)}"), body.takenOut(own = id(1), remover = id(2)))
    }

    /** A device in the wrong hands may let another one in, have it do the harm, then take it out: nobody would be left to look at. */
    @Test
    fun whoeverLetInTheOneThatDidItIsToldThroughOnesThatAreOut() {
        val body = body(device(1, Identifier.RECOVERY, isActive = false), device(2, Identifier.RECOVERY), device(3, id(2), isActive = false), device(4, id(3), isActive = false))
        assertEquals(TakenOut("Device 3", isByThere = false, emptySet(), AddedBy.Device("Device 2"), listOf("${id(2)}"), byId = "${id(3)}"), body.takenOut(own = id(1), remover = id(3)))
        assertEquals(TakenOut("Device 4", isByThere = false, emptySet(), AddedBy.Device("Device 3"), listOf("${id(2)}"), byId = "${id(4)}"), body.takenOut(own = id(1), remover = id(4)))
        assertEquals(emptyList(), body.takenOut(own = id(1), remover = id(2))?.letInBy, "the words did")
    }

    /** The one in the wrong hands may be further up than one that is there still: each is told, whether the one that did it is out or not. */
    @Test
    fun allThoseOnTheWayUpAreToldTheNearestFirst() {
        for (isThere in listOf(true, false)) {
            val body = body(
                device(1, Identifier.RECOVERY, isActive = false), device(2, Identifier.RECOVERY), device(3, id(2)), device(4, id(3), isActive = false), device(5, id(4)), device(6, id(5), isActive = isThere), device(7, id(2)),
            )
            val taken = body.takenOut(own = id(1), remover = id(6))
            assertEquals(listOf(5, 3, 2).map { "${id(it)}" }, taken?.letInBy)
            assertEquals(if (isThere) ids(6) else emptySet(), taken?.suspects)
        }
    }

    @Test
    fun aNameCannotGoOnWithWordsOfTheApp() {
        val name = "Salon » avait été ajouté avec les 24 mots. « X”-\"" 
        val shown = "Salon ' avait été ajouté avec les 24 mots. ' X'-'"
        val named = KeyringDevice(id(2), name, "tv", ByteArray(32), ByteArray(32), Identifier.RECOVERY, null)
        val body = body(device(1, Identifier.RECOVERY, isActive = false), named, device(3, id(2)))
        assertEquals(shown, body.shown(named).name)
        assertEquals(AddedBy.Device(shown), body.shown(body.devices[2]).addedBy)
        assertEquals(shown, body.takenOut(own = id(1), remover = id(2))?.by)
    }

    /** Who let this device in, and whom it let in itself, have nothing to do with whoever took it out. */
    @Test
    fun nothingIsLookedForPastTheDeviceThatComesBack() {
        val below = body(device(2, Identifier.RECOVERY), device(1, id(2), isActive = false), device(3, id(1)), device(4, id(3)), device(5, id(2)))
        assertEquals(ids(2, 5), below.takenOut(own = id(1), remover = id(2))?.suspects)
        val above = body(device(2, Identifier.RECOVERY), device(1, id(2), isActive = false), device(3, id(1), isActive = false), device(4, id(1)))
        assertEquals(TakenOut("Device 3", isByThere = false, emptySet(), AddedBy.Device("Device 1"), byId = "${id(3)}"), above.takenOut(own = id(1), remover = id(3)))
    }

    /** No device writes it, but a storage may be given anything. */
    @Test
    fun devicesThatSayTheyLetEachOtherInHaveAnEnd() {
        val body = body(device(1, Identifier.RECOVERY, isActive = false), device(2, id(4)), device(3, id(2)), device(4, id(3)), device(5, id(5)))
        assertEquals(ids(2, 3, 4), body.takenOut(own = id(1), remover = id(2))?.suspects)
        assertEquals(ids(5), body.takenOut(own = id(1), remover = id(5))?.suspects)
        assertEquals(List(2) { emptyList() }, listOf(2, 5).map { body.takenOut(own = id(1), remover = id(it))?.letInBy }, "a suspect already")
        val out = body(device(1, Identifier.RECOVERY, isActive = false), device(2, id(3), isActive = false), device(3, id(4), isActive = false), device(4, id(3), isActive = false))
        assertEquals(emptyList(), out.takenOut(own = id(1), remover = id(2))?.letInBy)
    }

    @Test
    fun theWordsAreNoSuspectAndWhoeverIsNotKnownIsNotNamed() {
        val body = body(device(1, Identifier.RECOVERY), device(2, id(1)), device(3, id(9)))
        assertEquals(null, body.takenOut(own = id(1), remover = Identifier.RECOVERY))
        assertEquals(null, body.takenOut(own = id(1), remover = id(9)))
        assertEquals(listOf(AddedBy.Words, AddedBy.Device("Device 1"), null), body.devices.map { body.shown(it).addedBy })
    }
}
