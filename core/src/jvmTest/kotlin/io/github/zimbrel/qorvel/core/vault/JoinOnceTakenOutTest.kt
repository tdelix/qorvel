package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.sync.CutOffDevices
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.PHONE
import io.github.zimbrel.qorvel.core.sync.PendingRemovals
import io.github.zimbrel.qorvel.core.sync.TakenOutHere
import io.github.zimbrel.qorvel.core.sync.rig.RigVault
import io.github.zimbrel.qorvel.core.sync.rig.makeVaultOn
import io.github.zimbrel.qorvel.syncclient.HttpSyncStore
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The 24 words against the real server, on a device that another one took out of the vault. Fictive words and tokens only. */
internal class JoinOnceTakenOutTest : WordsOnServer() {
    /** A television that made the vault, a tablet of the same home, and a phone in the wrong hands that let two more in, the second one by the first. */
    private inner class Household(val tv: JournalBench, val made: RigVault, val phone: JournalBench, val phoneToken: String, val first: JournalBench, val second: JournalBench) {
        /** Whoever has the token of a device may put there what another one signed. */
        suspend fun put(by: JournalBench, change: suspend (Keyring) -> ByteArray?) {
            val next = by.household.open()!!.use { assertNotNull(change(it.keyring)) }
            val store = HttpSyncStore(client, base, made.vault, phoneToken)
            assertTrue(store.swapKeyring(store.keyring().version, next))
        }

        suspend fun takeOut(by: JournalBench, gone: JournalBench) = put(by) { by.household.without(setOf(gone.household.nameOf(gone.device)), it) }

        val names get() = listOf(phone, first, second).map { it.household.deviceName }.toSet()
    }

    private suspend fun household(): Household {
        val tv = device(DEVICE, "Living room")
        val made = tv.makeVaultOn(client, base)
        assertIs<JoinOutcome.Done>(read(tablet(), made.words).joinWithout())
        val phone = device(PHONE, "Phone")
        val token = assertIs<JoinOutcome.Done>(read(phone, made.words).use { it.join(DeviceDescription("Phone", "android"), emptySet()) }).deviceToken
        val home = Household(tv, made, phone, token, device("00000000-0000-4000-8000-0000000000e5", "Office"), device("00000000-0000-4000-8000-0000000000f6", "Attic"))
        phone.admit(home.first)
        home.put(phone) { it.bytes }
        home.first.admit(home.second)
        home.put(home.first) { it.bytes }
        for (device in listOf(phone, home.first)) {
            val last = HttpSyncStore(client, base, made.vault, token).keyring()
            if (device.household.open()!!.use { it.keyring.version } < last.version) device.accept(last.value, device.household.open()!!.use { it.keyring.epoch })
        }
        return home
    }

    @Test
    fun whoeverTookThisDeviceOutLosesItsPlaceWithAllItLetIn() = run {
        val home = household()
        home.takeOut(by = home.phone, gone = home.tv)
        val found = read(home.tv, home.made.words, isInPlace = true)
        assertEquals(DevicesFrom.STORAGE, found.from)
        assertEquals(TakenOut("Phone", isByThere = true, home.names, AddedBy.Words, byId = home.phone.household.deviceName), found.takenOut)
        assertEquals(home.names, found.leaving)
        assertEquals(listOf(AddedBy.Words, AddedBy.Words, AddedBy.Device("Phone"), AddedBy.Device("Bedroom")), found.devices.map { it.addedBy })
        assertIs<JoinOutcome.Done>(found.use { it.join(DeviceDescription("Living room", "android-tv")) })
        assertEquals(2, home.tv.household.members().count { it.isActive }, "the tablet and this device")
    }

    @Test
    fun theUserKeepsThoseThatItKnows() = run {
        val home = household()
        home.takeOut(by = home.phone, gone = home.tv)
        assertIs<JoinOutcome.Done>(read(home.tv, home.made.words, isInPlace = true).use { it.join(DeviceDescription("Living room", "android-tv"), emptySet()) })
        assertEquals(5, home.tv.household.members().count { it.isActive })
    }

    @Test
    fun whoeverIsOutSinceIsNamedAndThoseItLetInLoseTheirPlace() = run {
        val home = household()
        home.takeOut(by = home.phone, gone = home.tv)
        val last = HttpSyncStore(client, base, home.made.vault, home.phoneToken).keyring()
        home.first.accept(last.value, home.first.household.open()!!.use { it.keyring.epoch + 1 })
        home.takeOut(by = home.first, gone = home.phone)
        read(home.tv, home.made.words, isInPlace = true).use {
            assertEquals(TakenOut("Phone", isByThere = false, home.names - home.phone.household.deviceName, AddedBy.Words, byId = home.phone.household.deviceName), it.takenOut)
            assertEquals(it.takenOut?.suspects, it.leaving)
        }
    }

    /** The device that did it is out, and let nobody in: the one that is behind it keeps its place, and the user is told. */
    @Test
    fun whoeverHidesBehindAnotherDeviceIsToldWithoutLosingItsPlace() = run {
        val home = household()
        home.takeOut(by = home.first, gone = home.tv)
        val last = HttpSyncStore(client, base, home.made.vault, home.phoneToken).keyring()
        home.phone.accept(last.value, home.phone.household.open()!!.use { it.keyring.epoch + 1 })
        home.put(home.phone) { home.phone.household.without(listOf(home.first, home.second).map { gone -> gone.household.nameOf(gone.device) }.toSet(), it) }
        read(home.tv, home.made.words, isInPlace = true).use {
            assertEquals(TakenOut("Bedroom", isByThere = false, emptySet(), AddedBy.Device("Phone"), listOf(home.phone.household.deviceName), byId = home.first.household.deviceName), it.takenOut)
            assertEquals(emptySet(), it.leaving)
        }
    }

    /** The storage does not answer once the user said who is to leave. */
    private val cut = object : RecoveryStorage by real {
        override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray): KeptDevices = throw IOException("cut")
    }

    private suspend fun Household.isLeft(by: JournalBench, vararg gone: JournalBench) = assertEquals(
        JoinOutcome.Refused(RestoreOutcome.OTHERS_MAY_BE_OUT),
        read(by, made.words, cut).use { it.join(DeviceDescription("Kitchen", "android-tv"), gone.map { one -> one.household.deviceName }.toSet()) },
    )

    /** Whoever had it may still read the vault by those that it let in, whoever took it out in the end. */
    @Test
    fun thoseThatADeviceLetInAreAskedAboutOnceSomebodyElseTookItOutBeforeTheUserCould() = run {
        val home = household()
        val kitchen = device("00000000-0000-4000-8000-0000000000a7", "Kitchen")
        home.isLeft(kitchen, home.phone)
        home.takeOut(by = home.first, gone = home.phone)
        val guests = home.names - home.phone.household.deviceName
        read(kitchen, home.made.words).use {
            assertEquals(guests to guests, it.cameBy to it.leaving)
            assertEquals(emptySet(), it.chosen)
        }

        // Another try that comes to nothing forgets neither the one that is out nor what was said of its guests.
        val (first, second) = listOf(home.first, home.second).map { it.household.deviceName }
        read(kitchen, home.made.words, cut).use { it.join(DeviceDescription("Kitchen", "android-tv"), setOf(second), mapOf(first to setOf(Doubt.GUEST))) }
        read(kitchen, home.made.words).use { assertEquals(setOf(second), it.leaving) }
        assertFailsWith<IOException>("nobody is cut off") { read(kitchen, home.made.words, cut).use { it.join(DeviceDescription("Kitchen", "android-tv"), emptySet(), guests.associateWith { setOf(Doubt.GUEST) }) } }
        read(kitchen, home.made.words).use { assertEquals(emptySet(), it.leaving, "each was said to stay") }
    }

    /** The user may have been asked about it in the very list where the other one was taken out. */
    @Test
    fun oneThatWasSaidToStayInTheSameListIsNotAskedAboutByTheNextTry() = run {
        val home = household()
        val kitchen = device("00000000-0000-4000-8000-0000000000a7", "Kitchen")
        val (phone, first, second) = listOf(home.phone, home.first, home.second).map { it.household.deviceName }
        read(kitchen, home.made.words, cut).use {
            assertEquals(mapOf(first to phone, second to first), it.members.filter { one -> one.id in setOf(first, second) }.associate { one -> one.id to one.addedBy })
            it.join(DeviceDescription("Kitchen", "android-tv"), setOf(phone, first), confirmed = mapOf(second to setOf(Doubt.GUEST)))
        }
        read(kitchen, home.made.words).use { assertEquals(setOf(phone, first), it.leaving) }
    }

    /** Nobody leaves by that try: what was confirmed is all that there is to remember of it. */
    @Test
    fun aSuspectThatWasSaidToStayIsNotToLeaveByTheNextTry() = run {
        val home = household()
        home.takeOut(by = home.phone, gone = home.tv)
        val (phone, first, second) = listOf(home.phone, home.first, home.second).map { it.household.deviceName }
        read(home.tv, home.made.words, cut, isInPlace = true).use {
            assertEquals(home.names, it.leaving)
            assertFailsWith<IOException>("nobody is cut off") { it.join(DeviceDescription("Living room", "android-tv"), emptySet(), confirmed = mapOf(phone to setOf(Doubt.REMOVER), first to setOf(Doubt.SUSPECT))) }
        }
        read(home.tv, home.made.words, isInPlace = true).use { assertEquals(home.names to setOf(second), it.takenOut?.suspects to it.leaving) }
    }

    /** Whoever let it in was taken out, and the user kept it: that it took this device out since is news. */
    @Test
    fun aGuestThatWasSaidToStayIsAskedAboutAgainOnceItIsASuspect() = run {
        val home = household()
        val (phone, first, second) = listOf(home.phone, home.first, home.second).map { it.household.deviceName }
        home.takeOut(by = home.phone, gone = home.tv)
        fun kept(vararg doubts: Doubt) = listOf(phone, first, second).associateWith { doubts.toSet() }
        suspend fun saying(confirmed: Confirmed) {
            read(home.tv, home.made.words, cut, isInPlace = true).use { assertFailsWith<IOException> { it.join(DeviceDescription("Living room", "android-tv"), emptySet(), confirmed) } }
        }
        saying(kept(Doubt.GUEST))
        read(home.tv, home.made.words, isInPlace = true).use { assertEquals(home.names, it.leaving) }
        // The phone did not come by the one that took this device out: it is that one.
        saying(kept(Doubt.GUEST, Doubt.SUSPECT))
        read(home.tv, home.made.words, isInPlace = true).use { assertEquals(setOf(phone), it.leaving) }
        val told = kept(Doubt.GUEST, Doubt.SUSPECT) + (phone to setOf(Doubt.REMOVER))
        saying(told)
        read(home.tv, home.made.words, isInPlace = true).use { assertEquals(emptySet<String>() to told, it.leaving to it.formerChoice?.confirmed) }
        // As a note was before it told why: nothing says what the answer was about.
        home.tv.driver.execute(null, "UPDATE device_setting SET value = replace(replace(value, ':kept=GUEST,SUSPECT', ':kept'), ':kept=REMOVER', ':kept') WHERE key = 'vault_join_leaving'", 0)
        read(home.tv, home.made.words, isInPlace = true).use { assertEquals(home.names, it.leaving) }
    }

    /** Nobody said that it is to go: those that it let in are not told of as the guests of one that the user took out. */
    @Test
    fun whoeverWasOnlyProposedToLeaveHasNobodyAskedAbout() = run {
        val home = household()
        val kitchen = device("00000000-0000-4000-8000-0000000000a7", "Kitchen")
        val phone = home.phone.household.deviceName
        read(kitchen, home.made.words, cut).use { it.join(DeviceDescription("Kitchen", "android-tv"), setOf(phone), along = setOf(phone)) }
        read(kitchen, home.made.words).use { assertEquals(emptySet<String>() to setOf(phone), it.cameBy to it.leaving) }
    }

    /** For them to stay with it, should the user think better of it. */
    @Test
    fun whoeverWasToGoAlongWithAnotherOneIsToldApartAtTheNextTry() = run {
        val home = household()
        val kitchen = device("00000000-0000-4000-8000-0000000000a7", "Kitchen")
        val (phone, first, second) = listOf(home.phone, home.first, home.second).map { it.household.deviceName }
        read(kitchen, home.made.words, cut).use { it.join(DeviceDescription("Kitchen", "android-tv"), setOf(phone, first, second), along = setOf(first)) }
        read(kitchen, home.made.words).use {
            assertEquals(home.names, it.leaving)
            assertEquals(home.names to setOf(first), it.formerChoice?.leaving to it.formerChoice?.along)
        }
    }

    /** Nothing was said of them: they are to go with it, should it be taken out after all. */
    @Test
    fun thoseThatStayWithAnotherOneAreNotNotedAsSaidToStay() = run {
        val home = household()
        val kitchen = device("00000000-0000-4000-8000-0000000000a7", "Kitchen")
        val (phone, first, second) = listOf(home.phone, home.first, home.second).map { it.household.deviceName }
        read(kitchen, home.made.words, cut).use { it.join(DeviceDescription("Kitchen", "android-tv"), setOf(phone, first, second), along = setOf(first, second)) }
        assertFailsWith<IOException>("nobody is cut off") { read(kitchen, home.made.words, cut).use { it.join(DeviceDescription("Kitchen", "android-tv"), emptySet()) } }
        read(kitchen, home.made.words).use { assertEquals(emptySet<String>() to emptyMap(), it.leaving to it.formerChoice?.confirmed.orEmpty()) }
    }

    @Test
    fun oneThatStaysOnceTheUserThoughtBetterOfItHasNobodyAskedAbout() = run {
        val home = household()
        val kitchen = device("00000000-0000-4000-8000-0000000000a7", "Kitchen")
        home.isLeft(kitchen, home.phone)
        read(kitchen, home.made.words).use { assertEquals(home.names, it.leaving, "it is there still, and so are they") }
        home.isLeft(kitchen, home.second)
        read(kitchen, home.made.words).use { assertEquals(setOf(home.second.household.deviceName), it.leaving) }
    }

    /** The storage refused the phone, then did not answer: whoever keeps it at the next try is told. */
    @Test
    fun oneThatAFormerTryCutOffIsSaidToBeSo() = run {
        val home = household()
        val kitchen = device("00000000-0000-4000-8000-0000000000a7", "Kitchen")
        val phone = home.phone.household.deviceName
        val changed = object : RecoveryStorage by real {
            override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray) = KeptDevices.Changed
        }
        suspend fun joining(storage: RecoveryStorage, vararg gone: String) = read(kitchen, home.made.words, storage).use { it.join(DeviceDescription("Kitchen", "android-tv"), gone.toSet()) }
        joining(changed, phone)
        read(kitchen, home.made.words).use { assertEquals(emptySet(), it.cut + it.mayBeCut, "nobody was cut off") }

        val absent = object : RecoveryStorage by real {
            override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray): KeptDevices = throw IOException("cut")
        }
        assertEquals(JoinOutcome.Refused(RestoreOutcome.OTHERS_MAY_BE_OUT), joining(absent, phone))
        read(kitchen, home.made.words).use { assertEquals(emptySet<String>() to setOf(phone), it.cut to it.mayBeCut, "it may have done so") }

        val silent = object : RecoveryStorage by real {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean = throw IOException("cut")
        }
        assertEquals(JoinOutcome.Refused(RestoreOutcome.OTHERS_OUT), joining(silent, phone))
        read(kitchen, home.made.words).use { assertEquals(setOf(phone) to emptySet(), it.cut to it.mayBeCut) }
        assertIs<JoinOutcome.Done>(joining(real))
        assertEquals(setOf(phone), CutOffDevices(kitchen.database, clock).of(home.made.vault))
    }

    /** It goes with the place that this device lost: the words are its last chance. */
    @Test
    fun thoseThatWereToLeaveBeforeThisDeviceLostItsPlaceAreProposedTo() = run {
        val home = household()
        val (phone, first, second) = listOf(home.phone, home.first, home.second).map { it.household.deviceName }
        val removals = PendingRemovals(home.tv.database, clock, Dispatchers.IO)
        removals.add(setOf(home.phone.household.nameOf(home.phone.device)))
        home.takeOut(by = home.first, gone = home.tv)
        read(home.tv, home.made.words, isInPlace = true).use {
            assertEquals(setOf(phone), it.wanted)
            assertEquals(setOf(phone) to setOf(first, second), it.chosen to it.cameBy)
            assertEquals(home.names, it.leaving)
        }
        // Kept by a try that came to nothing, it is not proposed to any more.
        read(home.tv, home.made.words, cut, isInPlace = true).use { runCatching { it.join(DeviceDescription("Living room", "android-tv"), setOf(second), mapOf(phone to setOf(Doubt.LET_IN_BY), first to setOf(Doubt.REMOVER))) } }
        read(home.tv, home.made.words, isInPlace = true).use {
            assertEquals(emptySet<String>() to setOf(second), it.wanted to it.leaving)
            assertIs<JoinOutcome.Done>(it.join(DeviceDescription("Living room", "android-tv"), setOf(phone), mapOf(second to setOf(Doubt.GUEST))))
        }
        assertEquals(emptySet(), removals.current())
        assertEquals(mapOf(phone to setOf(second)), TakenOutHere(home.tv.database, clock).of(home.made.vault), "the user is asked about the other one")
    }

    /** The phone had let the first one in, which had let in the second: a yes for one of them is none for the other. */
    @Test
    fun aGuestThatWasKeptForOneIsAskedAboutForTheNext() = run {
        val home = household()
        val (phone, first, second) = listOf(home.phone, home.first, home.second).map { it.household.deviceName }
        val takenOut = TakenOutHere(home.tv.database, clock)
        home.takeOut(by = home.first, gone = home.tv)
        suspend fun answers() = read(home.tv, home.made.words, isInPlace = true).use { it.formerChoice?.confirmed.orEmpty() to it.cameBy - it.wanted }
        PendingRemovals(home.tv.database, clock, Dispatchers.IO).add(setOf(home.phone.household.nameOf(home.phone.device)))
        takenOut.note(home.made.vault, setOf(phone))
        takenOut.answer(home.made.vault, mapOf(phone to setOf(first, second)))
        assertEquals(mapOf(first to setOf(Doubt.GUEST), second to setOf(Doubt.GUEST)) to emptySet(), answers())

        PendingRemovals(home.tv.database, clock, Dispatchers.IO).add(setOf(home.first.household.nameOf(home.first.device)))
        takenOut.note(home.made.vault, setOf(first))
        assertEquals(emptyMap<String, Set<Doubt>>() to setOf(second), answers())
        takenOut.answer(home.made.vault, mapOf(first to setOf(second)))
        assertEquals(emptySet(), answers().second)
    }

    /** They are those of the user: nobody else has them. */
    @Test
    fun whoeverTheWordsTookOutSuspectsNobody() = run {
        val home = household()
        val other = device("00000000-0000-4000-8000-0000000000a7", "Kitchen")
        assertIs<JoinOutcome.Done>(read(other, home.made.words).joinWithout("Living room"))
        val fromTheFirst = object : RecoveryStorage by real {
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?) = real.keyring(vault, deviceToken, version)?.let { KeyringVersion(it.version, it.bytes, wordsVersion = 1) }
        }
        for (storage in listOf(real, fromTheFirst)) read(home.tv, home.made.words, storage, isInPlace = true).use {
            assertEquals(null, it.takenOut)
            assertEquals(emptySet(), it.leaving)
        }
    }

    @Test
    fun aNewDeviceIsToldWhoLetEachOneInAndSuspectsNobody() = run {
        val home = household()
        home.takeOut(by = home.phone, gone = home.tv)
        read(device("00000000-0000-4000-8000-0000000000a7", "Kitchen"), home.made.words).use {
            assertEquals(null, it.takenOut)
            assertEquals(emptySet(), it.leaving)
            assertEquals(AddedBy.Device("Bedroom"), it.devices.last().addedBy)
        }
    }

    /** What it was called in the vault is not lost with them. */
    @Test
    fun aDeviceThatLostItsKeysIsToldToo() = run {
        val home = household()
        home.takeOut(by = home.phone, gone = home.tv)
        listOf(DevicePairStore.SEALING, DevicePairStore.SIGNING).forEach { home.tv.secrets.remove(it) }
        read(home.tv, home.made.words, isInPlace = true).use { assertEquals(home.names, it.takenOut?.suspects) }
    }
}
