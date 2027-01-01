package io.github.zimbrel.qorvel.core.settings

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.backup.AutomaticBackup
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.ResumeStore
import io.github.zimbrel.qorvel.core.device.ScreenMarginStore
import io.github.zimbrel.qorvel.core.device.StartScreenStore
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingClockSkewStore
import io.github.zimbrel.qorvel.core.overlay.ListLayout
import io.github.zimbrel.qorvel.core.overlay.OverlayTestDevice
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.remote.RemoteStore
import io.github.zimbrel.qorvel.core.update.UpdateChannelStore
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/** A setting the devices share, and the value one of them keeps for itself. */
class OwnSettingStoreTest {
    private val ranking = SettingTarget(assertNotNull(SettingRegistry.ALL.find("ranking")), "P")

    /** A device whose records and settings are those of one database. */
    private class Device(id: String, scope: TestScope) : AutoCloseable {
        val overlay = OverlayTestDevice(id, StandardTestDispatcher(scope.testScheduler))
        val database = createDatabase(overlay.driver)
        val own = OwnSettingStore(DeviceSettingStore(database, FixedClock(FIXED_INSTANT)))

        suspend fun shared(target: SettingTarget): OverlayValue? = overlay.fields.read(target.record.encode())[target.field]?.value

        suspend fun value(target: SettingTarget): OverlayValue? = own.valueOf(target, shared(target))

        /** The user chooses [value]; what the other devices are told of it. */
        suspend fun choose(target: SettingTarget, value: OverlayValue) =
            if (own.set(target, value)) emptySet() else { overlay.fields.write(target.record.encode(), mapOf(target.field to value)); told() }

        suspend fun told() = overlay.allFields().filter { own.isPublished(it.recordId, it.field) }.toSet()

        override fun close() = overlay.close()
    }

    @Test
    fun aValueKeptHereStaysAndIsToldToNobodyThenTheSharedOneComesBack() = runTest {
        Device("a", this).use { here ->
            Device("b", this).use { there ->
                there.overlay.receive(here.choose(ranking, FIRST), emptyList())
                assertEquals(FIRST, there.value(ranking))

                here.own.keep(ranking, here.shared(ranking))
                assertEquals(FIRST, here.value(ranking), "the value it had")
                here.choose(ranking, SECOND)
                assertEquals(SECOND, here.value(ranking))
                assertEquals(listOf<OverlayValue?>(FIRST), here.told().map { it.value }, "what they share alone")

                here.overlay.receive(there.choose(ranking, THIRD), emptyList())
                assertEquals(SECOND, here.value(ranking), "what comes from elsewhere does not touch it")

                here.own.follow(ranking)
                assertEquals(THIRD, here.value(ranking))
                assertFalse(here.own.isOwn(ranking))
                assertEquals(THIRD, here.told().single().value)
            }
        }
    }

    @Test
    fun theDefaultIsAValueToKeepAsAnyOther() = runTest {
        Device("a", this).use { device ->
            device.own.keep(ranking, null)
            device.overlay.fields.write(ranking.record.encode(), mapOf(ranking.field to FIRST))

            assertNull(device.value(ranking))
            // Kept again, it stays what it is.
            device.own.keep(ranking, FIRST)
            assertNull(device.value(ranking))
            listOf(OverlayValue.Integer(1), OverlayValue.Text(""), OverlayValue.Text("text:x")).forEach {
                device.own.set(ranking, it)
                assertEquals(it, device.value(ranking))
            }
        }
    }

    @Test
    fun oneProfileAndOneSettingAreKeptWithoutTheOthers() = runTest {
        Device("a", this).use { device ->
            device.own.keep(ranking, FIRST)

            assertTrue(device.own.isOwn(ranking))
            assertFalse(device.own.isOwn(SettingTarget(ranking.setting, "Q")))
            // Its record has what the devices share, never what this one keeps.
            listOf("layout/P" to "ranking", "layout/Q" to "ranking", "layout/P" to "group_mode", "profile/P" to "accent", "channel_meta/S/K" to "name").forEach { (id, field) ->
                assertTrue(device.own.isPublished(id, field), "$id $field")
            }
            assertFalse(device.own.isPublished("setting/render_setting", "value"))
        }
    }

    @Test
    fun whatLocksAProfileIsTheSameEverywhere() = runTest {
        Device("a", this).use { device ->
            listOf("rating_cap", "pin_hash", "is_child").forEach { key ->
                val target = SettingTarget(assertNotNull(SettingRegistry.ALL.find(key)), "P")
                assertFailsWith<IllegalArgumentException> { device.own.keep(target, null) }
            }
        }
    }

    @Test
    fun aDeletedProfileTakesItsOwnValuesAway() = runTest {
        Device("a", this).use { device ->
            val profiles = ProfileStore(device.database, FixedClock(FIXED_INSTANT))
            profiles.ensureDefault()
            val gone = SettingTarget(ranking.setting, assertNotNull(profiles.create("Gone")))
            device.own.keep(gone, FIRST)
            device.own.keep(ranking, FIRST)

            assertEquals(ProfileChange.DONE, profiles.delete(checkNotNull(gone.profileId)))

            assertEquals(listOf(false, true), listOf(gone, ranking).map(device.own::isOwn))
        }
    }

    /** The merge is no change of them: what another device wrote since the last one is later. */
    @Test
    fun theValuesOfAProfileThatIsMergedKeepTheDayTheyWereChosen() = runTest {
        Device("a", this).use { device ->
            val clock = SettableClock()
            val own = OwnSettingStore(DeviceSettingStore(device.database, clock))
            val (taken, already) = listOf("accent", "background").map { assertNotNull(SettingRegistry.ALL.find(it)) }
            own.keep(SettingTarget(already, "Kept"), SECOND)
            clock.instant += 1.hours
            own.keep(SettingTarget(taken, "Gone"), FIRST)
            own.keep(SettingTarget(already, "Gone"), FIRST)
            clock.instant += 1.hours

            own.moveProfile("Gone", "Kept")

            assertEquals(listOf<OverlayValue?>(FIRST, SECOND), listOf(taken, already).map { own.valueOf(SettingTarget(it, "Kept"), shared = null) })
            assertEquals(listOf(false, false), listOf(taken, already).map { own.isOwn(SettingTarget(it, "Gone")) })
            val chosenAt = listOf(taken, already).map { device.database.deviceSettingQueries.selectByKey(OwnSettingStore.keyOf(SettingTarget(it, "Kept"))).executeAsOne().updated_at }
            assertEquals(listOf(FIXED_INSTANT + 1.hours, FIXED_INSTANT).map { it.toEpochMilliseconds() }, chosenAt)
        }
    }

    /** A column of the profiles or a field of the layout added later is to be classed in the registry, or this fails. */
    @Test
    fun whatIsKeptOfAProfileAndTheSettingsOfTheDeviceAreClassed() = runTest {
        val registry = SettingRegistry.ALL
        fun keysAt(place: SettingPlace) = registry.settings.filter { it.place == place }.map { it.key }.toSet()
        Device("a", this).use { device ->
            val columns = device.overlay.driver.executeQuery(
                null, "SELECT name FROM pragma_table_info('profile')",
                { cursor -> QueryResult.Value(buildSet { while (cursor.next().value) add(cursor.getString(0)!!) }) }, 0,
            ).value
            // The tries of the PIN are of the device.
            assertEquals(keysAt(SettingPlace.PROFILE) + setOf("id", "created_at", "updated_at", "pin_failures", "pin_wait_until"), columns)
        }
        assertEquals(keysAt(SettingPlace.LAYOUT).size, ListLayout::class.java.declaredFields.count { !java.lang.reflect.Modifier.isStatic(it.modifiers) })
        listOf(
            RenderLevelStore.SETTING_KEY, RenderLevelStore.LEVEL_KEY, ScreenMarginStore.SETTING_KEY, IdleStopStore.SETTING_KEY, RemoteStore.MAPPING_KEY,
            RemoteStore.DOUBLE_PRESS_KEY, UpdateChannelStore.SETTING_KEY, StartScreenStore.SETTING_KEY,
        ).forEach { assertEquals(setOf(SettingScope.DEVICE), registry.find(it)?.allowed, it) }
        val state = listOf(ResumeStore.SETTING_KEY, MovieStore.readKey("S").substringBefore(':'), DeviceSettingClockSkewStore.KEY, AutomaticBackup.SETTING_KEY)
        assertEquals(emptyList(), state - SettingRegistry.DEVICE_STATE)
    }

    private companion object {
        val FIRST = OverlayValue.Text("country")
        val SECOND = OverlayValue.Text("theme")
        val THIRD = OverlayValue.Text("provider")
    }
}
