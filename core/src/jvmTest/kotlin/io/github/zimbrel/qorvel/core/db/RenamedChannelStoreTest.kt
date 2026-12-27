package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason.LOGO
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason.NAME
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason.STREAM
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.days

/** What the channels a list lost became in it, from one refresh to the next. Fictive values only. */
class RenamedChannelStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val sources = SourceStore(database, FixedClock(FIXED_INSTANT))
    private val sourceId = sources.add(SourceType.M3U, "Fictive", SourceAddress("example.invalid"))
    private var vault = newVault()

    @AfterTest
    fun closeDriver() = driver.close()

    private fun newVault() = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private fun channel(name: String, stream: String = name, logo: String? = null, group: String? = null, key: String = "name:$name") =
        ReadChannel(key = key, name = name, stream = StreamRef.Address("http://$USER:$PASSWORD@s.invalid/$stream.ts?token=$PASSWORD"), groupKey = group, logoUrl = logo)

    private suspend fun import(day: Int, vararg list: ReadChannel, to: String = sourceId) {
        ChannelStore(database, vault, io).replaceCache(to, GROUPS, list.toList(), refreshedAt = FIXED_INSTANT + day.days)
    }

    private suspend fun found(of: String = sourceId) = RenamedChannelStore(database, vault, io).find(of)

    private suspend fun names(of: String = sourceId) = found(of).map { "${it.goneName} > ${it.newName}" }

    private fun changeAddress() = sources.update(sourceId, "Fictive", SourceAddress("other.invalid"), streamFormatOverride = null)

    private fun changeSecrets() = sources.update(sourceId, "Fictive", SourceAddress("example.invalid"), streamFormatOverride = null, newSecrets = true)

    private fun rows() = driver.rows("SELECT name FROM sqlite_master WHERE type = 'table'").map { it.single()!! }
        .associateWith { driver.rows("SELECT * FROM \"$it\"") }

    @Test
    fun theChannelsThatWereRenamedAreFoundWithTheirReasons() = test {
        import(0, channel("Alpha", logo = "http://l.invalid/1"), channel("Bravo HD", group = "news"), channel("Charlie", logo = "http://l.invalid/3"), channel("Stays"))
        assertEquals(emptyList(), names())

        import(
            1, channel("Omega", stream = "Alpha", logo = "http://l.invalid/1"), channel("FR| Bravo HD", stream = "b", group = "news"),
            channel("Delta Channel", stream = "d", logo = "http://l.invalid/3"), channel("Stays"), channel("Stranger"),
        )

        val found = found()
        assertEquals(listOf("name:Alpha > name:Omega", "name:Bravo HD > name:FR| Bravo HD", "name:Charlie > name:Delta Channel"), found.map { "${it.goneKey} > ${it.newKey}" })
        assertEquals(listOf(setOf(STREAM, LOGO), setOf(NAME), setOf(LOGO)), found.map { it.reasons })
        assertEquals(listOf(93, 83, 60), found.map { it.score })
    }

    @Test
    fun falseFriendsAreNotProposed() = test {
        import(0, channel("TF1", logo = "http://l.invalid/1"), channel("Stays"))
        import(1, channel("TF1 Séries Films", logo = "http://l.invalid/1"), channel("Stays"))
        assertEquals(emptyList(), names())
    }

    /** An Xtream or a Stalker source tells its streams apart by an identifier, which is not encrypted. */
    @Test
    fun theIdentifierOfTheProviderTellsTheStream() = test {
        fun given(name: String, key: String) = ReadChannel(key = key, name = name, stream = StreamRef.ProviderId("12"))
        import(0, given("Alpha", "a"))
        import(1, given("Omega", "b"))
        assertEquals(listOf(setOf(STREAM)), found().map { it.reasons })
    }

    /** The old name may go before or after the new one comes. */
    @Test
    fun theTwoNeedNotBeInOneRefresh() = test {
        import(0, channel("Alpha"), channel("Bravo"), channel("Stays"))
        import(1, channel("Bravo"), channel("Stays"))
        assertEquals(emptyList(), names())
        import(2, channel("Bravo"), channel("Bravo HD"), channel("Stays"))
        assertEquals(emptyList(), names(), "nothing like it is gone")
        import(3, channel("Bravo HD"), channel("Alpha HD"), channel("Stays"))
        assertEquals(setOf("Alpha > Alpha HD", "Bravo > Bravo HD"), names().toSet())
        // Nothing but a refresh changes it.
        import(4, channel("Bravo HD"), channel("Alpha HD"), channel("Stays"))
        assertEquals(setOf("Alpha > Alpha HD", "Bravo > Bravo HD"), names().toSet())
    }

    @Test
    fun aChannelThatIsBackOrThatWasThereIsNotProposed() = test {
        import(0, channel("Alpha"), channel("Bravo"), channel("Bravo HD"))
        import(1, channel("Alpha HD"), channel("Bravo HD"))
        assertEquals(listOf("Alpha > Alpha HD"), names(), "Bravo HD was there before")

        import(2, channel("Alpha"), channel("Alpha HD"), channel("Bravo HD"))
        assertEquals(emptyList(), names(), "Alpha is back")

        import(3, channel("Alpha"), channel("Bravo HD"))
        assertEquals(emptyList(), names(), "Alpha HD is gone")
    }

    /** What is there after may come from another provider, whose channels have the same names. */
    @Test
    fun nothingIsProposedAcrossAChangeOfAddress() = nothingIsProposedAcross { changeAddress() }

    @Test
    fun nothingIsProposedAcrossAChangeOfSecrets() = nothingIsProposedAcross { changeSecrets() }

    private fun nothingIsProposedAcross(change: () -> Unit) = test {
        import(0, channel("Alpha"), channel("Bravo"), channel("Stays"))
        import(1, channel("Alpha HD"), channel("Bravo"), channel("Stays"))
        assertEquals(listOf("Alpha > Alpha HD"), names())

        change()
        assertEquals(emptyList(), names(), "not even before the next refresh")
        import(2, channel("FR| Alpha"), channel("FR| Bravo"), channel("Stays"), channel("Charlie"))
        assertEquals(emptyList(), names())
        import(3, channel("FR| Alpha"), channel("Bravo 4K"), channel("Stays"), channel("Charlie"))
        assertEquals(listOf("FR| Bravo > Bravo 4K"), names(), "from then on, its own changes only")
        import(4, channel("FR| Alpha"), channel("Bravo 4K"), channel("Stays"), channel("Charlie HD"), channel("Alpha 4K"))
        assertEquals(setOf("FR| Bravo > Bravo 4K", "Charlie > Charlie HD"), names().toSet())
    }

    @Test
    fun whatCameBeforeAChangeOfAddressIsNoNewsAfterIt() = test {
        import(0, channel("Stays"))
        import(1, channel("Stays"), channel("Alpha HD"))
        changeAddress()
        import(2, channel("Stays"), channel("Alpha HD"), channel("Alpha"))
        import(3, channel("Stays"), channel("Alpha HD"))
        assertEquals(emptyList(), names())
    }

    /** A vault that lost its key no longer opens what is gone, its logo no more than its stream: its name still tells. */
    @Test
    fun aChannelUnderAFormerKeyIsFoundByItsName() = test {
        val logo = "http://l.invalid/1"
        import(0, channel("Alpha", logo = logo), channel("Bravo"), channel("Stays"))
        vault = newVault()
        import(1, channel("Omega", stream = "Alpha", logo = logo), channel("Bravo HD", stream = "Bravo"), channel("Stays"))
        assertEquals(listOf("Bravo > Bravo HD" to setOf(NAME)), found().map { "${it.goneName} > ${it.newName}" to it.reasons })
    }

    @Test
    fun aLogoAnotherChannelHasTellsNothing() = test {
        val logo = "http://l.invalid/all"
        import(0, channel("Alpha", logo = logo), channel("Stays", logo = logo))
        import(1, channel("Omega", logo = logo), channel("Stays", logo = logo))
        assertEquals(emptyList(), names())
    }

    /** The one of a channel that is off the air; or the token alone tells the channel, and it is not compared. */
    @Test
    fun aStreamAnotherChannelHasTellsNothing() = test {
        fun given(name: String, address: String) = ReadChannel(key = name, name = name, stream = StreamRef.Address(address))
        val stay = (1..12).map { given("Stays $it", "http://s.invalid/play.m3u8?token=$it") }.toTypedArray()
        import(0, given("TF1", "http://s.invalid/play.m3u8?token=a"), *stay)
        import(1, given("TF1 Séries Films", "http://s.invalid/play.m3u8?token=b"), *stay)
        assertEquals(emptyList(), names())
    }

    /** Past what is decrypted, the names and the logos still tell. */
    @Test
    fun onlyTheLastAddressesAreRead() = test {
        import(0, channel("Alpha"), channel("Bravo"), channel("Charlie"), channel("Stays"))
        import(1, channel("Omega", stream = "Alpha"), channel("Bravo HD"), channel("Charlie"), channel("Stays"))
        import(2, channel("Omega", stream = "Alpha"), channel("Bravo HD"), channel("Delta", stream = "Charlie"), channel("Stays"))
        suspend fun names(maxDecrypted: Int) = RenamedChannelStore(database, vault, io, maxDecrypted).find(sourceId).map { "${it.goneName} > ${it.newName}" }.toSet()
        assertEquals(setOf("Alpha > Omega", "Bravo > Bravo HD", "Charlie > Delta"), names(maxDecrypted = 5))
        assertEquals(setOf("Bravo > Bravo HD", "Charlie > Delta"), names(maxDecrypted = 1))
    }

    @Test
    fun aChannelIsNoNewsForEver() = test {
        import(0, channel("Alpha"), channel("Bravo"), channel("Stays"))
        import(1, channel("Alpha"), channel("Bravo"), channel("Bravo HD"), channel("Stays"))
        ChannelStore(database, vault, io).noteUnchanged(sourceId, FIXED_INSTANT + 92.days)
        assertEquals(emptyList(), driver.rows("SELECT * FROM channel_appeared"))
        import(93, channel("Bravo HD"), channel("Alpha HD"), channel("Stays"))
        assertEquals(listOf("Alpha > Alpha HD"), names())
    }

    @Test
    fun eachSourceHasItsOwn() = test {
        val other = sources.add(SourceType.M3U, "Other", SourceAddress("second.invalid"))
        import(0, channel("Alpha"), channel("Stays"))
        import(0, channel("Bravo"), channel("Stays"), to = other)
        import(1, channel("Bravo HD"), channel("Stays"))
        import(1, channel("Bravo 4K"), channel("Stays"), to = other)
        assertEquals(emptyList(), names())
        assertEquals(listOf("Bravo > Bravo 4K"), names(other))

        changeAddress()
        import(2, channel("Stays"))
        sources.delete(sourceId)
        assertEquals(emptyList(), names())
        assertEquals(listOf(listOf<String?>(other)), driver.rows("SELECT DISTINCT source_id FROM channel_appeared"))
        assertEquals(emptyList(), driver.rows("SELECT key FROM device_setting WHERE key LIKE '%$sourceId%'"))
        assertEquals(listOf("Bravo > Bravo 4K"), names(other))
    }

    /** Finding is not applying: the user is to be asked first. */
    @Test
    fun nothingIsWrittenNorToldOfAnAddress() = test {
        import(0, channel("Alpha", logo = "http://l.invalid/$PASSWORD"), channel("Stays"))
        import(1, channel("Omega", stream = "Alpha", logo = "http://l.invalid/$PASSWORD"), channel("Stays"))
        val before = rows()

        assertFalse(PASSWORD in found().single().toString())

        assertEquals(before, rows())
        assertFalse(PASSWORD in rows().toString())
    }

    private companion object {
        const val USER = "fictive-user"
        const val PASSWORD = "fictive-pass"
        val GROUPS = listOf(ReadCategory("news", "All the news", 0))
    }
}
