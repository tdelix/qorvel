package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.CatchupMode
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
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem

/** What a refresh writes of a list already there. Fictive values only. */
class ChannelDifferenceTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val store = storeUnder(newVault())
    private val sourceId = SourceStore(database, FixedClock(FIXED_INSTANT)).add(SourceType.M3U, "Fictive", SourceAddress("example.invalid"))
    private val matches = EpgMatchStore(database, io)
    private val lists = EffectiveListStore(database, newVault(), io)
    private val classifier = ChannelClassifier(database, DeviceSettingStore(database, FixedClock(FIXED_INSTANT)), io)

    init {
        database.profileQueries.insertIfEmpty("me", "Me", 1L, 1L)
    }

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private fun newVault(): SecretVault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)

    private fun storeUnder(vault: SecretVault) = ChannelStore(database, vault, io)

    private suspend fun import(
        vararg list: ReadChannel,
        groups: List<ReadCategory> = GROUPS,
        guides: List<String> = listOf(GUIDE),
        day: Int = 0,
    ) = store.replaceCache(sourceId, groups, list.toList(), guides, FIXED_INSTANT + day.days)

    /** Notes the channels written from now on, each with how. */
    private fun watchWrites() {
        driver.execute(null, "CREATE TABLE written (what TEXT)", 0)
        driver.execute(null, "CREATE TRIGGER on_insert AFTER INSERT ON channel BEGIN INSERT INTO written VALUES ('wrote ' || NEW.key); END", 0)
        watchUpdates()
        driver.execute(null, "CREATE TRIGGER on_delete AFTER DELETE ON channel BEGIN INSERT INTO written VALUES ('deleted ' || OLD.key); END", 0)
    }

    private fun watchUpdates() =
        driver.execute(null, "CREATE TRIGGER on_update AFTER UPDATE ON channel BEGIN INSERT INTO written VALUES ('touched ' || NEW.key); END", 0)

    private fun written(): Set<String?> =
        driver.rows("SELECT what FROM written").map { it.single() }.toSet().also { driver.execute(null, "DELETE FROM written", 0) }

    private fun column(name: String): Map<String?, String?> = driver.rows("SELECT key, hex($name), $name IS NULL FROM channel").associate { it[0] to it[1].takeIf { _ -> it[2] == "0" } }

    private suspend fun names() = store.names(sourceId).map { it.name }

    private fun isClassificationAsked() = driver.rows("SELECT 1 FROM classification_due").isNotEmpty()

    /** The list is made and its channels are classified: nothing is left to do. */
    private suspend fun settle() {
        // Those whose classification changes are written too: they would tell nothing of an import.
        driver.execute(null, "DROP TRIGGER IF EXISTS on_update", 0)
        classifier.classifyDue()
        assertTrue(lists.compute("me"))
        assertEquals(false to true, isClassificationAsked() to isListCurrent())
    }

    private suspend fun isListCurrent() = assertNotNull(lists.read("me", ListGrouping.PROVIDER)).isCurrent

    @Test
    fun theSameListWritesNothing() = test {
        val list = arrayOf(ONE, TWO, THREE)
        import(*list)
        settle()
        listOf("channel", "provider_group", "source_guide", "classification_due", "effective_list", "epg_match").forEach { table ->
            listOf("INSERT", "UPDATE", "DELETE").forEach { write ->
                driver.execute(null, "CREATE TRIGGER no_${write}_$table BEFORE $write ON $table BEGIN SELECT RAISE(ABORT, '$write $table'); END", 0)
            }
        }

        assertEquals(3, import(*list, day = 1))

        assertEquals(false to true, isClassificationAsked() to isListCurrent())
        assertEquals((FIXED_INSTANT + 1.days).toEpochMilliseconds(), database.sourceQueries.selectById(sourceId).executeAsOne().last_refreshed_at)
        assertEquals(emptyList(), driver.rows("SELECT * FROM channel_import"))
    }

    @Test
    fun onlyTheChannelsThatDifferAreWritten() = test {
        import(ONE, TWO, THREE)
        settle()
        watchWrites()
        val ciphers = column("stream_cipher")

        import(ONE, TWO.copy(name = "Second"), THREE)
        assertEquals(setOf<String?>("wrote two"), written(), "renamed")
        assertEquals(listOf("One", "Second", "Three"), names())
        assertEquals(ciphers.filterKeys { it != "two" }, column("stream_cipher").filterKeys { it != "two" })
        assertEquals(true to false, isClassificationAsked() to isListCurrent())

        settle()
        watchUpdates()
        import(ONE, TWO.copy(name = "Second"), THREE.copy(groupKey = "news"))
        assertEquals(setOf<String?>("wrote three"), written(), "in another group")
        assertEquals(listOf("one", "three"), store.channelsInGroup(sourceId, "news").readable().map { it.key })
        assertEquals(true to false, isClassificationAsked() to isListCurrent())

        settle()
        watchUpdates()
        import(ONE, TWO.copy(name = "Second"), THREE.copy(groupKey = "news"), FOUR)
        assertEquals(setOf<String?>("wrote four"), written(), "added")
        assertEquals(listOf("One", "Second", "Three", "Four"), names())
        assertEquals(true to false, isClassificationAsked() to isListCurrent())
    }

    /** Whatever a channel holds, read back as delivered. */
    @Test
    fun noChangeOfAChannelGoesUnseen() = test {
        val values = listOf(ReadChannel::class, Catchup::class).map { type -> type.java.declaredMethods.count { it.name.startsWith("component") } }
        assertEquals(listOf(14, 3), values, "a new value is to be compared too")
        val address = ONE.stream as StreamRef.Address
        val others = listOf(
            ONE.copy(name = "Other"), ONE.copy(number = 8), ONE.copy(number = null), ONE.copy(groupKey = null), ONE.copy(logoUrl = null),
            ONE.copy(tvgId = "other"), ONE.copy(tvgCountry = "BE"), ONE.copy(tvgLanguage = "Dutch"), ONE.copy(adult = true), ONE.copy(section = "ENFANCE"), ONE.copy(isRadio = true), ONE.copy(catchup = null),
            ONE.copy(catchup = Catchup()), ONE.copy(catchup = ONE.catchup!!.copy(mode = null)), ONE.copy(catchup = ONE.catchup.copy(days = 4)),
            ONE.copy(catchup = ONE.catchup.copy(source = null)), ONE.copy(headers = emptyMap()), ONE.copy(headers = mapOf("http-user-agent" to "Other")),
            ONE.copy(stream = StreamRef.Address(address.url + "?token=new")), ONE.copy(stream = StreamRef.ProviderId("1")),
            // The same characters, parted elsewhere.
            ONE.copy(tvgCountry = "FRF", tvgLanguage = "rench"),
        )
        others.forEach { other ->
            import(ONE)
            import(other)
            assertEquals(CacheRead.Readable(other), store.channel(sourceId, "one"), "$other")
        }
    }

    /** One inserted at the head moves all the others: an update of their rank alone, not of their addresses. */
    @Test
    fun aChannelThatMovesChangesItsRankAlone() = test {
        import(ONE, TWO, THREE)
        settle()
        watchWrites()
        val ciphers = column("stream_cipher")

        import(FOUR, ONE, TWO, THREE)
        assertEquals(setOf<String?>("wrote four", "touched one", "touched two", "touched three"), written())
        assertEquals(listOf("Four", "One", "Two", "Three"), names())
        assertEquals(ciphers, column("stream_cipher") - "four")

        settle()
        watchUpdates()
        import(FOUR, TWO, ONE, THREE)
        assertEquals(setOf<String?>("touched one", "touched two"), written())
        assertEquals(listOf("Four", "Two", "One", "Three"), names())
        assertFalse(isListCurrent())
    }

    /** What its channels are classified on is the name of the group, which none of them holds. */
    @Test
    fun aGroupThatChangesAloneCountsToo() = test {
        import(ONE, TWO, THREE)
        val renamed = listOf(ReadCategory("news", "FR| News", 0), ReadCategory("sport", "Sport", 1))
        val moved = renamed.reversed().mapIndexed { order, it -> it.copy(order = order) }
        listOf(renamed, moved, moved.take(1)).forEach { groups ->
            settle()
            import(ONE, TWO, THREE, groups = groups)
            assertEquals(groups, store.groups(sourceId))
            assertEquals(true to false, isClassificationAsked() to isListCurrent(), "$groups")
        }
    }

    @Test
    fun theGuidesAnnouncedAreWrittenWhenTheyChange() = test {
        import(ONE)
        val other = "http://example.invalid/other.xml"
        listOf(listOf(GUIDE, other), listOf(other), emptyList()).forEach { guides ->
            import(ONE, guides = guides)
            assertEquals(CacheRead.Readable(guides), store.announcedGuides(sourceId))
        }
    }

    @Test
    fun aChannelThatIsGoneIsKeptAndShowsNowhere() = test {
        import(ONE, TWO, THREE)
        driver.execute(null, "INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at) VALUES ('guide', X'00', 1, 1, 1)", 0)
        driver.execute(null, "INSERT INTO source_epg (source_id, epg_source_id, origin) VALUES ('$sourceId', 'guide', 'MANUAL')", 0)
        driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('guide', 'two.example', 'Two')", 0)
        matches.rematch(sourceId)
        assertEquals(setOf("two"), matches.matches(sourceId).keys)
        settle()
        watchWrites()

        import(ONE, THREE, day = 1)

        assertEquals(setOf<String?>("touched two", "touched three"), written(), "nothing is deleted")
        val gone = (FIXED_INSTANT + 1.days).toEpochMilliseconds().toString()
        val dates = { driver.rows("SELECT key, removed_at FROM channel").associate { it[0] to it[1] } }
        assertEquals(mapOf<String?, String?>("one" to null, "two" to gone, "three" to null), dates())
        assertEquals(true to false, isClassificationAsked() to isListCurrent())

        val item = ChannelItem(sourceId, "two")
        assertEquals(listOf("One", "Three"), names())
        assertEquals(emptyList(), store.channelsInGroup(sourceId, "sport").readable().filter { it.key == "two" })
        assertEquals(CacheRead.Readable(null), store.channel(sourceId, "two"))
        assertNull(lists.logoUrl(item))
        assertNull(lists.positionOf("me", OrderContainer.Groups, item))
        settle()
        assertFalse(item in lists.read("me", ListGrouping.PROVIDER)!!.channels)
        matches.rematch(sourceId)
        assertEquals(emptySet(), matches.matches(sourceId).keys, "its programmes are kept for nobody")
        database.epgMatchQueries.insert(sourceId, "two", "guide", "two.example", GuideMatchMethod.NAME, 90L)
        assertEquals(emptyMap(), matches.shownBy(sourceId))
        assertEquals(listOf("one", "three"), database.channelQueries.selectToClassify(sourceId, "", 10L).executeAsList().map { it.key }.sortedBy { it != "one" })

        import(ONE, THREE, day = 2)
        assertEquals(gone, dates()["two"], "the day it went")
    }

    @Test
    fun aChannelThatComesBackIsAsItWas() = test {
        import(ONE, TWO, THREE)
        database.channelQueries.updateClassification("FR", null, "sport", null, 0L, sourceId, "two")
        import(ONE, THREE, day = 1)
        settle()
        watchWrites()

        import(ONE, TWO, THREE, day = 2)

        assertEquals(setOf<String?>("touched two", "touched three"), written())
        assertNull(column("removed_at")["two"])
        assertEquals(CacheRead.Readable(TWO), store.channel(sourceId, "two"))
        assertEquals(listOf("One", "Two", "Three"), names())
        assertEquals(listOf<String?>("FR", "sport"), driver.rows("SELECT country, theme FROM channel WHERE key = 'two'").single())
        assertEquals(true to false, isClassificationAsked() to isListCurrent())
    }

    /** The identifiers of a panel are numbers: a name tells whether it is the same channel. */
    @Test
    fun aChannelThatComesBackChangedIsWrittenAnew() = test {
        import(ONE, TWO)
        database.channelQueries.updateClassification("FR", null, "sport", null, 0L, sourceId, "two")
        import(ONE, day = 1)

        val elsewhere = TWO.copy(stream = StreamRef.Address("http://stream.invalid/moved"))
        import(ONE, elsewhere, day = 2)
        assertEquals(CacheRead.Readable(elsewhere), store.channel(sourceId, "two"))
        assertEquals(listOf<String?>("FR", "sport", null), driver.rows("SELECT country, theme, removed_at FROM channel WHERE key = 'two'").single())

        import(ONE, day = 3)
        val other = TWO.copy(name = "Other")
        import(ONE, other, day = 4)
        assertEquals(CacheRead.Readable(other), store.channel(sourceId, "two"))
        assertEquals(listOf<String?>(null, null, null), driver.rows("SELECT country, theme, removed_at FROM channel WHERE key = 'two'").single())
    }

    @Test
    fun aChannelGoneForMoreThanNinetyDaysIsDeleted() = test {
        import(ONE, TWO, THREE)
        import(ONE, THREE, day = 1)
        import(ONE, THREE, day = 1 + 89)
        assertEquals(setOf<String?>("one", "two", "three"), column("name").keys)
        settle()
        watchWrites()

        store.replaceCache(sourceId, GROUPS, listOf(ONE, THREE), listOf(GUIDE), FIXED_INSTANT + 91.days + 1.minutes)

        assertEquals(setOf<String?>("deleted two"), written())
        assertEquals(false to true, isClassificationAsked() to isListCurrent(), "it showed nowhere")
    }

    /** A list that never changes is not read again, and purges all the same. */
    @Test
    fun aListFoundUnchangedPurgesToo() = test {
        import(ONE, TWO, THREE)
        import(ONE, THREE, day = 1)

        store.noteUnchanged(sourceId, FIXED_INSTANT + 90.days)
        assertEquals(setOf<String?>("one", "two", "three"), column("name").keys)

        settle()
        store.noteUnchanged(sourceId, FIXED_INSTANT + 91.days + 1.minutes)
        assertEquals(setOf<String?>("one", "three"), column("name").keys)
        assertEquals(false to true, isClassificationAsked() to isListCurrent())
    }

    @Test
    fun theChannelsDeliveredStayHoweverOldTheyAre() = test {
        import(ONE, TWO)
        import(ONE, day = 1)

        import(ONE, TWO, day = 400)

        assertEquals(listOf("One", "Two"), names(), "the one that comes back that day is delivered")
        assertEquals(CacheRead.Readable(TWO), store.channel(sourceId, "two"))
    }

    @Test
    fun theChannelsGoneOfAnotherSourceWaitForItsOwnRefresh() = test {
        val other = SourceStore(database, FixedClock(FIXED_INSTANT)).add(SourceType.M3U, "Other", SourceAddress("other.invalid"))
        store.replaceCache(other, GROUPS, listOf(ONE, TWO), emptyList(), FIXED_INSTANT)
        store.replaceCache(other, GROUPS, listOf(ONE), emptyList(), FIXED_INSTANT)
        import(ONE, TWO)

        import(ONE, TWO, day = 200)

        assertEquals(2, driver.rows("SELECT key FROM channel WHERE source_id = '$other'").size)
    }

    /** The last one wins, whether it is the one already there or not. */
    @Test
    fun aChannelDeliveredTwiceIsTheLastOne() = test {
        import(ONE, TWO)
        val other = ONE.copy(name = "Other")

        import(other, TWO, ONE)
        assertEquals(listOf("Two", "One"), names())
        import(ONE, TWO, other)
        assertEquals(listOf("Two", "Other"), names())
        assertEquals(CacheRead.Readable(other), store.channel(sourceId, "one"))
    }

    /** Without the key of the vault, nobody can try a password on it. */
    @Test
    fun theFingerprintTellsNothingWithoutTheKey() = test {
        import(ONE, TWO, ONE.copy(key = "same"))
        val fingerprints = column("fingerprint")
        assertEquals(3, fingerprints.values.filterNotNull().toSet().size, "nor that two channels have one address")

        database.channelQueries.deleteBySource(sourceId)
        storeUnder(newVault()).replaceCache(sourceId, GROUPS, listOf(ONE, TWO, ONE.copy(key = "same")))
        val others = column("fingerprint")
        fingerprints.forEach { (key, fingerprint) -> assertNotEquals(fingerprint, others[key]) }
    }

    /** Another key of the vault, as after a restart without a Keystore: what is not written anew could not be read. */
    @Test
    fun aListUnderALostKeyIsWrittenWhole() = test {
        import(ONE, TWO, THREE)
        import(ONE, THREE, day = 1)
        val restarted = storeUnder(newVault())
        assertFalse(restarted.isReadable(sourceId))

        restarted.replaceCache(sourceId, GROUPS, listOf(ONE, THREE), listOf(GUIDE), FIXED_INSTANT + 2.days)
        assertTrue(restarted.isReadable(sourceId), "whatever is left of the channel that is gone")
        assertEquals(listOf(ONE), restarted.channelsInGroup(sourceId, "news").readable())
        assertEquals(CacheRead.Readable(listOf(GUIDE)), restarted.announcedGuides(sourceId))

        restarted.replaceCache(sourceId, GROUPS, listOf(ONE, TWO, THREE), listOf(GUIDE), FIXED_INSTANT + 3.days)
        assertEquals(CacheRead.Readable(TWO), restarted.channel(sourceId, "two"))
    }

    @Test
    fun theListOfAnotherSourceIsLeftAlone() = test {
        import(ONE, TWO)
        val other = SourceStore(database, FixedClock(FIXED_INSTANT)).add(SourceType.M3U, "Other", SourceAddress("example.invalid"))
        watchWrites()

        store.replaceCache(other, GROUPS, listOf(TWO))
        assertEquals(setOf<String?>("wrote two"), written())
        store.replaceCache(other, GROUPS, listOf(THREE))

        assertEquals(listOf("One", "Two"), names())
        assertEquals(listOf("Three"), store.names(other).map { it.name })
    }

    private fun <T> CacheRead<T>.readable(): T = assertIs<CacheRead.Readable<T>>(this).value

    private companion object {
        const val GUIDE = "http://example.invalid/guide.xml?user=fictive-user"
        val GROUPS = listOf(ReadCategory("news", "News", 0), ReadCategory("sport", "Sport", 1))

        val ONE = ReadChannel(
            key = "one", name = "One", number = 1, groupKey = "news", logoUrl = "http://logo.invalid/one.png", tvgId = "one.example",
            tvgCountry = "FR", tvgLanguage = "French", catchup = Catchup(CatchupMode.DEFAULT, 3, "http://stream.invalid/fictive-pass/{utc}"),
            headers = mapOf("http-user-agent" to "Fictive", "http-referrer" to "fictive-token"),
            stream = StreamRef.Address("http://stream.invalid/fictive-user/fictive-pass/1"),
        )
        val TWO = ReadChannel(
            key = "two", name = "Two", groupKey = "sport", logoUrl = "http://logo.invalid/two.png", tvgId = "two.example",
            stream = StreamRef.Address("http://stream.invalid/fictive-user/fictive-pass/2"),
        )
        val THREE = TWO.copy(key = "three", name = "Three", tvgId = null, stream = StreamRef.Address("http://stream.invalid/3"))
        val FOUR = THREE.copy(key = "four", name = "Four", stream = StreamRef.Address("http://stream.invalid/4"))
    }
}
