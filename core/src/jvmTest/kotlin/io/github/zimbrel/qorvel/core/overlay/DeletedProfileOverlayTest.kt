package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.days

/** What becomes of the records of a profile once it is deleted, here and on the other devices. */
class DeletedProfileOverlayTest {
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val a = OverlayTestDevice("device-a", io)
    private val b = OverlayTestDevice("device-b", io)
    private val profiles = ProfileStore(createDatabase(a.driver), FixedClock(FIXED_INSTANT)).apply { ensureDefault() }

    @AfterTest
    fun closeDrivers() = listOf(a, b).forEach { it.close() }

    private suspend fun OverlayTestDevice.organise(profile: String) {
        editor.profile(profile).addFavourite(Delivered(Channel("S", "c"), "Channel")).issued()
        editor.profile(profile).place(OrderContainer.Favourites, Channel("S", "c"), "V").issued()
        fields.write(SharedRecord.Profile(profile).encode(), ProfileContent(profile, false, null, null, null, null, null, null, null, 1).fields()).issued()
    }

    private suspend fun OverlayTestDevice.rowsOfProfiles(): Set<String> =
        (allFields().map { it.recordId } + allEntries().map { it.recordId }).mapNotNullTo(mutableSetOf(), ::profileOf)

    private fun OverlayTestDevice.marks() = allEntries().filter { it.recordId == MARKS }

    @Test
    fun aRenamingMadeLaterElsewhereDoesNotBringItBack() = testScope.runTest {
        val gone = assertNotNull(profiles.create("Gone"))
        listOf(gone, "other").forEach { a.organise(it) }
        b.receive(a.allFields(), a.allEntries())

        assertEquals(ProfileChange.DONE, profiles.delete(gone))
        b.now += 30.days
        b.fields.write(SharedRecord.Profile(gone).encode(), mapOf(NAME to OverlayValue.Text("Renamed"))).issued()
        a.receive(b.allFields(), b.allEntries())
        assertEquals(setOf("other"), a.rowsOfProfiles())

        b.receive(emptyList(), a.marks())
        b.organise(gone)
        assertEquals(setOf("other"), b.rowsOfProfiles(), "nor does anything written there after")
        assertEquals(listOf(gone), b.marks().map { it.element })
    }

    @Test
    fun theLastProfileOfAnAdultStaysAndIsNotMarked() = testScope.runTest {
        assertEquals(ProfileChange.LAST, profiles.delete(profiles.current().id))
        assertEquals(emptyList(), a.marks())
    }

    @Test
    fun theDeletionIsForGood() = testScope.runTest {
        val gone = assertNotNull(profiles.create("Gone"))
        profiles.delete(gone)
        val mark = a.marks().single()

        a.receive(emptyList(), listOf(mark.copy(removedAtMillis = 5)))

        assertEquals(listOf(mark), a.marks())
        assertFailsWith<IllegalArgumentException> { a.sets.remove(MARKS, listOf(gone)) }
    }

    private companion object {
        val MARKS = OverlayRecord.DeletedProfiles.encode()
    }
}
