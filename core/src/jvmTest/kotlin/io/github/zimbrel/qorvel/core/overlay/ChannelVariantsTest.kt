package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.profile.PinPass
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds

/** The channels of several sources that stand for one another, as they are written. Fictive names only. */
class ChannelVariantsTest {

    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val device = OverlayTestDevice("device-a", io)
    private val mine = device.editor.profile("profile").variants

    @AfterTest
    fun closeDriver() = device.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    /** Of source `1`, `2` or `3`, by its first character. */
    private fun item(name: String) = Channel("source-${name.first()}", name)

    private fun items(names: String) = names.split(' ').map(::item)

    private fun channels(names: String) = items(names).map { Delivered(it, "Name ${it.key}") }

    private suspend fun ChannelVariants.told() = all().map { variant -> variant.channels.joinToString(" ") { it.key } }.sorted()

    /** The fields of the records of the channels that tell one from another, those cleared left out. */
    private suspend fun apart() = device.allFields().filter { it.field.startsWith("apart/") && it.value != OverlayValue.Cleared }.map { it.recordId to it.field }.toSet()

    @Test
    fun whatIsAcceptedIsOneForTheHousehold() = test {
        mine.accept(channels("2a 1a 3a")).issued()

        assertEquals(listOf("2a 1a 3a"), mine.told())
        assertEquals(listOf("2a 1a 3a"), device.editor.profile("other").variants.told())
        assertEquals("Name 1a", device.editor.household.channel(item("1a")).deliveredName)
        // The names the other devices are to find.
        val record = OverlayRecord.Variant(mine.all().single().id).encode()
        val written = device.allFields().filter { it.recordId == record }.associate { it.field to it.value }
        assertEquals(setOf("main", "channel/source-1/1a", "channel/source-2/2a", "channel/source-3/3a"), written.keys)
        assertEquals(OverlayValue.Text("channel/source-2/2a"), written["main"])
        assertEquals(3, device.allEntries().count { it.recordId == record })
    }

    @Test
    fun anotherOneJoinsTheVariantThereIs() = test {
        mine.accept(channels("2a 1a")).issued()
        mine.accept(channels("3a 1a")).issued()
        assertEquals(listOf("2a 1a 3a"), mine.told())
        mine.accept(channels("1b 2a")).issued()
        assertEquals(listOf("2a 3a 1b"), mine.told(), "one for each source: the last said")
    }

    @Test
    fun twoVariantsAreNeverMadeOneNorTwoChannelsOfOneSource() = test {
        mine.accept(channels("1a 2a")).issued()
        mine.accept(channels("1b 3b")).issued()
        val before = device.allFields()
        assertFailsWith<IllegalArgumentException> { mine.accept(channels("2a 3b")) }
        assertFailsWith<IllegalArgumentException> { mine.accept(channels("1c 1d")) }
        assertFailsWith<IllegalArgumentException> { mine.accept(channels("1c")) }
        assertEquals(before, device.allFields())
    }

    @Test
    fun whatIsRefusedIsKeptOnceAndGoesWhenItIsAccepted() = test {
        mine.accept(channels("1a 2a")).issued()
        mine.refuse(items("3a 2a 1a")).issued()
        val told = setOf("channel_meta/source-1/1a" to "apart/channel/source-3/3a", "channel_meta/source-2/2a" to "apart/channel/source-3/3a")
        assertEquals(told, apart(), "nothing of the two that are one")

        mine.accept(channels("1a 3a")).issued()
        assertEquals(emptySet(), apart())
        assertEquals(listOf("1a 2a 3a"), mine.told())
    }

    @Test
    fun oneTakenOutIsApartAndTheLastOneStandsForNothing() = test {
        mine.accept(channels("1a 2a 3a")).issued()
        val id = mine.all().single().id
        mine.separate(id, item("1a")).issued()
        assertEquals(listOf("2a 3a"), mine.told())
        assertEquals(2, apart().size)

        mine.separate(id, item("3a")).issued()
        assertEquals(emptyList(), mine.told())
        // Free of the former one.
        mine.accept(channels("1b 2b")).issued()
        mine.accept(channels("2a 1a")).issued()
        assertEquals(listOf("1b 2b", "2a 1a"), mine.told())
    }

    /** Two devices of the house at once, or two screens: what one reads is still so as it writes. */
    @Test
    fun answersGivenAtOnceNeverPutAChannelInTwoVariants() = test {
        listOf(async { mine.accept(channels("1a 2a")) }, async { mine.accept(channels("2a 3a")) }).awaitAll().forEach { it.issued() }
        assertEquals(1, mine.told().size)
        assertEquals(setOf("1a", "2a", "3a"), mine.told().single().split(' ').toSet())

        listOf(async { mine.refuse(items("1b 2b")) }, async { mine.accept(channels("1b 2b")) }).awaitAll().forEach { it.issued() }
        val isOne = "1b 2b" in mine.told()
        assertEquals(!isOne, apart().any { "1b" in it.first }, "either one or apart, never both")
    }

    /** It gives up rather than write over what it did not read. */
    @Test
    fun anAnswerOverWhatNeverStaysSoWritesNothing() = test {
        var reads = 0
        assertFailsWith<IllegalStateException> { device.editor.gestureOver({ reads++ }) { add(OverlayRecord.Variant("v"), items("1a 2a")) } }
        assertEquals(6, reads, "three tries")
        assertEquals(emptyList(), mine.told())
    }

    /** However many there are: they are read each time a list of the overlay changes. */
    @Test
    fun theyAreReadAtOnce() = test {
        repeat(5) { mine.accept(channels("1$it 2$it")).issued() }
        device.driver.statements.clear()
        assertEquals(5, mine.all().size)
        assertEquals(2, device.driver.statements.count { "overlay_" in it }, device.driver.statements.toString())
    }

    /** The lists of the others would change. */
    @Test
    fun aChildGivesItsPin() = test {
        device.insertChild("small")
        val theirs = device.editor.profile("small").variants
        assertNull(theirs.accept(channels("1a 2a")))
        assertNull(theirs.accept(channels("1a 2a"), PinPass("profile")), "the PIN of another profile")
        assertNull(theirs.refuse(items("1a 2a")))
        assertEquals(emptySet(), device.allFields())

        theirs.accept(channels("1a 2a"), PinPass("small")).issued()
        assertNull(theirs.separate(mine.all().single().id, item("1a")))
        assertEquals(listOf("1a 2a"), mine.told())
    }

    @Test
    fun aDeletedSourceTakesItsChannelsAndWhatWasSaidOfThem() = test {
        mine.accept(channels("1a 2a 3a")).issued()
        mine.accept(channels("1b 2b")).issued()
        mine.refuse(items("1c 2c")).issued()
        mine.refuse(items("2c 3c")).issued()
        device.sources.delete("source-1")

        assertEquals(listOf("2a 3a"), mine.told())
        assertEquals(setOf("channel_meta/source-2/2c" to "apart/channel/source-3/3c"), apart())
        assertEquals(emptyList(), device.allEntries().filter { "source-1" in it.element && it.recordId != "deleted_sources" })
    }

    /** Nor does anything stay of a variant that is none any more, wherever the source was deleted. */
    @Test
    fun aDeletedSourceLeavesNoRowOfAVariantThatIsNoneAnyMore() = test {
        val other = OverlayTestDevice("device-b", io)
        try {
            mine.accept(channels("1a 2a 3a")).issued()
            mine.accept(channels("1b 2b")).issued()
            mine.accept(channels("2c 3c")).issued()
            other.receive(device.allFields(), device.allEntries())
            val late = device.allFields()
            device.sources.delete("source-1")
            other.receive(emptySet(), device.allEntries().filterTo(HashSet()) { it.recordId == "deleted_sources" })
            // From a device that did not hear of it yet.
            device.receive(late, emptySet())
            for (one in listOf(device, other)) {
                val variants = one.editor.profile("profile").variants.all()
                assertEquals(setOf("2a 3a", "2c 3c"), variants.map { its -> its.channels.joinToString(" ") { it.key } }.toSet())
                val records = variants.map { OverlayRecord.Variant(it.id).encode() }.toSet()
                assertEquals(records, one.allEntries().map { it.recordId }.filter { it.startsWith("variant/") }.toSet())
                assertEquals(emptyList(), one.allFields().filter { "source-1" in (it.value as? OverlayValue.Text)?.value.orEmpty() })
            }
            assertEquals(2, other.allFields().map { it.recordId }.filter { it.startsWith("variant/") }.toSet().size)
        } finally {
            other.close()
        }
    }

    /** A device that did not hear of the removal would bring the channel back. */
    @Test
    fun aDeletedSourceLeavesWhatWasRemovedFromAVariant() = test {
        mine.accept(channels("1a 2a 3a")).issued()
        val record = mine.all().single().id
        mine.separate(record, item("3a")).issued()
        device.sources.delete("source-1")

        val left = device.allEntries().filter { it.recordId.startsWith("variant/") }
        assertEquals(listOf("channel/source-3/3a"), left.map { it.element })
        assertNotNull(left.single().removedAtMillis)
        assertEquals(emptyList(), device.allFields().filter { it.recordId.startsWith("variant/") })
    }

    /** Two devices may put one channel in two variants before they meet. */
    @Test
    fun twoDevicesEndWithTheSameVariants() = test {
        val other = OverlayTestDevice("device-b", io)
        try {
            mine.accept(channels("1a 2a")).issued()
            other.now += 1.milliseconds
            val theirs = other.editor.profile("profile").variants
            theirs.accept(channels("1a 3a 2b")).issued()

            val sent = device.allFields() to device.allEntries()
            device.receive(other.allFields(), other.allEntries())
            other.receive(sent.first, sent.second)

            assertEquals(mine.all(), theirs.all())
            assertEquals(1, mine.all().count { item("1a") in it.channels })
        } finally {
            other.close()
        }
    }

    @Test
    fun aVariantReadsWhateverItsRecordHolds() = test {
        mine.accept(channels("1a 2a 3a")).issued()
        val record = OverlayRecord.Variant(mine.all().single().id).encode()
        device.fields.write(record, mapOf("main" to OverlayValue.Text(item("3a").encode()), item("1a").encode() to OverlayValue.Cleared)).issued()
        assertEquals(listOf("3a 2a 1a"), mine.told(), "without a place, last")
        device.fields.write(record, mapOf("main" to OverlayValue.Text(item("1z").encode()))).issued()
        assertEquals(listOf("2a 3a 1a"), mine.told(), "a first one that is not there is none")
        assertNotNull(device.fields.read(record))
    }
}
