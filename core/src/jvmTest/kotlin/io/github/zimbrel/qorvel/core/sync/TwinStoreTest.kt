package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Two devices filled each on its own before they share anything: what they have twice. Fictive values only. */
class TwinStoreTest : SyncBench() {
    private lateinit var tvSource: String
    private lateinit var phoneSource: String
    private lateinit var tvProfile: String
    private lateinit var phoneProfile: String
    private var phoneAccount: SourceSecrets = SourceSecrets.Xtream("fictive-user", "other-pass")
    private var phoneAddress = SourceAddress("PANEL.example.invalid:8080", "https")

    private val sources get() = TwinSources(tvSource, phoneSource)
    private val profiles get() = TwinProfiles(tvProfile, phoneProfile)

    private fun twins(device: JournalBench) = device.run {
        TwinStore(database, secrets, registry, rows, profiles, EpgMatchStore(database, io), hlc, DeviceSettingStore(database, clock), io)
    }

    private fun Delivered(channel: Channel) = Delivered(channel, "Delivered")

    private suspend fun JournalBench.fill(name: String, address: SourceAddress, account: SourceSecrets): Pair<String, String> {
        profiles.ensureDefault()
        val source = registry.add(name, address, account)
        sql("UPDATE source SET last_refreshed_at = 1")
        return source to profiles.current().id
    }

    /** The television was filled first; each has a source of the same account, and the profile of its first launch. */
    private fun filled(alone: suspend () -> Unit = {}, body: suspend () -> Unit) = test(before = {
        tv.fill("Living room TV", SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass")).let { (source, profile) -> tvSource = source; tvProfile = profile }
        clock.instant += 1.minutes
        phone.fill("My phone", phoneAddress, phoneAccount).let { (source, profile) -> phoneSource = source; phoneProfile = profile }
        clock.instant += 1.minutes
        alone()
        clock.instant += 1.days
    }) {
        exchange()
        clock.instant += 1.seconds
        body()
    }

    private suspend fun converge() {
        exchange()
        assertSame()
    }

    private suspend fun JournalBench.pass(profile: String): PinPass = (pins.attempt(profile, Pin.of("1234")!!) as PinAttempt.Right).pass

    @Test
    fun whatWasThereBeforeIsToldWithTheClocksItHad() {
        lateinit var written: Hlc
        filled(alone = { written = tv.editor.profile(tvProfile).hide(Delivered(Channel(tvSource, "one"))).issued() }) {
            assertSame()
            assertEquals(2, phone.registry.all().size)
            assertEquals(2, phone.profiles.all().size)
            assertEquals(listOf(written.encode()), phone.texts("SELECT tag FROM overlay_set WHERE record_id = 'hidden/$tvProfile'"))
            // The rows of the tables have no clock of their own: that of the day they changed.
            val name = phone.overlay.read("source/$tvSource").getValue("name").hlc
            assertTrue(name.physicalMillis < clock.instant.toEpochMilliseconds() - 1.days.inWholeMilliseconds, "$name")
        }
    }

    @Test
    fun whatIsThereTwiceIsProposedAlikeOnEveryDeviceAndNothingMoves() = filled {
        val before = listOf(tv, phone).map { it.shared() }
        listOf(tv, phone).forEach { assertEquals(listOf(sources, profiles), twins(it).proposed()) }
        assertEquals(before, listOf(tv, phone).map { it.shared() })
        assertTrue(listOf(tv, phone).all { it.waiting().isEmpty() })
        assertFalse(twins(tv).proposed().toString().let { "fictive" in it || "example" in it })
    }

    @Test
    fun anotherAccountIsAnotherSource() {
        phoneAccount = SourceSecrets.Xtream("Fictive-User", "fictive-pass")
        filled { assertEquals(listOf<Twins>(profiles), twins(tv).proposed()) }
    }

    @Test
    fun anotherHostIsAnotherSource() {
        phoneAddress = SourceAddress("other.example.invalid")
        filled { assertEquals(listOf<Twins>(profiles), twins(tv).proposed()) }
    }

    @Test
    fun anotherTypeIsAnotherSource() {
        phoneAccount = SourceSecrets.Stalker("fictive-user", "1")
        filled { assertEquals(listOf<Twins>(profiles), twins(tv).proposed()) }
    }

    @Test
    fun aMacIsTheSameHoweverItIsWritten() = filled {
        val (one, two) = listOf("00:1a:79:00:00:0a", "00:1A:79:00:00:0A").map { mac ->
            clock.instant += 1.seconds
            tv.registry.add("Portal", SourceAddress("portal.example.invalid"), SourceSecrets.Stalker(mac, mac))
        }
        assertFalse(TwinSources(one, two) in twins(tv).proposed(), "one just added may be taken back")
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        assertTrue(TwinSources(one, two) in twins(tv).proposed())
    }

    @Test
    fun withoutAVaultNothingIsProposed() = test {
        phone.sql("DELETE FROM vault")
        phone.fill("One", SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "a"))
        phone.fill("Two", SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "a"))
        assertEquals(emptyList(), twins(phone).proposed())
    }

    @Test
    fun aRefusalHoldsOnEveryDevice() = filled {
        twins(phone).refuse(sources).issued()
        twins(phone).refuse(profiles).issued()
        converge()
        listOf(tv, phone).forEach {
            assertEquals(emptyList(), twins(it).proposed())
            assertEquals(TwinMerge.NOT_TWINS, twins(it).merge(sources))
            assertEquals(TwinMerge.NOT_TWINS, twins(it).merge(profiles))
        }
        assertEquals(2, tv.registry.all().size)
        // A third one is still to be asked about.
        clock.instant += 1.seconds
        val third = tv.registry.add("Again", SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        assertEquals(listOf<Twins>(TwinSources(tvSource, third)), twins(tv).proposed())
    }

    @Test
    fun aMergedSourceLeavesAllThatIsOfItToTheOther() = filled {
        fun here(key: String) = Channel(tvSource, key)
        fun there(key: String) = Channel(phoneSource, key)
        val editor = phone.editor.profile(phoneProfile)
        editor.hide(Delivered(there("hidden"))).issued()
        editor.addFavourite(Delivered(there("liked"))).issued()
        editor.place(OrderContainer.Favourites, there("liked"), "V").issued()
        editor.place(ProviderGroup(phoneSource, "g"), there("placed"), "W").issued()
        editor.correctChannel(Delivered(there("named")), GroupCorrection.Name("From the phone"))!!.issued()
        editor.correctChannel(Delivered(there("both")), GroupCorrection.Name("From the phone"))!!.issued()
        val group = editor.createGroup("Mine", null, listOf(Delivered(there("member")))).group!!
        phone.overlay.write("channel_meta/$phoneSource/named", mapOf("not/channel/$phoneSource/x" to OverlayValue.Integer(1))).issued()
        phone.overlay.write("channel_meta/$phoneSource/named", mapOf("logo" to OverlayValue.Text("https://logo.example.invalid/fictive-token"))).issued()
        phone.history.add(phoneProfile, there("seen"), 2.minutes)
        phone.history.add(phoneProfile, here("seen"), 3.minutes)
        phone.movies.write(phoneProfile, phoneSource, "m/1", 5_000, 60_000)
        phone.movies.write(phoneProfile, phoneSource, "m/2", 5_000, 60_000)
        val guide = phone.guides.add("https://example.invalid/fictive-guide.xml")
        phone.guides.link(phoneSource, guide, GuideOrigin.MANUAL)
        val engines = EngineChoiceStore(DeviceSettingStore(phone.database, clock))
        engines.save(listOf(there("engine")), EngineChoice.LIBVLC)
        phone.sql("INSERT INTO reminder VALUES ('r1', '$phoneProfile', '$phoneSource', 'liked', 5, 9, 'Fictive', 1, 0)")
        clock.instant += 1.seconds
        phone.editor.profile(phoneProfile).correctChannel(Delivered(here("both")), GroupCorrection.Name("From the television"))!!.issued()
        phone.movies.write(phoneProfile, tvSource, "m/2", 9_000, 60_000)
        clock.instant += 1.seconds

        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))

        listOf("phone" to phone, "television" to tv).forEach { (where, device) ->
            if (device === tv) converge()
            val seen = device.editor.profile(phoneProfile)
            assertEquals(listOf(tvSource to "Living room TV"), device.registry.all().map { it.id to it.name }, where)
            assertEquals("fictive-pass", (device.registry.open(tvSource)!!.secrets as SourceSecrets.Xtream).password, where)
            assertEquals(setOf(here("hidden")), seen.hidden())
            assertEquals(setOf(here("liked")), seen.favourites())
            assertEquals("V", seen.positions(OrderContainer.Favourites).getValue(here("liked")).key)
            assertEquals("W", seen.positions(ProviderGroup(tvSource, "g")).getValue(here("placed")).key)
            assertEquals("From the phone", device.editor.household.channel(here("named")).name)
            assertEquals("From the television", device.editor.household.channel(here("both")).name)
            assertEquals(setOf(here("member")), seen.members(group))
            val meta = device.overlay.read("channel_meta/$tvSource/named")
            assertEquals(OverlayValue.Integer(1), meta["not/channel/$tvSource/x"]?.value)
            assertEquals(OverlayValue.Text("https://logo.example.invalid/fictive-token"), meta["logo"]?.value)
            assertEquals(listOf("$tvSource seen ${5.minutes.inWholeMilliseconds}"), device.texts("SELECT source_id || ' ' || channel_key || ' ' || watched_ms FROM history"))
            assertEquals(listOf(5_000L, 9_000L), listOf("m/1", "m/2").map { device.movies.read(phoneProfile, tvSource, it)?.positionMs })
            assertEquals(listOf(guide), device.guides.guidesOf(tvSource).map { it.guideId })
            // Of the source that is gone, that it is gone alone.
            val tables = device.texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '%fts%'") - "outbox" - "overlay_set"
            tables.forEach { table ->
                val columns = device.texts("SELECT name FROM pragma_table_info('$table')").joinToString(" || '|' || ") { "quote(\"$it\")" }
                assertEquals(emptyList(), device.texts("SELECT $columns FROM \"$table\"").filter { phoneSource in it }, "$where $table")
            }
            assertEquals(listOf("deleted_sources"), device.texts("SELECT record_id FROM overlay_set WHERE instr(record_id || element, '$phoneSource') > 0"))
            assertHidden(device, "fictive-token")
        }
        assertEquals(mapOf(here("engine") to EngineChoice.LIBVLC), engines.all())
        assertEquals(listOf("$tvSource 5"), phone.texts("SELECT source_id || ' ' || start FROM reminder"))
        assertEquals(TwinMerge.NOT_TWINS, twins(phone).merge(sources))
    }

    /** Neither hears of the other before both are done. */
    @Test
    fun twoDevicesThatMergeTheSameKeepOne() = filled {
        phone.editor.profile(phoneProfile).addFavourite(Delivered(Channel(phoneSource, "one"))).issued()
        exchange()
        listOf(phone, tv).forEach {
            assertEquals(TwinMerge.DONE, twins(it).merge(sources))
            assertEquals(TwinMerge.DONE, twins(it).merge(profiles))
        }
        converge()
        assertEquals(listOf(tvSource), tv.registry.all().map { it.id })
        assertEquals(listOf(tvProfile), tv.profiles.all().map { it.id })
        assertEquals(setOf(Channel(tvSource, "one")), tv.editor.profile(tvProfile).favourites())
    }

    @Test
    fun aMergedProfileLeavesAllThatIsItsOwnToTheOther() = filled {
        val liked = Channel(tvSource, "liked")
        val (kept, gone) = listOf(tvProfile, phoneProfile).map { phone.editor.profile(it) }
        gone.addFavourite(Delivered(liked)).issued()
        gone.hide(Delivered(Channel(tvSource, "hidden"))).issued()
        kept.hide(Delivered(Channel(tvSource, "hidden too"))).issued()
        gone.place(OrderContainer.Favourites, liked, "V").issued()
        gone.setRanking(ChannelRanking.COUNTRY).issued()
        gone.setVariantsGrouped(false).issued()
        kept.setVariantsGrouped(true).issued()
        val group = gone.createGroup("Mine", null, listOf(Delivered(liked))).group!!
        phone.overlay.write("history_erasure/$phoneProfile", mapOf("erased" to OverlayValue.Integer(1))).issued()
        phone.history.add(phoneProfile, liked, 2.minutes)
        phone.history.add(tvProfile, Channel(tvSource, "other"), 1.minutes)
        phone.movies.write(phoneProfile, tvSource, "m/1", 5_000, 60_000)
        phone.sql("INSERT INTO reminder VALUES ('r1', '$phoneProfile', '$tvSource', 'liked', 5, 9, 'Fictive', 1, 0), ('r2', '$tvProfile', '$tvSource', 'liked', 5, 9, 'Fictive', 1, 0)")
        phone.profiles.use(phoneProfile)
        clock.instant += 1.seconds

        assertEquals(TwinMerge.DONE, twins(phone).merge(profiles))

        assertEquals(tvProfile, phone.profiles.current().id)
        assertEquals(listOf("r2"), phone.texts("SELECT id FROM reminder"))
        converge()
        listOf(phone, tv).forEach { device ->
            val seen = device.editor.profile(tvProfile)
            assertEquals(listOf(tvProfile), device.profiles.all().map { it.id })
            assertEquals(setOf(liked), seen.favourites())
            assertEquals(setOf("hidden", "hidden too"), seen.hidden().map { (it as Channel).key }.toSet())
            assertEquals("V", seen.positions(OrderContainer.Favourites).getValue(liked).key)
            assertEquals(ChannelRanking.COUNTRY to true, seen.layout().let { it.ranking to it.groupsVariants })
            assertEquals(setOf(liked), seen.members(group))
            assertEquals(setOf("liked", "other"), device.history.latest(tvProfile).first().map { it.key }.toSet())
            assertEquals(5_000L, device.movies.read(tvProfile, tvSource, "m/1")?.positionMs)
            assertEquals(emptyList(), device.texts("SELECT record_id FROM overlay_field WHERE instr(record_id, '$phoneProfile') > 0"))
        }
    }

    @Test
    fun aProfileThatIsLockedDoesNotGoWithoutItsPin() = filled(alone = { phone.pins.create(phoneProfile, Pin.of("1234")!!) }) {
        val before = tv.shared()
        assertEquals(TwinMerge.LOCKED, twins(tv).merge(profiles))
        assertEquals(TwinMerge.LOCKED, twins(tv).merge(profiles, PinPass(tvProfile)))
        assertEquals(before, tv.shared())
        assertEquals(TwinMerge.DONE, twins(tv).merge(profiles, tv.pass(phoneProfile)))
    }

    @Test
    fun aChildDoesNotMergeTheProfilesOfTheOthers() = filled {
        val child = tv.profiles.createChild("Zoé", tv.pins.secretOf(Pin.of("1234")!!))!!
        assertEquals(ProfileChange.DONE, tv.profiles.use(child))
        assertEquals(TwinMerge.LOCKED, twins(tv).merge(profiles))
        assertEquals(TwinMerge.DONE, twins(tv).merge(profiles, tv.pass(child)))
        assertEquals(child, tv.profiles.current().id)
    }

    @Test
    fun aChildAndAnAdultOfOneNameAreTwo() = filled {
        tv.profiles.create("Zoé")
        clock.instant += 1.seconds
        val (one, two) = listOf(" zoé", "ZOÉ").map { name ->
            clock.instant += 1.seconds
            tv.profiles.createChild(name, tv.pins.secretOf(Pin.of("1234")!!))!!
        }
        assertEquals(listOf(profiles, TwinProfiles(one, two)), twins(tv).proposed().filterIsInstance<TwinProfiles>())
    }

    @Test
    fun aWrongClockMergesAndRefusesNothing() = filled {
        val before = tv.shared()
        clock.instant -= 9_000.days
        assertEquals(TwinMerge.CLOCK_REFUSED, twins(tv).merge(sources))
        assertEquals(TwinMerge.CLOCK_REFUSED, twins(tv).merge(profiles))
        twins(tv).refuse(sources)
        assertEquals(before, tv.shared())
        assertEquals(listOf(sources, profiles), twins(tv).proposed())
    }

    /** Whatever breaks half way, the source that goes is still whole, what opens it included. */
    @Test
    fun aMergeIsWholeOrIsNot() = filled {
        phone.editor.profile(phoneProfile).addFavourite(Delivered(Channel(phoneSource, "one"))).issued()
        val before = phone.shared()
        phone.sql("CREATE TRIGGER broken BEFORE DELETE ON source BEGIN SELECT RAISE(ABORT, 'broken'); END")
        assertTrue(runCatching { twins(phone).merge(sources) }.isFailure)
        phone.sql("DROP TRIGGER broken")
        assertEquals(before, phone.shared())
        assertEquals("other-pass", (phone.registry.open(phoneSource)!!.secrets as SourceSecrets.Xtream).password)
        assertNull(phone.overlay.read(OverlayRecord.ChannelMeta(Channel(tvSource, "one")).encode())["delivered_name"])
    }

    /** What came of the source that goes while its merge was not told yet. */
    @Test
    fun whatIsWrittenOfItElsewhereMeanwhileDoesNotBringItBack() = filled {
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        clock.instant += 1.seconds
        tv.registry.update(phoneSource, "Renamed", phoneAddress, null)
        tv.editor.profile(tvProfile).addFavourite(Delivered(Channel(phoneSource, "late"))).issued()
        converge()
        assertEquals(listOf(tvSource), tv.registry.all().map { it.id })
        assertEquals(emptySet(), tv.editor.profile(tvProfile).favourites())
    }

}
