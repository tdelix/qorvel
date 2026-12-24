package io.github.zimbrel.qorvel.core.sync

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

/** What opens a source is for its address alone, whatever two devices changed of it. Fictive values only. */
class SourceAccessMergeTest {
    private val drivers = mutableListOf<SqlDriver>()
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var tv: JournalBench
    private lateinit var other: JournalBench
    private lateinit var source: String
    private lateinit var first: ReceivedRecords

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    private suspend fun launch(device: String) = JournalBench.launch(inMemoryDriver().also(drivers::add), clock, io, device)

    /** Two devices of one vault that hold the same source. */
    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = launch(DEVICE)
        tv.makeVault()
        source = tv.registry.add("Panel", SourceAddress("first.invalid"), SourceSecrets.Xtream("first-user", "first-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        other = launch(OTHER)
        tv.admit(other)
        first = tv.tells()
        other.hears(first)
        other.tells()
        later()
        body()
    }

    private fun later() {
        clock.instant += 1.minutes
    }

    private suspend fun JournalBench.tells() = told().let { ReceivedRecords(it.fields, it.entries) }

    private suspend fun JournalBench.hears(vararg told: ReceivedRecords) = told.forEach { assertEquals(true, receiver.receive(it)) }

    private suspend fun JournalBench.sets(host: String, secrets: SourceSecrets?) = registry.update(source, "Panel", SourceAddress(host), null, secrets)

    /** Where the source is, and what would be sent there. */
    private suspend fun JournalBench.access(): List<String?>? = rows.get(source)?.let { row ->
        listOf(row.address()?.host) + listOf(SecretField.USERNAME, SecretField.PASSWORD).map { secrets.get(it.keyOf(source)) }
    }

    /** What every device ends with, the third ones hearing it all in each order. */
    private suspend fun assertAllHold(expected: List<String?>, ofTv: ReceivedRecords, ofOther: ReceivedRecords) {
        tv.hears(ofOther)
        other.hears(ofTv)
        assertEquals(listOf<List<String?>?>(expected, expected), listOf(tv.access(), other.access()))
        val orders = listOf(first, ofTv, ofOther).let { (a, b, c) -> listOf(listOf(a, b, c), listOf(a, c, b), listOf(b, a, c), listOf(b, c, a), listOf(c, a, b), listOf(c, b, a)) }
        orders.forEachIndexed { index, order ->
            val third = launch(THIRD)
            third.hears(*order.toTypedArray())
            assertEquals<List<String?>?>(expected, third.access(), "order $index")
        }
    }

    /** One moved the source to another provider; the other, not knowing, then changed the password at the first one. */
    @Test
    fun aPasswordChangedLaterIsNotSentToTheAddressSetElsewhere() = test {
        other.sets("second.invalid", SourceSecrets.Xtream("second-user", "second-pass"))
        val ofOther = other.tells()
        later()
        tv.sets("first.invalid", SourceSecrets.Xtream("first-user", "later-pass"))
        assertAllHold(listOf("first.invalid", "first-user", "later-pass"), ofTv = tv.tells(), ofOther = ofOther)
    }

    @Test
    fun anAddressSetLaterDoesNotReceiveThePasswordChangedElsewhere() = test {
        tv.sets("first.invalid", SourceSecrets.Xtream("first-user", "later-pass"))
        val ofTv = tv.tells()
        later()
        other.sets("second.invalid", SourceSecrets.Xtream("second-user", "second-pass"))
        assertAllHold(listOf("second.invalid", "second-user", "second-pass"), ofTv, ofOther = other.tells())
    }

    /** The address alone changed: the account goes with it, as the device that changed it knew it. */
    @Test
    fun anAddressChangedAloneTakesTheAccountItWasChangedWith() = test {
        tv.sets("first.invalid", SourceSecrets.Xtream("first-user", "later-pass"))
        val ofTv = tv.tells()
        later()
        other.sets("moved.invalid", null)
        assertAllHold(listOf("moved.invalid", "first-user", "first-pass"), ofTv, ofOther = other.tells())
    }

    /** As when it is moved here: they are those of a provider that it has no more. */
    @Test
    fun theMoviesOfTheFormerAddressGoWithItWhereverItWasChanged() = test {
        fun held() = tv.texts("SELECT key FROM movie") + tv.texts("SELECT value FROM device_setting WHERE key = 'movies_read:$source'")
        tv.sql("INSERT INTO movie (source_id, key, name, extension) VALUES ('$source', 'm1', 'Fictive', 'mkv')")
        tv.sql("INSERT INTO device_setting VALUES ('movies_read:$source', '1', 1)")

        other.sets("first.invalid", SourceSecrets.Xtream("later-user", "later-pass"))
        tv.hears(other.tells())
        assertEquals(listOf("m1"), held(), "of another account: to be read again")

        later()
        other.sets("moved.invalid", null)
        tv.hears(other.tells())
        assertEquals(emptyList(), held())
    }

    /** Only a fault, or a later version, writes one: what remains of it opens nothing, and nothing else completes it. */
    @Test
    fun anAccessWithAPartMissingNeverTakesTheRestElsewhere() = test {
        val held = tv.access()
        for (value in listOf("XTREAM/http/second.invalid//second-user", "XTREAM/http/second.invalid//", "LATER/http/second.invalid//u/p")) {
            later()
            val broken = access(OverlayValue.Text(value))
            tv.hears(broken)
            assertEquals(held, tv.access(), value)
            val third = launch(THIRD)
            third.hears(broken, first)
            assertNull(third.access(), value)
            assertEquals(emptySet(), third.secrets.knownValues(), value)
            // A whole one that comes later opens it, though the rest came long before.
            later()
            val whole = access(OverlayValue.Text("XTREAM/https/third.invalid/%2Fpanel/third-user/third-pass"))
            third.hears(whole)
            assertEquals<List<String?>?>(listOf("third.invalid", "third-user", "third-pass"), third.access(), value)
        }
        // Whole, but for a source of another type.
        for (value in listOf(OverlayValue.Cleared, OverlayValue.Text("M3U/http/second.invalid//fictive"))) {
            later()
            tv.hears(access(value))
            assertEquals(held, tv.access())
            assertNull(tv.secrets.get(SecretField.LIST_URL.keyOf(source)))
        }
    }

    /** What opens it came first, without what makes a source of it. */
    @Test
    fun anAccessWaitsForTheRestOfItsSource() = test {
        val (access, rest) = first.fields.partition { it.field == "access" }
        val third = launch(THIRD)
        third.hears(ReceivedRecords(access, emptyList()))
        assertNull(third.access())
        assertEquals(emptySet(), third.secrets.knownValues())
        third.hears(ReceivedRecords(rest, emptyList()))
        assertEquals(tv.access(), third.access())
        assertEquals(tv.rows.get(source)?.type, third.rows.get(source)?.type)
    }

    /** No device writes one by itself: it opens nothing, and is not to be read in the file either. */
    @Test
    fun aSecretThatComesOutsideItsAccessIsNotUsedNorKeptInClear() = test {
        val held = tv.access()
        val at = Hlc(clock.instant.toEpochMilliseconds(), 0, OTHER)
        tv.hears(ReceivedRecords(listOf(OverlayField("source/$source", "password", OverlayValue.Text("fictive-loose"), at)), emptyList()))
        assertEquals(held, tv.access())
        assertEquals(listOf("0"), tv.texts("SELECT count(value_text) || '' FROM overlay_field WHERE field = 'password'"))
    }

    private fun access(value: OverlayValue) =
        ReceivedRecords(listOf(OverlayField("source/$source", "access", value, Hlc(clock.instant.toEpochMilliseconds(), 0, OTHER))), emptyList())

    private companion object {
        const val OTHER = "11111111-2222-4333-8444-555555555555"
        const val THIRD = "66666666-7777-4888-9999-aaaaaaaaaaaa"
    }
}
