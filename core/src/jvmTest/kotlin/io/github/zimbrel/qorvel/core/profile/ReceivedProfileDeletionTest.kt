package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.backup.ExportOutcome
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.SyncBench
import kotlinx.io.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/** The profile in use on a device, the phone here, is deleted on another one. Fictive values only. */
class ReceivedProfileDeletionTest : SyncBench() {
    private lateinit var parent: String
    private lateinit var other: String
    private lateinit var child: String
    private lateinit var sister: String

    private val pin = Pin.of("1234")!!

    /** A parent with a PIN, another one without, and two children. */
    private fun household(body: suspend () -> Unit) = test({
        tv.profiles.ensureDefault()
        parent = tv.profiles.current().id
        assertNotNull(tv.pins.create(parent, pin))
        clock.instant += 1.seconds
        other = tv.profiles.create("Other")!!
        clock.instant += 1.seconds
        child = tv.profiles.createChild("Zoé", tv.pins.secretOf(pin))!!
        sister = tv.profiles.createChild("Mia", tv.pins.secretOf(pin))!!
    }) {
        exchange()
        clock.instant += 1.seconds
        body()
    }

    private suspend fun passOf(id: String) = assertIs<PinAttempt.Right>(phone.pins.attempt(id, pin)).pass

    private fun watches(id: String) = assertEquals(ProfileChange.DONE, phone.profiles.use(id, PinPass(id)))

    private suspend fun deletedElsewhere(vararg ids: String) {
        ids.forEach { assertEquals(ProfileChange.DONE, tv.profiles.delete(it, PinPass(it))) }
        exchange()
    }

    private suspend fun aChildLeftWithoutItsProfile(body: suspend () -> Unit) {
        watches(child)
        deletedElsewhere(child)
        body()
    }

    /** What the device has once the app starts again. */
    private fun JournalBench.startedAgain() = ProfileStore(database, clock).apply { ensureDefault() }

    @Test
    fun aChildWhoseProfileIsDeletedElsewhereIsOnNoOtherProfile() = household {
        aChildLeftWithoutItsProfile {
            assertNull(phone.profiles.currentOrNull())
            assertEquals(NobodyInUse(), phone.profiles.nobody())
            assertEquals(setOf(parent, other, sister), phone.profiles.all().map { it.id }.toSet())
            assertEquals(parent, tv.profiles.current().id, "where it was deleted, nothing is asked")
            assertNull(tv.profiles.nobody())
        }
    }

    @Test
    fun theQuestionIsStillThereAfterARestart() = household {
        aChildLeftWithoutItsProfile {
            val again = phone.startedAgain()
            assertNull(again.currentOrNull())
            assertEquals(3, again.all().size, "none is added")
        }
    }

    @Test
    fun anAdultsProfileAsksForItsOwnPinAndTheOthersForNone() = household {
        aChildLeftWithoutItsProfile {
            assertEquals(ProfileChange.LOCKED, phone.profiles.use(parent))
            assertEquals(ProfileChange.LOCKED, phone.profiles.use(parent, passOf(sister)))
            assertEquals(ProfileChange.GONE, phone.profiles.use(child))
            assertNull(phone.profiles.currentOrNull(), "still asked")
            assertEquals(ProfileChange.DONE, phone.profiles.use(parent, passOf(parent)))
            assertEquals(parent, phone.profiles.current().id)
            assertNull(phone.profiles.nobody())
        }
    }

    @Test
    fun aProfileThatAsksForNoPinIsChosenWithoutAny() = household {
        for (id in listOf(other, sister)) {
            val gone = tv.profiles.createChild("Léa", tv.pins.secretOf(pin))!!
            exchange()
            assertEquals(ProfileChange.DONE, phone.profiles.use(gone, phone.profiles.current().takeIf { it.isChild }?.let { PinPass(it.id) }))
            deletedElsewhere(gone)
            assertNull(phone.profiles.currentOrNull())
            assertEquals(ProfileChange.DONE, phone.profiles.use(id))
            assertEquals(id, phone.profiles.current().id)
        }
    }

    @Test
    fun nothingElseIsChangedMeanwhile() = household {
        aChildLeftWithoutItsProfile {
            val profiles = phone.profiles
            val secret = phone.pins.secretOf(pin)
            val before = phone.content()
            assertNull(profiles.create("New"))
            assertNull(profiles.createChild("New", secret))
            for (id in listOf(parent, other)) {
                val pass = PinPass(id)
                assertEquals(ProfileChange.LOCKED, profiles.rename(id, "New", pass))
                assertEquals(ProfileChange.LOCKED, profiles.delete(id, pass))
                assertEquals(ProfileChange.LOCKED, profiles.setPin(id, secret, pass))
                assertEquals(ProfileChange.LOCKED, profiles.clearPin(id, pass))
                assertEquals(ProfileChange.LOCKED, profiles.setRatingCap(id, null, pass))
            }
            assertNull(phone.pins.create(other, pin))
            assertEquals(before, phone.content())
        }
    }

    @Test
    fun anAdultGoesToTheOldestProfileAsBefore() = household {
        watches(other)
        deletedElsewhere(other)
        assertEquals(parent, phone.profiles.current().id)
        assertNull(phone.profiles.nobody())
    }

    @Test
    fun anotherProfileThatGoesAsksNothing() = household {
        watches(child)
        deletedElsewhere(sister, other)
        assertEquals(child, phone.profiles.current().id)
    }

    @Test
    fun anAdultIsAskedNothingWhenAChildGoesWithItsProfile() = household {
        watches(other)
        deletedElsewhere(other, child, sister)
        assertEquals(parent, phone.profiles.current().id)
    }

    @Test
    fun aBackupAsksTheSame() = household {
        watches(child)
        assertEquals(ProfileChange.DONE, tv.profiles.delete(child, PinPass(child)))
        val file = Buffer().also { assertEquals(ExportOutcome.Done(emptyList()), tv.backup.export(it)) }
        assertEquals(ImportOutcome.DONE, phone.backup.import(file, words))
        assertNull(phone.profiles.currentOrNull())
    }

    /** Each device deleted the adults that the other kept, and the child's profile is gone as well. */
    @Test
    fun theAdultMadeForLackOfAnyIsToldAndNotOpenedByItself() = household {
        watches(other)
        assertEquals(ProfileChange.DONE, phone.profiles.delete(parent, PinPass(parent)))
        watches(child)
        deletedElsewhere(other, child)
        val made = phone.profiles.all().single { !it.isChild }
        assertEquals(DEFAULT_PROFILE_NAME, made.name)
        assertNull(phone.profiles.currentOrNull())
        assertEquals(NobodyInUse(made), phone.profiles.nobody())
        assertEquals(NobodyInUse(made), phone.startedAgain().nobody())
    }

    @Test
    fun aChildAddedAgainMeanwhileDoesNotOpen() = household {
        aChildLeftWithoutItsProfile {
            assertNotNull(tv.profiles.createChild("Zoé", tv.pins.secretOf(pin)))
            exchange()
            assertEquals(4, phone.profiles.all().size)
            assertNull(phone.profiles.currentOrNull())
        }
    }
}
