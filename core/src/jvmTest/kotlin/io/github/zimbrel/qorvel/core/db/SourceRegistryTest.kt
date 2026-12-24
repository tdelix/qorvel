package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.model.Subscription
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.DataCipher
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamAccount
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Sources and their secrets together, on the real vault over `source_secret`. Fictive values only. */
class SourceRegistryTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val store = SourceStore(database, FixedClock(FIXED_INSTANT))
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val cipher = AesGcmCipher.sessionKey()

    @AfterTest
    fun closeDriver() = driver.close()

    /** Runs [body] with a vault opened on the stored rows under [cipher], and a registry on it. */
    private fun test(body: suspend CoroutineScope.(SecretVault, SourceRegistry) -> Unit) = testScope.runTest {
        val vault = openVault()
        body(vault, SourceRegistry(store, vault, io))
    }

    private suspend fun openVault(cipher: DataCipher = this.cipher) = CipherSecretVault.open(cipher, store, io)

    @Test
    fun twoSourcesOfTheSameTypeKeepTheirOwnSecrets() = test { vault, registry ->
        val first = registry.add("First", ADDRESS, SourceSecrets.Xtream("fictive-user-1", "fictive-pass-1"), XtreamStreamFormat.HLS)
        val second = registry.add("Second", ADDRESS, SourceSecrets.Xtream("fictive-user-2", "fictive-pass-2"))

        assertEquals(listOf(first to "First", second to "Second"), registry.all().map { it.id to it.name })
        assertEquals(setOf(SourceType.XTREAM), registry.all().map { it.type }.toSet())
        assertEquals(listOf(ADDRESS, ADDRESS), registry.all().map { it.address() })
        assertEquals(XtreamStreamFormat.HLS, registry.all().first().stream_format_override)
        assertEquals("fictive-user-1", vault.get(SecretField.USERNAME.keyOf(first)))
        assertEquals("fictive-pass-1", vault.get(SecretField.PASSWORD.keyOf(first)))
        assertEquals("fictive-user-2", vault.get(SecretField.USERNAME.keyOf(second)))
        assertEquals("fictive-pass-2", openVault().get(SecretField.PASSWORD.keyOf(second)), "after a restart")
    }

    @Test
    fun noSecretIsInTheSourceTable() = test { _, registry ->
        registry.add("M3U", SourceAddress("example.invalid"), M3U)
        registry.add("Xtream", ADDRESS, XTREAM)
        registry.add("Stalker", SourceAddress("example.invalid", basePath = "/portal.php"), STALKER)

        val cells = rawCells("SELECT * FROM source", columns = 16)
        assertTrue(cells.any { it == "example.invalid" }, "the scan reads nothing")
        listOf(M3U, XTREAM, STALKER).flatMap { it.fields().values }.forEach { secret ->
            assertFalse(cells.any { secret in it }, "a secret is in the source table")
        }
    }

    @Test
    fun aPathSegmentEqualToASecretIsRefusedBeforeAnythingIsWritten() = test { vault, registry ->
        listOf(XTREAM to "fictive-user", XTREAM to "fictive-pass", STALKER to "FICTIVESERIAL").forEach { (secrets, value) ->
            val failure = assertFailsWith<IllegalArgumentException> {
                registry.add("Leaky", SourceAddress("example.invalid", basePath = "/panel/$value"), secrets)
            }
            assertFalse(value in failure.message.orEmpty(), "the message quotes the secret")
        }
        // The path of a list is part of its address, which is secret whole.
        assertFailsWith<IllegalArgumentException> { registry.add("List", SourceAddress("example.invalid", basePath = "/list"), M3U) }

        assertEquals(emptyList(), registry.all())
        assertEquals(emptySet(), vault.knownValues())
        assertEquals(emptyMap(), store.allSecrets())
    }

    @Test
    fun anXtreamOrStalkerSourceNeedsAnAddressAnM3uListDoesNot() = test { _, registry ->
        assertFailsWith<IllegalArgumentException> { registry.add("Xtream", null, XTREAM) }
        assertFailsWith<IllegalArgumentException> { registry.add("Stalker", null, STALKER) }

        registry.add("List", null, M3U)
        assertEquals(listOf("List"), registry.all().map { it.name })
    }

    @Test
    fun anUpdateWithoutSecretsKeepsThemAndChecksThePathAgainstThem() = test { vault, registry ->
        val id = registry.add("Before", ADDRESS, XTREAM)

        registry.update(id, "After", SourceAddress("moved.invalid", "https", "/panel"), XtreamStreamFormat.HLS)
        val source = store.get(id)!!
        assertEquals("After", source.name)
        assertEquals("https://moved.invalid/panel", source.address()?.url)
        assertEquals(XtreamStreamFormat.HLS, source.stream_format_override)
        assertEquals("fictive-user", vault.get(SecretField.USERNAME.keyOf(id)))

        assertFailsWith<IllegalArgumentException> {
            registry.update(id, "Leaky", SourceAddress("moved.invalid", basePath = "/fictive-pass"), null)
        }
        assertEquals(source, store.get(id))
    }

    @Test
    fun anUpdateWithSecretsReplacesThemAndForgetsTheLastFetch() = test { vault, registry ->
        val id = registry.add("Source", ADDRESS, XTREAM)
        driver.execute(null, "UPDATE source SET etag = 'e'", 0)

        registry.update(id, "Source", ADDRESS, null, SourceSecrets.Xtream("new-user", "new-pass"))

        assertEquals(setOf("new-user", "new-pass"), vault.knownValues())
        assertEquals(setOf("new-user", "new-pass"), openVault().knownValues())
        assertNull(store.get(id)!!.etag)
    }

    @Test
    fun anUpdateOfAnUnknownSourceOrWithSecretsOfAnotherTypeWritesNothing() = test { vault, registry ->
        val id = registry.add("Source", ADDRESS, XTREAM)
        val before = store.get(id)

        assertFailsWith<IllegalArgumentException> { registry.update("unknown", "Source", ADDRESS, null, XTREAM) }
        assertFailsWith<IllegalArgumentException> { registry.update(id, "Renamed", ADDRESS, null, STALKER) }
        assertFailsWith<IllegalArgumentException> { registry.update(id, "Renamed", null, null) }
        assertFailsWith<IllegalArgumentException> {
            registry.update(id, "Renamed", SourceAddress("example.invalid", basePath = "/new-user"), null, SourceSecrets.Xtream("new-user", "new-pass"))
        }

        assertEquals(before, store.get(id))
        assertEquals(setOf("fictive-user", "fictive-pass"), vault.knownValues())
        assertEquals(setOf(id), store.allSecrets().keys)
    }

    @Test
    fun secretsReplacedInAMemoryOnlySessionDoNotComeBackWithTheKey() = test { _, registry ->
        val id = registry.add("Source", ADDRESS, XTREAM)
        val memoryOnly = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)

        SourceRegistry(store, memoryOnly, io)
            .update(id, "Source", SourceAddress("moved.invalid"), null, SourceSecrets.Xtream("new-user", "new-pass"))

        assertEquals("new-user", memoryOnly.get(SecretField.USERNAME.keyOf(id)))
        // The Keystore key is back at the next launch.
        assertEquals(emptySet(), openVault().knownValues())
    }

    @Test
    fun anUpdateWhoseSecretsTheVaultLostChecksThePathWhenTheyAreGivenAgain() = test { _, registry ->
        val id = registry.add("Source", ADDRESS, XTREAM)
        val afterRestart = SourceRegistry(store, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), io)
        val address = SourceAddress("example.invalid", basePath = "/fictive-user")

        afterRestart.update(id, "Source", address, null)
        assertEquals(address, store.get(id)!!.address())

        assertFailsWith<IllegalArgumentException> { afterRestart.update(id, "Source", address, null, XTREAM) }
    }

    @Test
    fun deletingASourceEmptiesTheOpenVaultAndItsCache() = test { vault, registry ->
        val deleted = registry.add("To delete", ADDRESS, XTREAM)
        val kept = registry.add("To keep", SourceAddress("example.invalid", basePath = "/portal.php"), STALKER)
        val channels = ChannelStore(database, vault, io)
        listOf(deleted, kept).forEach { id ->
            val channel = ReadChannel(key = "c", name = "Channel", groupKey = "g", stream = StreamRef.ProviderId("1"))
            channels.replaceCache(id, listOf(ReadCategory("g", "Group", 0)), listOf(channel), listOf("http://example.invalid/guide.xml"))
            channels.stage(id, channels.seal(id, listOf(IndexedValue(0, channel))))
        }

        registry.delete(deleted)

        SecretField.entries.forEach { assertNull(vault.get(it.keyOf(deleted))) }
        assertEquals(STALKER.fields().values.toSet(), vault.knownValues())
        assertEquals(listOf(kept), registry.all().map { it.id })
        assertEquals(setOf(kept), store.allSecrets().keys)
        assertEquals(emptyList(), channels.groups(deleted))
        assertEquals(CacheRead.Readable(emptyList()), channels.channelsInGroup(deleted, "g"))
        assertEquals(CacheRead.Readable(emptyList()), channels.announcedGuides(deleted))
        assertEquals(listOf(kept), rawCells("SELECT source_id FROM channel_import", 1))
        assertEquals(1, (channels.announcedGuides(kept) as CacheRead.Readable).value.size)
        assertEquals(1, channels.groups(kept).size)
        assertEquals(1, (channels.channelsInGroup(kept, "g") as CacheRead.Readable).value.size)
    }

    @Test
    fun deletingASourceRemovesARowTheVaultCannotOpen() = test { _, registry ->
        val id = registry.add("Source", ADDRESS, XTREAM)

        SourceRegistry(store, openVault(AesGcmCipher.sessionKey()), io).delete(id)

        assertNull(store.get(id))
        assertEquals(emptyMap(), store.allSecrets())
    }

    @Test
    fun aVaultFailingOnTheSecondFieldLeavesNoSourceBehindAnAdd() = test { _, _ ->
        val vault = openVault(failingAfter(1))

        assertFailsWith<IllegalStateException> { SourceRegistry(store, vault, io).add("Source", ADDRESS, XTREAM) }

        assertEquals(emptyList(), store.all())
        assertEquals(emptySet(), vault.knownValues())
        assertEquals(emptyMap(), store.allSecrets())
        assertEquals(emptyList(), deletedSources(), "nobody ever knew it")
    }

    @Test
    fun aDeletedSourceIsNotedForTheOtherDevicesAndOneTakenBackIsNot() = test { vault, registry ->
        val deleted = registry.add("Source", ADDRESS, XTREAM)
        val discarded = registry.add("Source", ADDRESS, XTREAM)

        registry.delete(deleted)
        registry.discard(discarded)

        assertEquals(emptyList(), store.all())
        assertEquals(emptySet(), vault.knownValues())
        assertEquals(emptyMap(), store.allSecrets())
        assertEquals(listOf(deleted), deletedSources())
    }

    private fun deletedSources() = database.overlaySetQueries.selectElements("deleted_sources").executeAsList()

    @Test
    fun aVaultFailingOnTheSecondFieldOfAnUpdateLeavesNoMixedSecrets() = test { _, registry ->
        val id = registry.add("Source", ADDRESS, XTREAM)
        // Emptying the two stored fields seals once, writing the first new one seals again.
        val vault = openVault(failingAfter(2))

        assertFailsWith<IllegalStateException> {
            SourceRegistry(store, vault, io).update(id, "Source", ADDRESS, null, SourceSecrets.Xtream("new-user", "new-pass"))
        }

        assertNotNull(store.get(id))
        assertEquals(emptySet(), vault.knownValues())
        assertEquals(emptyMap(), store.allSecrets())
    }

    @Test
    fun anAddWhoseCallerLeavesIsWrittenWhole() = test { _, _ ->
        lateinit var caller: Job
        val vault = openVault(HookedCipher(cipher) { caller.cancel() })
        caller = launch { SourceRegistry(store, vault, io).add("Source", ADDRESS, XTREAM) }

        caller.join()

        assertTrue(caller.isCancelled)
        assertEquals(1, store.all().size)
        assertEquals(setOf("fictive-user", "fictive-pass"), openVault().knownValues())
    }

    @Test
    fun anOpenedSourceComesWithItsSecretsOrNoneWhenOneIsMissing() = test { vault, registry ->
        val id = registry.add("Source", ADDRESS, XTREAM)

        val opened = registry.open(id)!!
        assertEquals(id, opened.source.id)
        assertEquals(XTREAM.fields(), opened.secrets?.fields())
        assertEquals("OpenedSource(type=XTREAM, secrets=SourceSecrets.Xtream)", opened.toString())

        vault.remove(SecretField.PASSWORD.keyOf(id))
        assertNull(registry.open(id)!!.secrets)
        assertNull(registry.open("unknown"))
    }

    @Test
    fun aBlockRunsOnlyWhileTheAddressAndTheSecretsStayTheOpenedOnes() = test { _, registry ->
        val id = registry.add("Source", ADDRESS, XTREAM)
        val opened = registry.open(id)!!

        registry.update(id, "Renamed", ADDRESS, XtreamStreamFormat.HLS)
        registry.setOffset(id, -30)
        assertEquals("ran", registry.ifUnchanged(opened) { "ran" })

        registry.update(id, "Renamed", ADDRESS, null, SourceSecrets.Xtream("new-user", "new-pass"))
        assertNull(registry.ifUnchanged(opened) { "ran" })

        val reopened = registry.open(id)!!
        registry.update(id, "Renamed", SourceAddress("moved.invalid"), null)
        assertNull(registry.ifUnchanged(reopened) { "ran" })

        val last = registry.open(id)!!
        registry.delete(id)
        assertNull(registry.ifUnchanged(last) { "ran" })
    }

    @Test
    fun aRefreshIntervalIsKeptAtSixHoursOrMoreAndChangesNothingElse() = test { _, registry ->
        val id = registry.add("Panel", ADDRESS, XTREAM)
        database.sourceQueries.updateRefreshedAt(7L, id)
        val opened = registry.open(id)!!
        assertEquals(24.hours.inWholeMilliseconds, opened.source.refresh_interval_ms)

        registry.setRefreshInterval(id, 1.hours)
        assertEquals(6.hours.inWholeMilliseconds, registry.open(id)!!.source.refresh_interval_ms)
        registry.setRefreshInterval(id, 48.hours)

        val changed = registry.open(id)!!.source
        assertEquals(48.hours.inWholeMilliseconds, changed.refresh_interval_ms)
        assertEquals(7L, changed.last_refreshed_at)
        assertEquals("ran", registry.ifUnchanged(opened) { "ran" })
    }

    @Test
    fun theLimitOfAListOrAPortalIsTheUsersAndAtLeastOne() = test { _, registry ->
        val portal = SourceAddress("example.invalid", basePath = "/portal.php")
        listOf(registry.add("List", null, M3U), registry.add("Portal", portal, STALKER)).forEach { id ->
            val opened = registry.open(id)!!
            assertEquals(1L, opened.source.max_connections)

            registry.setMaxConnections(id, 3)
            assertEquals(opened.source.copy(max_connections = 3L), registry.open(id)!!.source)
            assertEquals("ran", registry.ifUnchanged(opened) { "ran" })

            registry.setMaxConnections(id, 0)
            assertEquals(1L, registry.open(id)!!.source.max_connections)
        }
        registry.setMaxConnections("unknown", 2)
    }

    /** The next refresh would write the provider's number over it. */
    @Test
    fun theLimitOfAnXtreamAccountIsNotTheUsers() = test { _, registry ->
        val id = registry.add("Panel", ADDRESS, XTREAM)

        assertFailsWith<IllegalArgumentException> { registry.setMaxConnections(id, 3) }

        assertEquals(1L, registry.open(id)!!.source.max_connections)
    }

    @Test
    fun anAccountGivesItsSourceItsLimitAndItsFormatAndNothingElse() = test { _, registry ->
        val id = registry.add("Panel", ADDRESS, XTREAM, XtreamStreamFormat.TS)
        val opened = registry.open(id)!!

        registry.noteAccount(opened, account(maxConnections = 4, formats = setOf(XtreamStreamFormat.HLS)))
        assertEquals(
            opened.source.copy(max_connections = 4L, stream_format = XtreamStreamFormat.HLS, subscription = Subscription.ENDLESS),
            registry.open(id)!!.source,
        )

        listOf(null, 0, -1).forEach { told ->
            registry.noteAccount(opened, account(maxConnections = 4, formats = emptySet()))
            registry.noteAccount(opened, account(maxConnections = told, formats = emptySet()))
            val source = registry.open(id)!!.source
            assertEquals(1L to XtreamStreamFormat.TS, source.max_connections to source.stream_format, "told $told")
        }
    }

    @Test
    fun whatAnAccountSaidIsNotKeptOnceItsSourceChanged() = test { _, registry ->
        val id = registry.add("Panel", ADDRESS, XTREAM)
        val opened = registry.open(id)!!
        registry.update(id, "Panel", ADDRESS, null, SourceSecrets.Xtream("new-user", "new-pass"))

        registry.noteAccount(opened, account(maxConnections = 4, formats = setOf(XtreamStreamFormat.HLS)))

        val source = registry.open(id)!!.source
        assertEquals(1L to null, source.max_connections to source.stream_format)
    }

    @Test
    fun anAccountTellsTheEndOfItsSubscriptionOrThatItHasNone() = test { _, registry ->
        val id = registry.add("Panel", ADDRESS, XTREAM)
        val opened = registry.open(id)!!
        val end = Instant.parse("2027-03-01T00:00:00Z")

        registry.noteAccount(opened, account(maxConnections = 2, formats = emptySet(), expiresAt = end))
        assertEquals(Subscription.ENDS to end.toEpochMilliseconds(), subscriptionOf(registry, id))

        registry.noteAccount(opened, account(maxConnections = 2, formats = emptySet()))
        assertEquals(Subscription.ENDLESS to null, subscriptionOf(registry, id))
    }

    @Test
    fun anExpiredAccountKeepsTheEndItsRefusalGaveAndNoOtherOne() = test { _, registry ->
        val id = registry.add("Panel", ADDRESS, XTREAM)
        val opened = registry.open(id)!!
        val end = Instant.parse("2026-11-01T00:00:00Z")
        registry.noteAccount(opened, account(maxConnections = 2, formats = emptySet(), expiresAt = Instant.parse("2027-03-01T00:00:00Z")))

        registry.noteExpiry(opened, end)
        assertEquals(Subscription.EXPIRED to end.toEpochMilliseconds(), subscriptionOf(registry, id))
        assertEquals(2L, registry.open(id)!!.source.max_connections, "the rest of the account stays")

        // A date known before may be to come: the account would read as expired on a day still ahead.
        registry.noteExpiry(opened, endedAt = null)
        assertEquals(Subscription.EXPIRED to null, subscriptionOf(registry, id))
    }

    @Test
    fun anExpiryIsNotKeptOnceItsSourceChanged() = test { _, registry ->
        val id = registry.add("Panel", ADDRESS, XTREAM)
        val opened = registry.open(id)!!
        registry.update(id, "Panel", ADDRESS, null, SourceSecrets.Xtream("new-user", "new-pass"))

        registry.noteExpiry(opened, Instant.parse("2026-11-01T00:00:00Z"))

        assertEquals(null to null, subscriptionOf(registry, id))
    }

    private suspend fun subscriptionOf(registry: SourceRegistry, id: String) = registry.open(id)!!.source.let { it.subscription to it.subscription_end }

    private fun account(maxConnections: Int?, formats: Set<XtreamStreamFormat>, expiresAt: Instant? = null) =
        XtreamAccount("Active", expiresAt, maxConnections, activeConnections = 0, outputFormats = formats)

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun theSourcesAreTold() = test { _, registry ->
        val told = mutableListOf<List<Pair<String, Long>>>()
        val telling = launch { registry.observe().collect { told += it.map { source -> source.name to source.refresh_interval_ms } } }
        testScope.runCurrent()
        val id = registry.add("Panel", ADDRESS, XTREAM)
        testScope.runCurrent()
        registry.setRefreshInterval(id, 12.hours)
        testScope.runCurrent()
        registry.delete(id)
        testScope.runCurrent()
        telling.cancel()

        val day = 24.hours.inWholeMilliseconds
        assertEquals(listOf(emptyList(), listOf("Panel" to day), listOf("Panel" to day / 2), emptyList()), told.withoutRepeats())
    }

    /** A change may be told more than once. */
    private fun <T> List<T>.withoutRepeats(): List<T> = filterIndexed { index, value -> index == 0 || this[index - 1] != value }

    /** [cipher], running [beforeSeal] before each encryption. */
    private class HookedCipher(private val cipher: DataCipher, private val beforeSeal: () -> Unit) : DataCipher by cipher {
        override fun seal(plain: ByteArray): ByteArray {
            beforeSeal()
            return cipher.seal(plain)
        }
    }

    /** [cipher] failing after [seals] encryptions, as an unstable Keystore does. */
    private fun failingAfter(seals: Int): DataCipher {
        var left = seals
        return HookedCipher(cipher) { check(left-- > 0) { "keystore unavailable" } }
    }

    /** Every cell of [sql] as text, nulls left out. */
    private fun rawCells(sql: String, columns: Int): List<String> = driver.executeQuery(
        identifier = null,
        sql = sql,
        mapper = { cursor ->
            val cells = mutableListOf<String>()
            while (cursor.next().value) (0 until columns).mapNotNullTo(cells) { cursor.getString(it) }
            QueryResult.Value(cells)
        },
        parameters = 0,
    ).value

    private companion object {
        val ADDRESS = SourceAddress("example.invalid", "https", "/panel")
        val M3U = SourceSecrets.M3u("http://example.invalid/fictive-user/fictive-pass/list.m3u")
        val XTREAM = SourceSecrets.Xtream("fictive-user", "fictive-pass")
        val STALKER = SourceSecrets.Stalker("00:1A:79:00:00:01", "FICTIVESERIAL")
    }
}
