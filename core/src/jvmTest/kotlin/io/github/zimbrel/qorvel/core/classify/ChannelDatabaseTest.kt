package io.github.zimbrel.qorvel.core.classify

import java.util.zip.Deflater
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The copy of the iptv-org database core carries, and the app's own list beside it. */
class ChannelDatabaseTest {

    private val database = ChannelDatabase.bundled
    private val countries = ClassifyDictionaries.bundled.countries.codes.toSet()
    private val rows = Csv.records(readBundledChannelDatabase(ChannelDatabase.CHANNELS))

    @Test
    fun theCopyIsReadWithTheChannelsOnAir() {
        assertEquals(ChannelDatabaseReduction.HEADER, rows.first())
        assertTrue(database.size > 25_000, "${database.size} channels")
        assertEquals(DatabaseChannel("TF1.fr", "FR", listOf("entertainment"), isAdult = false), database.find("TF1.fr", null, null, null))
    }

    @Test
    fun itSaysWhichCommitItWasMadeFrom() {
        assertTrue(Regex("""commit [0-9a-f]{40}""").containsMatchIn(database.source), database.source)
    }

    @Test
    fun itIsSortedByIdWithEveryCountryKnownOrEmpty() {
        val ids = rows.drop(1).map { it[0] }
        assertEquals(ids.sorted(), ids)
        val unknown = rows.drop(1).map { it[3] }.filter { it.isNotEmpty() && it !in countries }.toSet()
        assertEquals(emptySet(), unknown)
    }

    @Test
    fun itHoldsWithinItsBudgetOnceCompressed() {
        // What the APK stores: the file deflated.
        val bytes = readBundledChannelDatabase(ChannelDatabase.CHANNELS).encodeToByteArray() +
            readBundledChannelDatabase(ChannelDatabase.LIST).encodeToByteArray()
        val deflater = Deflater(Deflater.BEST_COMPRESSION).apply { setInput(bytes); finish() }
        val buffer = ByteArray(64 * 1024)
        var compressed = 0
        while (!deflater.finished()) compressed += deflater.deflate(buffer)
        deflater.end()
        assertTrue(compressed < BUDGET, "$compressed bytes")
    }

    @Test
    fun everyChannelOfTheOwnListIsInTheCopyWithAThemeAndACountryTheAppKnows() {
        val listed = database.listedChannels
        assertTrue(listed.size > 600, "${listed.size} channels")
        assertEquals(emptyList(), listed.filter { database.find(it.id, null, null, null)?.id != it.id }.map { it.id })
        val themes = ClassifyDictionaries.bundled.themes.themes.keys
        assertEquals(emptyList(), listed.filter { it.theme !in themes }.map { "${it.id} ${it.theme}" })
        assertEquals(emptyList(), listed.filter { it.country !in countries }.map { "${it.id} ${it.country}" })
    }

    private companion object {
        const val BUDGET = 600 * 1024
    }
}
