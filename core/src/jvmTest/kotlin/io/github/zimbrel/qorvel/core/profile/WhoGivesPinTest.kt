package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.backup.RestorableVault
import io.github.zimbrel.qorvel.core.backup.RestoreReading
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.PHONE
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.core.vault.WordsForPin
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Whose PIN a profile gets one with: nobody comes to the PIN of an adult without that of one. Fictive values only. */
class WhoGivesPinTest {
    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val clock = SettableClock()
    private var ids = 0
    private val store = ProfileStore(database, clock, newId = { "new-${++ids}" })
    private val others = inMemoryDriver()
    private lateinit var here: JournalBench

    /** That of another device, of which whoever is there knows the words. */
    private lateinit var brought: RestorableVault
    private lateinit var itsWords: String
    private val pins = ProfilePins(database, clock, { Duration.ZERO }, Dispatchers.Unconfined) { _, _, _ -> byteArrayOf(KNOWN) }

    @AfterTest
    fun closeDrivers() = listOf(driver, others).forEach { it.close() }

    private fun profile(id: String, isChild: Boolean = false, hasPin: Boolean = false) = ViewerProfile(id, id, null, isChild = isChild, hasPin = hasPin)

    private val parents = profile("parents")
    private val granny = profile("granny", hasPin = true)
    private val aunt = profile("aunt", hasPin = true)
    private val child = profile("child", isChild = true, hasPin = true)
    private val sister = profile("sister", isChild = true, hasPin = true)

    private fun givers(target: ViewerProfile, current: ViewerProfile?, vararg all: ViewerProfile) = whoGivesPin(target, current, all.toList())?.map { it.id }

    @Test
    fun anAdultsAsksForItsOwnOrThatOfAnotherAdult() {
        assertEquals(listOf("granny", "aunt"), givers(granny, parents, parents, granny, aunt, child))
        assertEquals(listOf("granny", "aunt"), givers(granny, aunt, parents, granny, aunt, child))
        assertEquals(listOf("granny"), givers(granny, parents, parents, granny, child))
    }

    @Test
    fun aFirstOneAsksForThatOfAnAdultAsSoonAsOneHasAny() {
        assertEquals(listOf("granny", "aunt"), givers(parents, parents, parents, granny, aunt, child))
        assertEquals(emptyList(), givers(parents, parents, parents, profile("other"), child))
    }

    /** Its words would give the adult another PIN: whoever is at a new device knows no one's, and is asked for none. */
    @Test
    fun aVaultComesByThePinOfAnAdultWhoHasOne() {
        assertEquals(listOf("granny", "aunt"), whoGivesVault(listOf(parents, granny, aunt, child)).map { it.id })
        assertEquals(emptyList(), whoGivesVault(listOf(parents, child)))
        assertEquals(emptyList(), whoGivesVault(emptyList()))
        val all = listOf(parents, granny, aunt, child)
        for (passes in listOf(emptyList(), listOf(PinPass("child")), listOf(PinPass("parents")))) assertFalse(isVaultGivenBy(passes, all), "$passes")
        assertTrue(isVaultGivenBy(listOf(PinPass("child"), PinPass("aunt")), all))
        assertTrue(isVaultGivenBy(emptyList(), listOf(parents, child)))
    }

    @Test
    fun aChildsIsGivenByTheAdultInUseOrByItself() {
        assertEquals(emptyList(), givers(child, parents, parents, granny, child))
        assertEquals(listOf("granny"), givers(child, granny, parents, granny, aunt, child))
        assertEquals(listOf("child"), givers(child, child, parents, granny, child))
    }

    @Test
    fun aChildsProfileInUseGivesNoneToAnother() {
        for (target in listOf(parents, granny, sister)) {
            assertNull(givers(target, child, parents, granny, child, sister))
            assertNull(givers(target, null, parents, granny, child, sister))
        }
    }

    private fun insert(profile: ViewerProfile, pin: Byte?, createdAt: Long) {
        database.profileQueries.insert(profile.id, profile.name, createdAt, createdAt)
        if (profile.isChild) driver.execute(null, "UPDATE profile SET is_child = 1 WHERE id = '${profile.id}'", 0)
        pin?.let { database.profileQueries.setPin(byteArrayOf(it), ByteArray(16), createdAt, profile.id) }
    }

    private fun pinOf(id: String): Byte? = database.profileQueries.selectPin(id) { hash, _, _, _ -> PinOf(hash?.single()) }.executeAsOneOrNull()?.value

    private class PinOf(val value: Byte?)

    @Test
    fun theFirstPinOfTheProfileInUseIsKeptWithThatOfAnotherAdult() = runTest {
        listOf(parents to null, granny to UNKNOWN, child to KNOWN).forEachIndexed { at, (profile, pin) -> insert(profile, pin, at + 1L) }
        val pin = assertNotNull(Pin.of("9753"))
        val secret = pins.secretOf(pin)

        for (passes in listOf(emptyList(), listOf(PinPass("child")), listOf(PinPass("parents")))) {
            assertNull(pins.create("parents", pin, passes))
            for (id in listOf("parents", "granny")) assertEquals(ProfileChange.LOCKED, store.setPin(id, secret, passes), "$id by $passes")
        }
        assertEquals(listOf(null, UNKNOWN), listOf("parents", "granny").map(::pinOf))
        assertEquals(ProfileChange.DONE, store.setPin("child", secret), "a child's is given as before")

        assertEquals(PinPass("parents"), pins.create("parents", pin, listOf(PinPass("child"), PinPass("granny"))))
        assertEquals(ProfileChange.DONE, store.setPin("granny", secret, PinPass("parents")), "once it is that of an adult, it replaces a forgotten one")
    }

    /** The one that the screens showed as free may not be any more by the time that it is written. */
    @Test
    fun anAdultWhoGotAPinMeanwhileIsAskedForIt() = runTest {
        insert(parents, null, 1)
        insert(profile("granny"), null, 2)
        val secret = pins.secretOf(assertNotNull(Pin.of("9753")))
        assertEquals(emptyList(), whoGivesPin(store.all().first(), store.current(), store.all()))
        database.profileQueries.setPin(byteArrayOf(UNKNOWN), ByteArray(16), 1L, "granny")
        assertEquals(ProfileChange.LOCKED, store.setPin("parents", secret))
        assertNull(pinOf("parents"))
    }

    /** The profiles as they are in the database, the one in use, and how many were made. */
    private data class Home(val profiles: List<Kept>, val inUse: String?, val made: Int)
    private data class Kept(val id: String, val isChild: Boolean, val pin: Byte?)

    private fun restore(home: Home) {
        driver.execute(null, "DELETE FROM profile", 0)
        home.profiles.forEachIndexed { at, (id, isChild, pin) -> insert(profile(id, isChild), pin, at + 1L) }
        database.deviceSettingQueries.replace("profile_in_use", home.inUse ?: "@choose", 1L)
        ids = home.made
    }

    private fun home() = Home(database.profileQueries.selectAll().executeAsList().sortedBy { it.created_at }.map { Kept(it.id, it.is_child, pinOf(it.id)) }, store.currentOrNull()?.id, ids)

    private suspend fun launch() {
        val other = JournalBench.launch(others, clock, Dispatchers.Unconfined, PHONE)
        other.profiles.ensureDefault()
        itsWords = other.makeVault()
        val file = Buffer().also { other.backup.export(it) }
        here = JournalBench.launch(driver, clock, Dispatchers.Unconfined)
        brought = (here.restore.read(file, itsWords) as RestoreReading.Found).vault
    }

    /** Makes a vault here, then all that its words do. */
    private suspend fun make(known: List<PinPass>) = here.household.prepare(HERE, known)?.use { new ->
        // It has them no more once it is made.
        val words = new.words
        if (new.confirm(new.asked.map { words[it - 1] }) == WordsCheck.MADE) useWords(words.joinToString(" "))
    }

    private suspend fun takeBack(isInPlace: Boolean, known: List<PinPass>) {
        if (brought.restore(HERE, isInPlace = isInPlace, by = known) == RestoreOutcome.RESTORED) useWords(itsWords)
    }

    /** A device whose adult has a PIN that is known is added to the vault that is here, as the invitation then the yes look at it: that adult comes with it. */
    private suspend fun invite(known: List<PinPass>) {
        if (here.household.isInvitingGivenBy(known)) insert(profile("guest"), KNOWN, 100L)
    }

    /** They give each profile a PIN that is known. */
    private suspend fun useWords(words: String) = store.all().forEach { profile ->
        val attempt = WordsForPin(database, here.household, clock, { Duration.ZERO }, Dispatchers.Unconfined).attempt(profile.id, words)
        if (attempt is WordsForPinAttempt.Right) store.setPin(profile.id, PinSecret(byteArrayOf(KNOWN), ByteArray(16)), attempt.pass)
    }

    /** All that can be done of [home] with the PINs that are known there, each from it. */
    private suspend fun after(home: Home): List<Home> {
        val known = home.profiles.filter { it.pin == KNOWN }.map { PinPass(it.id) }
        val secret = PinSecret(byteArrayOf(KNOWN), ByteArray(16))
        // A refused one changes nothing: the next is tried from the same home.
        val one = known + null
        val gestures = buildList<suspend () -> Unit> {
            add { one.firstOrNull { store.create("New", it) != null } }
            add { one.firstOrNull { store.createChild("Small", secret, it) != null } }
            home.profiles.forEach { (id) ->
                add { one.firstOrNull { store.use(id, it) == ProfileChange.DONE } }
                add { one.firstOrNull { store.clearPin(id, it) == ProfileChange.DONE } }
                add { store.setPin(id, secret, known) }
                add { pins.create(id, assertNotNull(Pin.of("9753")), known) }
                add { store.delete(id, *known.toTypedArray()) }
            }
            add { make(known) }
            add { invite(known) }
            listOf(false, true).forEach { isInPlace -> add { takeBack(isInPlace, known) } }
        }
        return gestures.map { gesture ->
            restore(home)
            // Later than those that are there.
            clock.instant += 1.seconds
            gesture()
            home()
        }.distinct()
    }

    /** With the PINs of the children alone, from any profile: no adult who has a PIN loses it, is given another one or goes, and no adult gets one that is known. */
    @Test
    fun noThreeGesturesLeadToThePinOfAnAdult() = runTest(timeout = 3.minutes) {
        launch()
        val closed = listOf(Kept("granny", false, UNKNOWN), Kept("aunt", false, UNKNOWN))
        val (parents, other) = listOf("parents", "other").map { Kept(it, false, null) }
        val (child, sister) = listOf("child", "sister").map { Kept(it, true, KNOWN) }
        val homes = listOf(closed, listOf(parents) + closed, listOf(parents) + closed + child, listOf(parents, other) + closed + child + sister, closed + child)
        for (first in homes) {
            var next = first.map { Home(first, it.id, made = 0) }.toSet()
            val seen = next.toMutableSet()
            repeat(3) {
                next = next.flatMap { after(it) }.filter(seen::add).toSet()
                for (home in next) {
                    assertTrue(home.profiles.containsAll(closed), "$first came to $home")
                    assertTrue(home.profiles.none { !it.isChild && it.pin == KNOWN }, "$first came to $home")
                    assertEquals(VaultState.NONE, here.household.state(), "$first came to a vault")
                }
            }
            assertTrue(seen.size > first.size, "something is done all the same")
        }
        brought.close()
    }

    /** What the gestures above would do if they were let: with the PIN of an adult, the words give that of the other one too. */
    @Test
    fun theWordsOfAVaultThatIsLetInGiveThePinOfEachAdult() = runTest {
        launch()
        val home = Home(listOf(Kept("granny", false, UNKNOWN), Kept("aunt", false, UNKNOWN), Kept("child", true, UNKNOWN)), "child", made = 0)
        restore(home)
        make(listOf(PinPass("aunt")))
        assertEquals(VaultState.OPEN, here.household.state())
        assertTrue(home().profiles.all { it.pin == KNOWN })

        for (table in listOf("vault", "keyring", "outbox")) here.sql("DELETE FROM $table")
        restore(home)
        takeBack(isInPlace = false, listOf(PinPass("aunt")))
        assertEquals(VaultState.OPEN, here.household.state())
        assertTrue(home().profiles.filter { kept -> kept.id in home.profiles.map { it.id } }.all { it.pin == KNOWN })
        brought.close()
    }

    /** The same of a device that is let in: its adult gives another PIN to each of those who are here. */
    @Test
    fun anAdultWhoCameWithAnInvitedDeviceGivesThePinOfEachOther() = runTest {
        launch()
        val home = Home(listOf(Kept("granny", false, UNKNOWN), Kept("child", true, KNOWN)), "granny", made = 0)
        restore(home)
        invite(listOf(PinPass("child")))
        assertEquals(home, home())
        invite(listOf(PinPass("granny")))
        assertEquals(listOf(UNKNOWN, KNOWN, KNOWN), listOf("granny", "child", "guest").map(::pinOf))
        assertEquals(ProfileChange.DONE, store.setPin("granny", PinSecret(byteArrayOf(KNOWN), ByteArray(16)), PinPass("guest")))
        assertEquals(KNOWN, pinOf("granny"))
        brought.close()
    }

    private companion object {
        const val KNOWN: Byte = 9
        const val UNKNOWN: Byte = 1
        val HERE = DeviceDescription("Living room", "android-tv")
    }
}
