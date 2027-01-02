package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.TwinAccess
import io.github.zimbrel.qorvel.core.sync.TwinMerge
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.HouseholdTwins
import io.github.zimbrel.qorvel.ui.TestAppData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** What a household has twice, on the data of a phone or of a PC. Fictive values only. */
class TwinsHereTest {
    private fun onAPhone(body: suspend TestAppData.() -> Unit) = runBlocking(Dispatchers.Default) {
        withTimeout(60_000) { TestAppData(seenInHousehold = { DeviceDescription("Phone", "android") }).use { it.body() } }
    }

    private val TestAppData.twins: HouseholdTwins get() = checkNotNull(data.twins)

    private suspend fun TestAppData.openVault() = data.database.await().vaultQueries.insert(ByteArray(16), ByteArray(32), ByteArray(32), 1L)

    private suspend fun TestAppData.addPanel(name: String, password: String = "fictive"): String {
        val entry = SourceEntry.Xtream("http://panel.example.invalid", "alpha", password).resolve()
        return data.sources.await().add(name, entry.addresses.single(), entry.secrets).also {
            // As another device brought it, and not one just typed here: something of it changed since.
            delay(5)
            data.sources.await().setOffset(it, 60)
        }
    }

    private suspend fun TestAppData.pair() = checkNotNull(twins.find()).pairs.single()

    @Test
    fun nothingIsMadeOfItWhereNoVaultIsOffered() {
        TestAppData().use { assertNull(it.data.twins) }
    }

    @Test
    fun theSourceThatWasAddedFirstStaysAlone() = onAPhone {
        openVault()
        val first = addPanel("Alpha")
        val second = addPanel("Mike")
        assertTrue(twins.areThere.first())
        val pair = pair()
        assertEquals(listOf(first, second), listOf(pair.kept.id, pair.gone.id))
        assertEquals(TwinMerge.DONE, twins.merge(pair.twins, null, emptyList()).await())
        assertEquals(listOf("Alpha"), data.sources.await().all().map { it.name })
        // What played of either was closed for it.
        assertEquals(setOf(first, second), refreshed.single())
        assertEquals(setOf(first, second) to emptyList(), merging.toSet() to deleted.toList())
        assertFalse(twins.areThere.first())
    }

    @Test
    fun whichPasswordIsRightIsAskedAndNothingIsDoneMeanwhile() = onAPhone {
        openVault()
        val first = addPanel("Alpha")
        addPanel("Mike", "fictive-other")
        val twinsFound = pair().twins
        assertEquals(TwinMerge.ACCESS_TO_CHOOSE, twins.merge(twinsFound, null, emptyList()).await())
        assertEquals(2, data.sources.await().all().size)
        assertEquals(TwinMerge.DONE, twins.merge(twinsFound, TwinAccess.OF_GONE, emptyList()).await())
        assertEquals("fictive-other", assertIs<SourceSecrets.Xtream>(data.sources.await().open(first)!!.secrets).password)
    }

    @Test
    fun bothAreKeptForGood() = onAPhone {
        openVault()
        addPanel("Alpha")
        addPanel("Mike")
        assertEquals(TwinMerge.DONE, twins.keepBoth(pair().twins, emptyList()).await())
        assertEquals(2, data.sources.await().all().size)
        assertFalse(twins.areThere.first())
    }

    /** The profile in use is the one that goes: the other one is, from then on, and the screens made again for it say why. */
    @Test
    fun theProfileInUseMayBecomeTheOther() = onAPhone {
        openVault()
        val viewers = data.viewers
        val first = viewers.id()
        assertTrue(viewers.source.create("Oscar", null, null).await().isMade)
        assertTrue(viewers.source.create(" oscar", null, null).await().isMade)
        val named = viewers.all.first { it.size == 3 }.filter { it.id != first }
        assertTrue(viewers.use(pair().gone.id).await())
        val pair = pair()
        assertEquals(named.map { it.id }.toSet(), setOf(pair.kept.id, pair.gone.id))
        assertEquals(TwinMerge.DONE, twins.merge(pair.twins, null, emptyList()).await())
        assertEquals(pair.kept.id, viewers.current.value?.profile?.id)
        assertTrue(data.hasMergedProfiles.value)
        data.mergedProfilesTold()
        assertFalse(data.hasMergedProfiles.value)
        assertEquals(setOf(first, pair.kept.id), viewers.all.first { it.size == 2 }.map { it.id }.toSet())
    }

    /** As on a TV: where there is a child, an adult who has a PIN gives it. */
    @Test
    fun aPinThatWasNotGivenChangesNothing() = onAPhone {
        openVault()
        addPanel("Alpha")
        addPanel("Mike")
        assertTrue(data.viewers.source.create("Oscar", Pin.of("1379")!!, null).await().isMade)
        checkNotNull(data.viewers.createPin(Pin.of("2580")!!).await())
        val found = checkNotNull(twins.find())
        assertEquals(data.viewers.id(), found.lockedBy)
        assertEquals(TwinMerge.LOCKED, twins.merge(found.pairs.single().twins, null, emptyList()).await())
        assertEquals(TwinMerge.LOCKED, twins.keepBoth(found.pairs.single().twins, emptyList()).await())
        assertEquals(2, data.sources.await().all().size)
    }

    /** Two devices that each had it before: whichever hears of the other tells it, once, and not before it heard. */
    @Test
    fun whatEachDeviceHadBeforeIsToldOnceTheyExchanged() = runBlocking(Dispatchers.Default) {
        withTimeout(120_000) {
            HouseholdOnServer().use { storage ->
                with(storage) {
                    val pc = app("PC", "linux")
                    val words = pc.makeVault()
                    assertTrue(pc.data.viewers.source.create("Oscar", null, null).await().isMade)
                    pc.data.firstScreenShown()
                    checkNotNull(pc.data.household).awaitUpToDate()
                    assertFalse(pc.twins.toTell.first(), "it has nothing twice")

                    val phone = app("Phone", "android")
                    assertTrue(phone.data.viewers.source.create("Oscar", null, null).await().isMade)
                    val told = async { phone.twins.toTell.first() }
                    phone.data.firstScreenShown()
                    delay(300)
                    assertFalse(told.isCompleted, "it heard nothing of the others")
                    assertIs<FoundReading.Found>(checkNotNull(phone.data.household).storages().find(origin, words, isInPlace = false)).vault.use {
                        assertEquals(RestoreOutcome.RESTORED, it.restore(emptySet(), emptyMap(), emptySet(), isInPlace = false))
                    }
                    assertTrue(told.await())
                    phone.twins.told()
                    while (phone.twins.toTell.first()) delay(50)
                    // The PC heard of the phone since.
                    assertTrue(pc.twins.toTell.first { it })
                }
            }
        }
    }
}
