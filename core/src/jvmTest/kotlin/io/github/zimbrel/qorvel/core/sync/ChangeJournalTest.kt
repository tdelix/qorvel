package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GuideContent
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PASSWORD
import io.github.zimbrel.qorvel.core.overlay.PinDigest
import io.github.zimbrel.qorvel.core.overlay.ProfileContent
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.SOURCE_SECRETS
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SourceAccess
import io.github.zimbrel.qorvel.core.overlay.SourceContent
import io.github.zimbrel.qorvel.core.overlay.USERNAME
import io.github.zimbrel.qorvel.core.overlay.WatchedChannel
import io.github.zimbrel.qorvel.core.overlay.isSecretField
import io.github.zimbrel.qorvel.core.settings.OwnSettings
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The entries made of what waits, opened as another device would. Fictive values only. */
class ChangeJournalTest {
    private val driver = inMemoryDriver()
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var tv: JournalBench

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(driver, clock, io)
        body()
    }

    private suspend fun panel(name: String = "Panel") = tv.registry.add(name, SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))

    /** What is told of [panel] moved to [host]: the account goes with it. */
    private fun accessAt(host: String) =
        SourceAccess(SourceType.XTREAM, host, "http", "", mapOf(USERNAME to "fictive-user", PASSWORD to "fictive-pass")).encode()

    private fun imported() = tv.sql("UPDATE source SET last_refreshed_at = 1")

    private fun counters() = tv.texts("SELECT counter || '' FROM outbox WHERE counter IS NOT NULL ORDER BY counter").map { it.toLong() }

    private fun lastCounter() = tv.database.vaultQueries.selectOne().executeAsOne().last_counter

    @Test
    fun anEntryIsSignedByTheDeviceAndSaysWhatChanged() = test {
        tv.makeVault()
        tv.overlay.write("layout/P", mapOf("ranking" to OverlayValue.Text("theme"), "group_variants" to OverlayValue.Integer(0), "group_mode" to OverlayValue.Cleared))
        assertEquals(SealOutcome.DONE, tv.seal())

        val entry = tv.entries().single()
        assertEquals(DEVICE.replace("-", ""), entry.author.toString())
        assertEquals(1L, entry.counter)
        val at = "${NOW.toString().padStart(15, '0')}:0000000000:$DEVICE"
        assertEquals(
            setOf(
                """{"record":"layout/P","field":"ranking","value":"theme","clock":"$at"}""",
                """{"record":"layout/P","field":"group_variants","value":0,"clock":"$at"}""",
                """{"record":"layout/P","field":"group_mode","value":null,"clock":"$at"}""",
            ),
            entry.records.map { "$it" }.toSet(),
        )
        assertEquals(emptySet(), tv.waiting())
        assertEquals(SealOutcome.DONE, tv.seal())
        assertEquals(1L, lastCounter(), "nothing to tell, no entry")
    }

    @Test
    fun theElementsOfASetAreToldWithTheirRemovals() = test {
        tv.makeVault()
        tv.sets.add("favorites/P", listOf("channel/S/one"))
        val added = tv.told().entries.single()
        assertEquals(Hlc(NOW, 0, DEVICE), added.tag)
        tv.sets.remove("favorites/P", listOf("channel/S/one"))
        assertEquals(listOf(added.copy(removedAtMillis = NOW)), tv.told().entries)
        assertTrue("\"removedAt\":$NOW" in "${tv.entries().single().records}")
    }

    /** Whatever happens in between: a restart, a failure, entries that were sent. */
    @Test
    fun theNumbersFollowOneAnotherWithoutAGap() = test {
        tv.makeVault()
        repeat(150) { tv.overlay.write("channel_meta/S/$it", mapOf("name" to OverlayValue.Text("One"))) }
        tv.seal()
        assertEquals(listOf(1L, 2L, 3L), counters())
        tv.journal.forget(tv.journal.sealed(10))

        tv = JournalBench.launch(driver, clock, io)
        tv.overlay.write("layout/P", mapOf("ranking" to OverlayValue.Text("theme")))
        tv.sql("CREATE TRIGGER fail_here BEFORE DELETE ON outbox BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        assertFailsWith<Exception> { tv.seal() }
        assertEquals(emptyList(), counters())
        assertEquals(3L, lastCounter())
        assertEquals(setOf("layout/P ranking"), tv.waiting())
        tv.sql("DROP TRIGGER fail_here")

        tv = JournalBench.launch(driver, clock, io)
        tv.seal()
        assertEquals(listOf(4L), counters())
        assertEquals(4L, tv.entries().single().counter)
    }

    @Test
    fun anEntryIsMadeOnceAndSentAsItIs() = test {
        tv.makeVault()
        tv.overlay.write("layout/P", mapOf("ranking" to OverlayValue.Text("theme")))
        tv.seal()
        val first = tv.journal.sealed(10).single()
        tv.overlay.write("layout/P", mapOf("ranking" to OverlayValue.Text("country")))
        tv.seal()
        assertContentEquals(first.bytes, tv.journal.sealed(10).first().bytes)
        assertEquals(listOf(1L, 2L), tv.journal.sealed(10).map { it.counter })
        tv.journal.forget(listOf(first))
        assertEquals(listOf(2L), tv.journal.sealed(10).map { it.counter })
    }

    @Test
    fun nothingIsSealedUnderAWrongClockNorWithoutTheKeys() = test {
        tv.makeVault()
        tv.overlay.write("layout/P", mapOf("ranking" to OverlayValue.Text("theme")))
        clock.instant = FIXED_INSTANT - 2.days
        assertEquals(SealOutcome.CLOCK_REFUSED, tv.seal())
        clock.instant = FIXED_INSTANT
        tv.rows.deleteSecret("device")
        tv = JournalBench.launch(driver, clock, io)
        assertEquals(SealOutcome.NO_VAULT, tv.seal())
        assertEquals(setOf("layout/P ranking"), tv.waiting())
        assertEquals(0L, lastCounter())
    }

    /** Long texts, all of one page: more than one entry can hold. */
    @Test
    fun whatIsTooLongForAnEntryMakesSeveral() = test {
        tv.makeVault()
        tv.overlay.write("channel_meta/S/one", (0..<60).associate { "field$it" to OverlayValue.Text("x".repeat(8 * 1024)) })
        tv.seal()
        assertEquals(listOf(1L, 2L), counters())
        assertEquals(60, tv.entries().sumOf { it.records.size })
    }

    @Test
    fun aSourceIsToldWithWhatOpensItEachAtTheDateOfItsChange() = test {
        val panel = panel()
        val list = tv.registry.add("List", null, SourceSecrets.M3u("https://example.invalid/fictive-list.m3u"))
        tv.sql("UPDATE source SET last_refreshed_at = 1, updated_at = ${NOW - 50}, max_connections = 3")
        tv.sql("UPDATE source_secret SET updated_at = CASE source_id WHEN '$panel' THEN ${NOW - 90} ELSE ${NOW - 20} END")
        tv.makeVault()

        val told = tv.told()

        assertEquals(
            SourceContent(
                "Panel", SourceAccess(SourceType.XTREAM, "example.invalid", "http", "", mapOf(USERNAME to "fictive-user", PASSWORD to "fictive-pass")), null, 0, DAY_MS, null, NOW,
            ),
            SourceContent.of(told.of("source/$panel")),
        )
        assertEquals(
            SourceContent("List", SourceAccess(SourceType.M3U, null, "http", "", mapOf("list_url" to "https://example.invalid/fictive-list.m3u")), null, 0, DAY_MS, 3, NOW + 1),
            SourceContent.of(told.of("source/$list")),
        )
        val (accesses, others) = told.fields.partition { isSecretField(it.field) }
        // Its address or what opens it, whichever changed last.
        assertEquals(mapOf("source/$panel" to Hlc(NOW - 50, 0, DEVICE), "source/$list" to Hlc(NOW - 20, 0, DEVICE)), accesses.associate { it.recordId to it.hlc })
        assertEquals(setOf(Hlc(NOW - 50, 0, DEVICE)), others.map { it.hlc }.toSet())
        assertNoSecretInClear()
    }

    /** An import that fails takes such a source back without a trace. */
    @Test
    fun aSourceJustAddedWaitsForItsList() = test {
        tv.makeVault()
        val source = panel()
        val guide = tv.guides.addAnnounced(source, "https://example.invalid/guide.xml")!!
        tv.overlay.write("layout/P", mapOf("ranking" to OverlayValue.Text("theme")))
        val told = tv.told()
        assertEquals(setOf("layout/P"), told.fields.map { it.recordId }.toSet())
        assertEquals(emptyList(), told.entries)

        imported()
        val then = tv.told()
        assertEquals("Panel", SourceContent.of(then.of("source/$source"))?.name)
        assertEquals("https://example.invalid/guide.xml", GuideContent.of(then.of("epg_source/$guide"))?.url)
        assertEquals(listOf("epg_source/$guide"), then.entries.map { it.element })
        assertEquals(emptySet(), tv.waiting())
    }

    @Test
    fun aSourceGivenAnotherAddressIsToldBeforeItsNextImport() = test {
        val source = panel()
        imported()
        tv.makeVault()
        tv.told()
        clock.instant += 1.seconds
        tv.registry.update(source, "Panel", SourceAddress("other.invalid"), null)
        assertNull(tv.rows.get(source)?.last_refreshed_at)
        val told = tv.told().of("source/$source")
        assertEquals(setOf("access"), told.keys)
        assertEquals(accessAt("other.invalid"), (told.getValue("access").value as OverlayValue.Text).value)
    }

    /** The others would send the former account to the new address. */
    @Test
    fun aNewAddressIsNeverToldWithoutWhatOpensIt() = test {
        val source = panel()
        imported()
        tv.makeVault()
        tv.told()
        clock.instant += 1.seconds
        // Stopped halfway, as by a vault that fails.
        SecretField.entries.forEach { tv.secrets.remove(it.keyOf(source)) }
        tv.rows.update(source, "Panel", SourceAddress("other.invalid"), null, newSecrets = true)
        repeat(100) { tv.overlay.write("channel_meta/S/$it", mapOf("name" to OverlayValue.Text("One"))) }
        assertEquals(emptyMap(), tv.told().of("source/$source"))

        tv.registry.update(source, "Panel", SourceAddress("other.invalid"), null, SourceSecrets.Xtream("other-user", "other-pass"))
        tv.told()
        val entry = tv.entries().single { source in "${it.records}" }
        listOf("other.invalid", "other-user", "other-pass").forEach { assertTrue(it in "${entry.records}") }
    }

    @Test
    fun aGuideIsToldWithItsAddressUnlessItCannotBeRead() = test {
        val guide = tv.guides.add("https://example.invalid/fictive-guide.xml", offsetMinutes = -60, refreshIntervalMs = 5)
        tv.sql("INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at, announced_by) VALUES ('lost', x'00', 7, 1, 2, 'S')")
        tv.makeVault()
        val told = tv.told()
        assertEquals(GuideContent("https://example.invalid/fictive-guide.xml", -60, 5, NOW), GuideContent.of(told.of("epg_source/$guide")))
        // Not cleared: the other devices would lose the guide.
        assertEquals(GuideContent(null, 0, 7, 1, "S"), GuideContent.of(told.of("epg_source/lost")))
        assertEquals(setOf(Hlc(2, 0, DEVICE)), told.of("epg_source/lost").values.map { it.hlc }.toSet())
        assertNoSecretInClear()
    }

    @Test
    fun aGuideDeletedOrFollowedElsewhereIsTold() = test {
        val source = panel()
        imported()
        val guide = tv.guides.add("https://example.invalid/guide.xml")
        tv.guides.link(source, guide, GuideOrigin.MANUAL)
        tv.makeVault()
        val link = tv.told().entries.single()
        assertEquals(listOf("source/$source", "epg_source/$guide", null), listOf(link.recordId, link.element, link.removedAtMillis))
        clock.instant += 1.seconds
        tv.guides.follow(tv.guides.open(guide)!!, "https://example.invalid/moved.xml")
        val moved = tv.told().fields.single()
        assertEquals(OverlayField("epg_source/$guide", "guide_url", OverlayValue.Text("https://example.invalid/moved.xml"), Hlc(NOW + 1_000, 0, DEVICE)), moved)

        tv.guides.delete(guide)
        val told = tv.told()
        assertEquals(listOf(link.copy(removedAtMillis = NOW + 1_000)), told.entries)
        val deleted = told.fields.single()
        assertEquals(OverlayValue.Cleared, deleted.value)
        assertTrue(deleted.hlc > moved.hlc, "of the same time, it comes after")
    }

    @Test
    fun aLinkMadeAgainIsAnotherAddition() = test {
        val source = panel()
        imported()
        val guide = tv.guides.add("https://example.invalid/guide.xml")
        tv.guides.link(source, guide, GuideOrigin.MANUAL)
        tv.makeVault()
        val first = tv.told().entries.single()
        tv.guides.unlink(source, guide)
        tv.told()
        tv.guides.link(source, guide, GuideOrigin.MANUAL)
        val second = tv.told().entries.single()
        assertNull(second.removedAtMillis)
        assertTrue(second.tag > first.tag)
        tv.guides.link(source, guide, GuideOrigin.ANNOUNCED)
        assertEquals(emptyList(), tv.told().entries, "it stands already")
    }

    /** What announced a guide is gone: its address holds the account. */
    @Test
    fun aDeletedSourceTakesTheGuideItAnnouncedElsewhereToo() = test {
        val source = panel()
        imported()
        val guide = tv.guides.addAnnounced(source, "https://example.invalid/guide.xml")!!
        tv.makeVault()
        tv.told()
        tv.registry.delete(source)
        val told = tv.told()
        assertEquals(listOf(OverlaySetEntry("deleted_sources", source, Hlc(0, 0, ""), null)), told.entries)
        assertEquals(listOf("epg_source/$guide" to OverlayValue.Cleared), told.fields.map { it.recordId to it.value })
        assertEquals(emptyList(), tv.texts("SELECT record_id FROM overlay_field WHERE instr(record_id, '$source') > 0"))
    }

    /** Written as SQL, as the devices of the users hold them. */
    @Test
    fun theProfilesAndWhatTheyWatchedAreToldAsTheyAreStored() = test {
        tv.sql("INSERT INTO profile (id, name, created_at, updated_at) VALUES ('one', '@default', 10, 20)")
        tv.sql(
            "INSERT INTO profile (id, name, is_child, pin_hash, pin_salt, rating_cap, ui_language, audio_languages, subtitle_languages, created_at, updated_at, " +
                "pin_failures, accent, background) VALUES ('two', 'Zoé', 1, x'0AFF', x'01', 12, 'fr', 'fr,nl', '', 11, ${NOW + 1}, 3, '#102030', 'night')",
        )
        tv.sql("INSERT INTO history VALUES ('one', 'S', 't:a/b', 30, 60000), ('two', 'S', 'x', ${NOW + 5}, 1)")
        tv.sql("INSERT INTO movie_resume VALUES ('one', 'S', 'm/1', 60000, 600000, 30), ('two', 'S', 'm/1', 5000, NULL, ${NOW + 5})")
        tv.makeVault()

        val told = tv.told()

        assertEquals(ProfileContent("@default", false, null, null, null, null, null, null, null, 10), ProfileContent.of(told.of("profile/one")))
        assertEquals(ProfileContent("Zoé", true, PinDigest("0aff", "01"), 12, "fr", "fr,nl", "", "#102030", "night", 11), ProfileContent.of(told.of("profile/two")))
        assertEquals(WatchedChannel(30, 60_000), WatchedChannel.of(told.of("history/one/S/t:a%2Fb")))
        assertEquals(WatchedChannel(NOW + 5, 1), WatchedChannel.of(told.of("history/two/S/x")))
        assertEquals(ResumePoint(60_000, 600_000, "Living room", 30), ResumePoint.of(told.of("resume/one/movie/S/m%2F1")))
        assertEquals(ResumePoint(5_000, null, "Living room", NOW + 5), ResumePoint.of(told.of("resume/two/movie/S/m%2F1")))
        fun clockOf(record: String) = told.of(record).values.map { it.hlc.copy(counter = 0) }.toSet().single()
        assertEquals(listOf(20L, 30L, 30L), listOf("profile/one", "history/one/S/t:a%2Fb", "resume/one/movie/S/m%2F1").map { clockOf(it).physicalMillis })
        // Changed under a clock ahead of the present one.
        assertEquals(setOf(NOW), listOf("profile/two", "history/two/S/x", "resume/two/movie/S/m%2F1").map { clockOf(it).physicalMillis }.toSet())
        assertFalse(tv.texts("SELECT value_text FROM overlay_field WHERE value_text IS NOT NULL").any { it == "0aff" })
    }

    @Test
    fun theNextChangeOfAFieldComesAfterTheFormerOne() = test {
        tv.profiles.ensureDefault()
        val viewer = tv.profiles.current().id
        tv.makeVault()
        val first = tv.told().of("profile/$viewer").getValue("name").hlc
        // A clock set back.
        clock.instant -= 1.minutes
        tv.profiles.rename(viewer, "Other")
        val second = tv.told().fields.single()
        assertEquals(OverlayValue.Text("Other"), second.value)
        assertTrue(second.hlc > first)
    }

    @Test
    fun whatIsWatchedAfterEverythingWasForgottenStands() = test {
        tv.profiles.ensureDefault()
        val viewer = tv.profiles.current().id
        panel()
        imported()
        val channel = Channel(tv.rows.all().single().id, "one")
        tv.history.add(viewer, channel, 1.minutes)
        tv.makeVault()
        tv.told()
        // All at the same time, for the worst.
        tv.history.clear(viewer)
        tv.history.add(viewer, channel, 2.minutes)
        val told = tv.told()
        val erasedAt = WatchedChannel.erasureOf(told.of("history_erasure/$viewer"))!!
        assertEquals(120_000L, WatchedChannel.of(told.of("history/$viewer/${channel.sourceId}/one"), erasedAt)?.watchedMs)
        tv.history.add(viewer, channel, 1.minutes)
        // At the same time as before: only how long changed.
        val more = tv.told().fields.single()
        assertEquals("watched_ms" to OverlayValue.Integer(180_000), more.field to more.value)
        assertTrue(more.hlc > erasedAt)
    }

    @Test
    fun aMovieWatchedToItsEndIsToldOnceItWasTold() = test {
        tv.profiles.ensureDefault()
        val viewer = tv.profiles.current().id
        val source = panel()
        imported()
        tv.makeVault()
        tv.told()
        tv.movies.write(viewer, source, "m", 5, 10)
        tv.told()
        tv.movies.writeSeen(viewer, source, "m")
        val fields = tv.told().fields
        assertEquals(listOf("movies_seen/$viewer/$source movie/m"), fields.filter { it.value is OverlayValue.Integer }.map { "${it.recordId} ${it.field}" })
        val told = fields.single { it.value !is OverlayValue.Integer }
        assertEquals("position_ms" to OverlayValue.Cleared, told.field to told.value)
        assertNull(ResumePoint.of(mapOf(told.field to told)))
    }

    @Test
    fun theAddressOfALogoIsToldInClearInsideTheEntryAlone() = test {
        tv.makeVault()
        val channel = Delivered(Channel("S", "one"), "One")
        tv.editor.profile("P").correctChannel(channel, ChannelCorrection.Logo("https://example.invalid/fictive.png"))
        assertEquals(OverlayValue.Text("https://example.invalid/fictive.png"), tv.told().of("channel_meta/S/one")["logo"]?.value)
        assertNoSecretInClear()
    }

    /** Written between the reading of what waits and its sealing: neither lost, nor told by half. */
    @Test
    fun whatChangesWhileItIsSealedIsReadAgain() = test {
        tv.profiles.ensureDefault()
        val viewer = tv.profiles.current().id
        // The digest of its address is made while the entry is.
        tv.guides.add("https://example.invalid/guide.xml")
        tv.makeVault()
        tv.meanwhile = { tv.profiles.rename(viewer, "Meanwhile") }
        val told = tv.told()
        assertNull(tv.meanwhile)
        assertEquals(listOf<OverlayValue>(OverlayValue.Text("Meanwhile")), told.fields.filter { it.recordId == "profile/$viewer" && it.field == "name" }.map { it.value })
        assertEquals(emptySet(), tv.waiting())
        assertEquals(listOf(1L), counters())
    }

    @Test
    fun twoSealingsAtOnceTellEverythingOnce() = test {
        tv.makeVault()
        repeat(100) { tv.overlay.write("channel_meta/S/$it", mapOf("name" to OverlayValue.Text("One"))) }
        coroutineScope { List(2) { async { tv.seal() } }.awaitAll() }
        assertEquals(listOf(1L, 2L), counters())
        assertEquals(100, tv.entries().sumOf { it.records.size })
    }

    /** The clock went back between the two: the others would keep what was watched. */
    @Test
    fun forgettingWhatWasWatchedComesAfterAllThatWasTold() = test {
        tv.profiles.ensureDefault()
        val viewer = tv.profiles.current().id
        panel()
        imported()
        val channel = Channel(tv.rows.all().single().id, "one")
        val record = "history/$viewer/${channel.sourceId}/one"
        tv.history.add(viewer, channel, 1.minutes)
        tv.makeVault()
        val watched = tv.told().of(record)
        clock.instant -= 10.minutes
        tv.history.clear(viewer)
        assertFalse(tv.texts("SELECT record_id FROM overlay_field WHERE value_integer = 60000").any { it == record })
        clock.instant += 11.minutes
        val erasedAt = WatchedChannel.erasureOf(tv.told().of("history_erasure/$viewer"))!!
        assertNull(WatchedChannel.of(watched, erasedAt))
        assertEquals(emptyList(), tv.texts("SELECT record_id FROM overlay_field WHERE record_id = '$record'"))
        clock.instant -= 5.minutes
        tv.history.add(viewer, channel, 1.minutes)
        assertEquals(60_000L, WatchedChannel.of(tv.told().of(record), erasedAt)?.watchedMs)
    }

    @Test
    fun aSourceAlreadyToldIsToldUnderAClockSetBack() = test {
        val source = panel()
        imported()
        tv.makeVault()
        tv.told()
        clock.instant -= 1.minutes
        tv.registry.update(source, "Panel", SourceAddress("other.invalid"), null)
        assertEquals(OverlayValue.Text(accessAt("other.invalid")), tv.told().of("source/$source")["access"]?.value)
    }

    /** A page of long texts around it. */
    @Test
    fun theFieldsOfASourceAreInOneEntry() = test {
        val source = panel()
        imported()
        tv.makeVault()
        tv.told()
        clock.instant += 1.seconds
        val long = OverlayValue.Text("x".repeat(8 * 1024))
        tv.overlay.write("channel_meta/S/one", (0..<46).associate { "field$it" to long })
        tv.registry.update(source, "Panel", SourceAddress("other.invalid"), null, SourceSecrets.Xtream("u".repeat(4_000), "p".repeat(16 * 1024)))
        tv.overlay.write("channel_meta/S/two", (0..<10).associate { "field$it" to long })
        tv.told()
        val entries = tv.entries()
        assertTrue(entries.size > 1)
        assertEquals(1, entries.count { source in "${it.records}" })
    }

    /** What this device keeps for itself: the colours of a profile, here. What the others share of them is told whatever it keeps. */
    @Test
    fun whatIsKeptForThisDeviceIsNotToldAsWhatTheOthersShare() = test {
        tv.profiles.ensureDefault()
        val viewer = tv.profiles.current().id
        val target = SettingRegistry.ALL.targetOf(SharedRecord.Profile(viewer), "accent")!!
        tv.profiles.setColors(viewer, "#102030", null)
        tv.ownSettings.keep(target, null)
        tv.profiles.setColors(viewer, "#405060", "slate")
        tv.makeVault()
        val told = tv.told().of("profile/$viewer")
        assertEquals(OverlayValue.Text("#102030"), told["accent"]?.value)
        assertEquals(OverlayValue.Text("slate"), told["background"]?.value)

        tv.profiles.setColors(viewer, "#708090", "slate")
        assertEquals(emptyList(), tv.told().fields)
    }

    /** Changed for all the devices, then kept for this one before the others heard of it. */
    @Test
    fun aChangeThatWaitsIsToldThoughItsSettingIsKeptHereSince() = test {
        tv.profiles.ensureDefault()
        val viewer = tv.profiles.current().id
        tv.makeVault()
        tv.told()
        clock.instant += 1.minutes
        tv.profiles.setColors(viewer, "#102030", null)
        tv.editor.profile(viewer).setRanking(ChannelRanking.THEME)
        val own = OwnSettings(tv.database, clock)
        own.setOwn(viewer, listOf("accent", "ranking"), isOwn = true)
        tv.profiles.setColors(viewer, "#405060", null)
        tv.editor.profile(viewer).setRanking(ChannelRanking.COUNTRY)

        val told = tv.told()
        assertEquals(OverlayValue.Text("#102030"), told.of("profile/$viewer")["accent"]?.value)
        assertEquals(OverlayValue.Text("theme"), told.of("layout/$viewer")["ranking"]?.value)
        assertEquals("#405060", tv.profiles.current().accent)
        assertEquals(emptySet(), tv.waiting())
    }

    /** One of this device alone. */
    @Test
    fun aSettingThatIsNotSharedIsNotTold() = test {
        tv.makeVault()
        tv.overlay.write("setting/render_level", mapOf("value" to OverlayValue.Text("x")))
        assertEquals(emptyList(), tv.told().fields)
        assertEquals(emptySet(), tv.waiting())
        assertEquals(0L, lastCounter())
    }

    @Test
    fun theVaultAndTheRecordsCallTheSecretsAlike() = assertEquals(SOURCE_SECRETS, SecretField.entries.map { it.fieldName }.toSet())

    /** What was told is kept for its clock values, and the entries wait to be sent: none of it is to be read in the file. */
    private fun assertNoSecretInClear() {
        for (table in listOf("overlay_field", "outbox", "source_secret", "vault")) {
            val columns = tv.texts("SELECT name FROM pragma_table_info('$table')")
            val rows = tv.texts("SELECT ${columns.joinToString(" || '|' || ") { "quote(\"$it\")" }} FROM $table")
            assertFalse(rows.any { "fictive" in it || "fictive".encodeToByteArray().toHexString().uppercase() in it }, table)
        }
    }

    private companion object {
        val NOW = FIXED_INSTANT.toEpochMilliseconds()
        const val DAY_MS = 86_400_000L
    }
}
