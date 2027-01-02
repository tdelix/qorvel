package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.device.LastPlaylistStore
import io.github.zimbrel.qorvel.core.device.RecentRemovals
import io.github.zimbrel.qorvel.core.device.SearchHistoryStore
import io.github.zimbrel.qorvel.core.device.ShownSourceStore
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.apartPairs
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.settings.SettingTarget
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.first

/** Two devices filled each on its own before they share anything: what they have twice. Fictive values only. */
class TwinStoreTest : SyncBench() {
    private lateinit var tvSource: String
    private lateinit var phoneSource: String
    private lateinit var tvProfile: String
    private lateinit var phoneProfile: String
    private var phoneAccount: SourceSecrets = SourceSecrets.Xtream("fictive-user", "fictive-pass")
    private var phoneAddress = SourceAddress("PANEL.example.invalid:8080", "https")

    private val sources get() = TwinSources(tvSource, phoneSource)
    private val profiles get() = TwinProfiles(tvProfile, phoneProfile)

    private fun twins(device: JournalBench) = device.run {
        TwinStore(database, secrets, registry, rows, profiles, EpgMatchStore(database, io), hlc, guard, DeviceSettingStore(database, clock), io)
    }

    private fun Delivered(channel: Channel) = Delivered(channel, "Delivered")

    private suspend fun JournalBench.fill(name: String, address: SourceAddress, account: SourceSecrets): Pair<String, String> {
        profiles.ensureDefault()
        val source = registry.add(name, address, account)
        sql("UPDATE source SET last_refreshed_at = 1")
        return source to profiles.current().id
    }

    /** The television was filled first; each has a source of the same account, and the profile of its first launch. [meeting] is how each hears of the other. */
    private fun filled(alone: suspend () -> Unit = {}, meeting: suspend () -> Unit = { exchange() }, body: suspend () -> Unit) = test(before = {
        tv.fill("Living room TV", SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass")).let { (source, profile) -> tvSource = source; tvProfile = profile }
        clock.instant += 1.minutes
        phone.fill("My phone", phoneAddress, phoneAccount).let { (source, profile) -> phoneSource = source; phoneProfile = profile }
        clock.instant += 1.minutes
        alone()
        clock.instant += 1.days
    }) {
        meeting()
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

    /**
     * A device joins while a channel of the source that both have plays: that source stays as it is until its user says that they are the same, on whichever device,
     * and there is one then.
     */
    @Test
    fun aSourceThatBothHaveIsThereOnceItIsMergedThoughAChannelPlaysAsADeviceJoins() = filled(meeting = {
        open(tv)
        phone.viewing.value = Viewing.PLAYING
    }) {
        val whatPlays = "SELECT id || name || host || base_path || last_refreshed_at || source.updated_at || quote(cipher) FROM source JOIN source_secret ON source_id = id WHERE id = '$phoneSource'"
        val own = phone.texts(whatPlays)
        open(phone)
        assertEquals(setOf(tvSource, phoneSource), phone.registry.all().mapTo(HashSet()) { it.id })
        assertEquals(own, phone.texts(whatPlays), "what plays is of it")
        assertEquals(emptySet(), phone.waiting())
        open(tv)
        listOf(tv, phone).forEach { assertEquals(listOf(sources, profiles), twins(it).proposed()) }

        clock.instant += 1.seconds
        assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        converge()
        listOf(tv, phone).forEach { assertEquals(listOf(tvSource), it.registry.all().map { source -> source.id }) }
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
        assertEquals(TwinMerge.NOT_TWINS, twins(phone).refuse(TwinSources(sources.goneId, sources.keptId)))
        assertEquals(TwinMerge.NOT_TWINS, twins(phone).refuse(TwinProfiles(profiles.keptId, "gone")))
        assertEquals(listOf(TwinMerge.DONE, TwinMerge.DONE), listOf(twins(phone).refuse(sources), twins(phone).refuse(profiles)))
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
        editor.hide(Delivered(here("hidden here"))).issued()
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
        phone.sql("INSERT INTO reminder VALUES ('r1', '$phoneProfile', '$phoneSource', 'liked', $STARTS, ${STARTS + 9}, 'Fictive', 1, 0)")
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
            assertEquals(setOf(here("hidden here")), seen.hidden(), "it was there twice, and is there once")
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
            // Of the source that is gone, that it is gone alone, and where.
            val tables = device.texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '%fts%'") - "outbox" - "overlay_set"
            tables.forEach { table ->
                val columns = device.texts("SELECT name FROM pragma_table_info('$table')").joinToString(" || '|' || ") { "quote(\"$it\")" }
                assertEquals(emptyList(), device.texts("SELECT $columns FROM \"$table\"").filter { phoneSource in it && "source_twins/$tvSource" !in it }, "$where $table")
            }
            assertEquals(listOf("deleted_sources"), device.texts("SELECT record_id FROM overlay_set WHERE instr(record_id || element, '$phoneSource') > 0"))
            assertHidden(device, "fictive-token")
        }
        assertEquals(mapOf(here("engine") to EngineChoice.LIBVLC), engines.all())
        assertEquals(listOf("$tvSource $STARTS"), phone.texts("SELECT source_id || ' ' || start FROM reminder"))
        assertEquals(TwinMerge.NOT_TWINS, twins(phone).merge(sources))
    }

    /** The two that are not one are written in the record of the first of them, which the one that stays may no longer be. */
    @Test
    fun whatStandsForAnotherChannelOrDoesNotGoesWithTheSourceThatIsMerged() = filled {
        val between = minOf(tvSource, phoneSource) + "x"
        val variants = phone.editor.profile(phoneProfile).variants
        variants.accept(listOf("$phoneSource one", "$between one").map { Delivered(channelOf(it)) }).issued()
        variants.refuse(listOf("$phoneSource two", "$between two").map(::channelOf)).issued()
        variants.refuse(listOf("$phoneSource three", "$tvSource three").map(::channelOf)).issued()
        clock.instant += 1.seconds

        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()

        val two = listOf("$tvSource two", "$between two").map(::channelOf)
        fun apart(device: JournalBench) = device.texts("SELECT record_id || ' ' || field FROM overlay_field WHERE instr(field, 'apart/channel/') = 1 AND value_integer = 1")
        for (device in listOf(phone, tv)) {
            assertEquals(listOf("$tvSource one", "$between one").map(::channelOf), device.editor.profile(phoneProfile).variants.all().single().channels)
            assertEquals(two.sortedBy { it.encode() }.let { (first, other) -> listOf("${OverlayRecord.ChannelMeta(first).encode()} apart/${other.encode()}") }, apart(device))
            assertTrue(device.database.apartPairs().holds(two.first(), two.last()))
        }
        tv.editor.profile(phoneProfile).variants.accept(two.map(::Delivered)).issued()
        converge()
        assertEquals(emptyList(), apart(phone))
    }

    /** The household said that two channels of the same account are one, each by another of its two sources. */
    @Test
    fun twoSourcesThatAreMergedLeaveAVariantOneChannelOfTheirs() = filled {
        val third = "third"
        val variants = phone.editor.profile(phoneProfile).variants
        variants.accept(listOf("$phoneSource one", "$tvSource other", "$third one").map { Delivered(channelOf(it)) }).issued()
        variants.accept(listOf("$tvSource alone", "$phoneSource alone too").map { Delivered(channelOf(it)) }).issued()
        clock.instant += 1.seconds
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        listOf(tv, phone).forEach { device ->
            assertEquals(listOf(listOf("$tvSource one", "$third one").map(::channelOf)), device.editor.profile(phoneProfile).variants.all().map { it.channels })
        }
    }

    /** From its source and its key. */
    private fun channelOf(text: String) = text.split(' ').let { (source, key) -> Channel(source, key) }

    /** That one was not hidden for being there twice, and nobody shows a child what an adult hid. */
    @Test
    fun whatAChildDoesNotSeeStaysHiddenOnceTheSourceIsMerged() = filled {
        val child = phone.profiles.createChild("Zoé", phone.pins.secretOf(Pin.of("1234")!!))!!
        phone.editor.profile(child).hide(Delivered(Channel(phoneSource, "before"))).issued()
        exchange()
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        // The television has not heard of it yet.
        tv.editor.profile(child).hide(Delivered(Channel(phoneSource, "after"))).issued()
        tv.editor.profile(tvProfile).hide(Delivered(Channel(phoneSource, "after"))).issued()
        converge()
        listOf(tv, phone).forEach { device ->
            assertEquals(setOf("before", "after").map { Channel(tvSource, it) }.toSet(), device.editor.profile(child).hidden())
            assertEquals(emptySet(), device.editor.profile(tvProfile).hidden())
        }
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
        val programme = ListedProgramme(Instant.fromEpochMilliseconds(STARTS), Instant.fromEpochMilliseconds(STARTS + 9), "Fictive")
        assertEquals(ReminderEnd.DONE, phone.reminders.add(tvProfile, liked, programme))
        val reminder = phone.texts("SELECT id FROM reminder")
        assertEquals(ReminderEnd.DONE, phone.reminders.add(phoneProfile, liked, programme))
        phone.profiles.use(phoneProfile)
        clock.instant += 1.seconds

        assertEquals(TwinMerge.DONE, twins(phone).merge(profiles))

        assertEquals(tvProfile, phone.profiles.current().id)
        assertEquals(reminder, phone.texts("SELECT id FROM reminder"))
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

    /** What the television keeps for itself of both profiles, then of the one that stays alone; the merge tells nobody of it. */
    private fun ownSettingsOfTwins(isMergedHere: Boolean) = filled {
        fun target(key: String, profile: String) = SettingTarget(SettingRegistry.ALL.find(key)!!, profile)
        val (first, second, third) = listOf("own first", "own second", "own third").map { OverlayValue.Text(it) }
        tv.ownSettings.run {
            keep(target("ranking", tvProfile), first)
            keep(target("ranking", phoneProfile), second)
            // It keeps that nothing is chosen, which is a value of its own as well.
            keep(target("accent", tvProfile), null)
            keep(target("accent", phoneProfile), second)
            keep(target("ui_language", phoneProfile), third)
            keep(target("background", phoneProfile), null)
        }
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(if (isMergedHere) tv else phone).merge(profiles))
        converge()

        fun kept(key: String) = tv.ownSettings.run { target(key, tvProfile).let { isOwn(it) to valueOf(it, shared = OverlayValue.Text("shared")) } }
        assertEquals(true to first, kept("ranking"), "that of the profile that stays")
        assertEquals(true to null, kept("accent"), "nothing chosen, as the profile that stays had it")
        assertEquals(true to third, kept("ui_language"), "that of the profile that goes, the other one having none")
        assertEquals(true to null, kept("background"), "nothing chosen, as the profile that goes had it")
        assertEquals(false to OverlayValue.Text("shared"), kept("audio_languages"), "neither had one")
        assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE instr(key, '$phoneProfile') > 0"))
        // Nobody is told of it.
        assertEquals(emptyList(), phone.texts("SELECT key FROM device_setting WHERE key LIKE 'own_setting:%'"))
        val told = listOf(first, second, third).joinToString { "'${it.value}'" }
        listOf(tv, phone).forEach { assertEquals(emptyList(), it.texts("SELECT record_id FROM overlay_field WHERE value_text IN ($told)")) }
    }

    @Test
    fun whatThisDeviceKeepsForItselfFollowsAProfileThatIsMerged() = ownSettingsOfTwins(isMergedHere = true)

    @Test
    fun whatThisDeviceKeepsForItselfFollowsAProfileThatAnotherOneMerged() = ownSettingsOfTwins(isMergedHere = false)

    /** The setting [key] of the profile that goes is all that the one that stays takes: its list is made from it, and is to be made again. */
    private fun listTakenWith(key: String, isMergedHere: Boolean) = filled {
        fun outdated() = tv.database.effectiveListQueries.selectOutdated().executeAsList()
        tv.ownSettings.keep(SettingTarget(SettingRegistry.ALL.find(key)!!, phoneProfile), OverlayValue.Integer(if (key == "show_numbers") 1 else 0))
        assertTrue(tv.lists.compute(tvProfile))
        assertFalse(tvProfile in outdated(), "the list holds before the merge")

        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(if (isMergedHere) tv else phone).merge(profiles))
        if (!isMergedHere) converge()
        assertTrue(tv.ownSettings.isOwn(SettingTarget(SettingRegistry.ALL.find(key)!!, tvProfile)))
        assertTrue(tvProfile in outdated(), "the list was made without $key")
    }

    @Test
    fun theListIsMadeAgainWithTheVariantsOfAProfileThatIsMerged() = listTakenWith("group_variants", isMergedHere = true)

    @Test
    fun theListIsMadeAgainWithTheNamesOfAProfileThatIsMerged() = listTakenWith("simple_names", isMergedHere = true)

    @Test
    fun theListIsMadeAgainWithTheNumbersOfAProfileThatIsMerged() = listTakenWith("show_numbers", isMergedHere = true)

    @Test
    fun theListIsMadeAgainWithTheVariantsOfAProfileThatAnotherDeviceMerged() = listTakenWith("group_variants", isMergedHere = false)

    /** The merge is no change of them: what another device wrote for this one since the last one is later. */
    private fun enginesOfTwins(isMergedHere: Boolean) = filled {
        fun chosenAt(channel: Channel) =
            Instant.fromEpochMilliseconds(tv.database.deviceSettingQueries.selectByKey("engine.${channel.encode()}").executeAsOne().updated_at)
        val engines = EngineChoiceStore(tv.settings)
        val start = clock.instant
        engines.save(listOf(Channel(tvSource, "both")), EngineChoice.MEDIA3)
        clock.instant += 1.minutes
        engines.save(listOf(Channel(phoneSource, "one"), Channel(phoneSource, "both")), EngineChoice.LIBVLC)
        assertEquals(start + 1.minutes, chosenAt(Channel(phoneSource, "one")))
        clock.instant += 1.minutes

        assertEquals(TwinMerge.DONE, twins(if (isMergedHere) tv else phone).merge(sources))
        converge()

        assertEquals(mapOf(Channel(tvSource, "one") to EngineChoice.LIBVLC, Channel(tvSource, "both") to EngineChoice.MEDIA3), engines.all())
        assertEquals(listOf(start + 1.minutes, start), listOf("one", "both").map { chosenAt(Channel(tvSource, it)) })
    }

    @Test
    fun theEnginesOfASourceThatIsMergedKeepTheDayTheyWereChosen() = enginesOfTwins(isMergedHere = true)

    @Test
    fun theEnginesOfASourceThatAnotherDeviceMergedKeepTheDayTheyWereChosen() = enginesOfTwins(isMergedHere = false)

    @Test
    fun aProfileThatIsLockedDoesNotGoWithoutItsPin() = filled(alone = { phone.pins.create(phoneProfile, Pin.of("1234")!!) }) {
        val before = tv.shared()
        assertEquals(TwinMerge.LOCKED, twins(tv).merge(profiles))
        assertEquals(TwinMerge.LOCKED, twins(tv).merge(profiles, PinPass(tvProfile)))
        assertEquals(before, tv.shared())
        assertEquals(TwinMerge.DONE, twins(tv).merge(profiles, tv.pass(phoneProfile)))
    }

    /** Merging enters it, where the profile that goes is in use. */
    @Test
    fun aProfileThatIsLockedTakesNothingWithoutItsPin() = filled(alone = { tv.pins.create(tvProfile, Pin.of("1234")!!) }) {
        assertEquals(ProfileChange.DONE, phone.profiles.use(phoneProfile))
        assertEquals(TwinMerge.LOCKED, twins(phone).merge(profiles))
        assertEquals(TwinMerge.DONE, twins(tv).merge(profiles, tv.pass(tvProfile)))
        converge()
        assertEquals(tvProfile, phone.profiles.current().id)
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

    private suspend fun JournalBench.access(source: String) = registry.open(source)!!.run { this.source.address() to secrets!!.fields() }

    /** One password may be older than the other: which one opens the account is for the user to say, and never told by the proposal. */
    private fun otherPassword(answer: TwinAccess) {
        phoneAccount = SourceSecrets.Xtream("fictive-user", "other-pass")
        filled {
            phone.editor.profile(phoneProfile).addFavourite(Delivered(Channel(phoneSource, "one"))).issued()
            converge()
            val before = phone.shared()
            val expected = phone.access(if (answer == TwinAccess.OF_KEPT) tvSource else phoneSource)
            assertEquals(listOf(sources, profiles), twins(phone).proposed())
            assertEquals(TwinMerge.ACCESS_TO_CHOOSE, twins(phone).merge(sources))
            assertEquals(before, phone.shared())
            assertEquals(emptySet(), phone.waiting())
            assertEquals(2, phone.registry.all().size)

            clock.instant += 1.seconds
            assertEquals(TwinMerge.DONE, twins(phone).merge(sources, answer))
            assertEquals(expected, phone.access(tvSource))
            converge()
            listOf(tv, phone).forEach { device ->
                assertEquals(listOf(tvSource to "Living room TV"), device.registry.all().map { it.id to it.name })
                assertEquals(expected, device.access(tvSource))
                assertEquals(setOf(Channel(tvSource, "one")), device.editor.profile(phoneProfile).favourites())
                assertHidden(device, "other-pass")
            }
        }
    }

    @Test
    fun thePasswordOfTheSourceThatStaysIsKeptWhenItIsChosen() = otherPassword(TwinAccess.OF_KEPT)

    @Test
    fun thePasswordOfTheSourceThatGoesIsTakenWhenItIsChosen() = otherPassword(TwinAccess.OF_GONE)

    @Test
    fun anotherSerialNumberIsAskedAboutAndAnotherWayToWriteTheMacIsNot() = filled {
        suspend fun add(mac: String, serial: String): String {
            clock.instant += 1.seconds
            return tv.registry.add("Portal", SourceAddress("portal.example.invalid"), SourceSecrets.Stalker(mac, serial)).also { tv.sql("UPDATE source SET last_refreshed_at = 1") }
        }
        val (one, two, three) = listOf(add("00:1a:79:00:00:0a", "1"), add("00:1A:79:00:00:0A", "2"), add("00:1A:79:00:00:0A", "1"))
        assertEquals(TwinMerge.ACCESS_TO_CHOOSE, twins(tv).merge(TwinSources(one, two)))
        assertEquals(TwinMerge.DONE, twins(tv).merge(TwinSources(one, three)))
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
    fun aMergeIsWholeOrIsNot() {
        phoneAccount = SourceSecrets.Xtream("fictive-user", "other-pass")
        filled { mergeThatBreaks() }
    }

    private suspend fun mergeThatBreaks() {
        phone.editor.profile(phoneProfile).addFavourite(Delivered(Channel(phoneSource, "one"))).issued()
        val before = phone.shared()
        phone.sql("CREATE TRIGGER broken BEFORE DELETE ON source BEGIN SELECT RAISE(ABORT, 'broken'); END")
        assertTrue(runCatching { twins(phone).merge(sources, TwinAccess.OF_GONE) }.isFailure)
        phone.sql("DROP TRIGGER broken")
        assertEquals(before, phone.shared())
        assertEquals(listOf("fictive-pass", "other-pass"), listOf(tvSource, phoneSource).map { (phone.registry.open(it)!!.secrets as SourceSecrets.Xtream).password })
        assertNull(phone.overlay.read(OverlayRecord.ChannelMeta(Channel(tvSource, "one")).encode())["delivered_name"])
    }

    /** What came of the source that goes while its merge was not told yet. */
    @Test
    fun whatIsWrittenOfItElsewhereMeanwhileDoesNotBringItBack() = filled {
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        clock.instant += 1.seconds
        tv.registry.update(phoneSource, "Renamed", phoneAddress, null)
        tv.editor.profile(tvProfile).addFavourite(Delivered(Channel(phoneSource, "late"))).issued()
        tv.history.add(tvProfile, Channel(phoneSource, "late"), 2.minutes)
        tv.movies.write(tvProfile, phoneSource, "m/late", 5_000, 60_000)
        converge()
        assertEquals(listOf(tvSource), tv.registry.all().map { it.id })
        listOf(tv, phone).forEach { device ->
            assertEquals(setOf(Channel(tvSource, "late")), device.editor.profile(tvProfile).favourites())
            assertEquals(listOf("late"), device.history.latest(tvProfile).first().map { it.key })
            assertEquals(5_000L, device.movies.read(tvProfile, tvSource, "m/late")?.positionMs)
        }
    }

    /** The second merge does not know of the first one, nor of what was done after it. */
    @Test
    fun aMergeDoneLateUndoesNothingOfWhatWasDoneSince() = filled {
        val (old, taken) = listOf("named", "taken").map { Channel(phoneSource, it) }
        phone.editor.profile(phoneProfile).correctChannel(Delivered(old), GroupCorrection.Name("Before"))!!.issued()
        phone.editor.profile(phoneProfile).addFavourite(Delivered(taken)).issued()
        phone.movies.write(phoneProfile, phoneSource, "m/1", 5_000, 60_000)
        exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        clock.instant += 1.minutes
        phone.editor.profile(phoneProfile).correctChannel(Delivered(Channel(tvSource, "named")), GroupCorrection.Name("Since"))!!.issued()
        phone.editor.profile(phoneProfile).removeFavourites(listOf(Channel(tvSource, "taken"))).issued()
        phone.movies.write(phoneProfile, tvSource, "m/1", 9_000, 60_000)
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        converge()
        listOf(tv, phone).forEach { device ->
            assertEquals("Since", device.editor.household.channel(Channel(tvSource, "named")).name)
            assertEquals(emptySet(), device.editor.profile(phoneProfile).favourites())
            assertEquals(9_000L, device.movies.read(phoneProfile, tvSource, "m/1")?.positionMs)
        }
    }

    /** What was cleared or taken out of the one that stays is as much a choice as what was given to it. */
    @Test
    fun whatWasUndoneOnTheOneThatStaysIsNotDoneAgain() = filled {
        val channels = listOf(phoneSource, tvSource).map { Channel(it, "one") }
        val editor = phone.editor.profile(phoneProfile)
        channels.forEach {
            editor.correctChannel(Delivered(it), GroupCorrection.Name("Mine"))!!.issued()
            editor.hide(Delivered(it)).issued()
            phone.movies.write(phoneProfile, it.sourceId, "m/1", 5_000, 60_000)
        }
        exchange()
        clock.instant += 1.minutes
        editor.correctChannel(Delivered(channels[1]), GroupCorrection.Name(null))!!.issued()
        editor.show(listOf(channels[1]))!!.issued()
        phone.movies.writeSeen(phoneProfile, tvSource, "m/1")
        exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        listOf(tv, phone).forEach { device ->
            assertNull(device.editor.household.channel(channels[1]).name)
            assertEquals(emptySet(), device.editor.profile(phoneProfile).hidden())
            assertNull(device.movies.read(phoneProfile, tvSource, "m/1"))
        }
    }

    /** What reads a channel and the profile in use are never told: each device moves its own. A reminder that nobody was told of moves too. */
    @Test
    fun aDeviceKeepsWhatIsItsOwnWhenAnotherOneMerges() = filled {
        val engines = EngineChoiceStore(DeviceSettingStore(tv.database, clock))
        engines.save(listOf(Channel(phoneSource, "one")), EngineChoice.LIBVLC)
        tv.sql("INSERT INTO reminder VALUES ('r1', '$phoneProfile', '$phoneSource', 'liked', $STARTS, ${STARTS + 9}, 'Fictive', 1, 0)")
        assertEquals(ProfileChange.DONE, tv.profiles.use(phoneProfile))
        listOf(twins(phone).merge(sources), twins(phone).merge(profiles)).forEach { assertEquals(TwinMerge.DONE, it) }
        converge()
        assertEquals(mapOf(Channel(tvSource, "one") to EngineChoice.LIBVLC), engines.all())
        assertEquals(listOf("$tvProfile $tvSource $STARTS"), tv.texts("SELECT profile_id || ' ' || source_id || ' ' || start FROM reminder"))
        assertEquals(tvProfile, tv.texts("SELECT value FROM device_setting WHERE key = 'profile_in_use'").single())
    }

    /** The history goes on to the source that stays: a channel taken out of the recent ones would be back among them. One that either source showed still is there. */
    @Test
    fun aChannelTakenOutOfTheRecentOnesStaysOutOnceItsSourceIsMerged() = filled {
        val removals = RecentRemovals(DeviceSettingStore(phone.database, clock))
        fun here(key: String) = Channel(tvSource, key)
        fun there(key: String) = Channel(phoneSource, key)
        listOf("out", "again", "both").forEach { phone.history.add(phoneProfile, there(it), 2.minutes) }
        listOf("back", "both").forEach { phone.history.add(phoneProfile, here(it), 2.minutes) }
        clock.instant += 1.minutes
        removals.add(phoneProfile, listOf(there("out"), there("again"), there("both"), here("back"), here("both"), here("stays")))
        clock.instant += 1.minutes
        phone.history.add(phoneProfile, here("again"), 2.minutes)
        phone.history.add(phoneProfile, there("back"), 2.minutes)
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        assertEquals(setOf(here("out"), here("both"), here("stays")), removals.of(phoneProfile))
    }

    /** As above for a profile, and with the source merged first: what was watched between the two counts still. */
    @Test
    fun aChannelTakenOutOfTheRecentOnesStaysOutOnceItsProfileIsMerged() = filled {
        val removals = RecentRemovals(DeviceSettingStore(phone.database, clock))
        fun here(key: String) = Channel(tvSource, key)
        listOf("out", "again").forEach { phone.history.add(phoneProfile, Channel(phoneSource, it), 2.minutes) }
        clock.instant += 1.minutes
        removals.add(phoneProfile, listOf(Channel(phoneSource, "out"), Channel(phoneSource, "again")))
        removals.add(tvProfile, listOf(here("back")))
        clock.instant += 1.minutes
        phone.history.add(tvProfile, here("again"), 2.minutes)
        phone.history.add(phoneProfile, here("back"), 2.minutes)
        clock.instant += 1.minutes
        listOf(twins(phone).merge(sources), twins(phone).merge(profiles)).forEach { assertEquals(TwinMerge.DONE, it) }
        assertEquals(setOf(here("out")), removals.of(tvProfile))
        assertEquals(emptySet(), removals.of(phoneProfile))
    }

    /** What is taken out of the recent ones is never told. The time of a channel left playing is told after it was taken out. */
    @Test
    fun aDeviceMovesWhatItTookOutOfTheRecentOnesWhenAnotherOneMerges() = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        removals.add(phoneProfile, listOf(Channel(phoneSource, "playing"), Channel(phoneSource, "out"), Channel(tvSource, "back")))
        clock.instant += 1.minutes
        tv.history.add(phoneProfile, Channel(phoneSource, "playing"), 2.minutes)
        tv.history.add(phoneProfile, Channel(phoneSource, "back"), 2.minutes)
        exchange()
        clock.instant += 1.minutes
        listOf(twins(phone).merge(sources), twins(phone).merge(profiles)).forEach { assertEquals(TwinMerge.DONE, it) }
        converge()
        assertEquals(setOf("playing", "back"), tv.history.latest(tvProfile).first().map { it.key }.toSet())
        assertEquals(setOf(Channel(tvSource, "playing"), Channel(tvSource, "out")), removals.of(tvProfile))
        assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE instr(key, '$phoneSource') > 0 OR instr(key, '$phoneProfile') > 0"))
    }

    /** The two lines of one channel are in the recent ones, and one of them is taken out as the double that it is, [isOfGone] telling which one. */
    private fun aDoubleTakenOut(isOfGone: Boolean, isMergedHere: Boolean) = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        val (first, last) = listOf(phoneSource, tvSource).let { if (isOfGone) it.reversed() else it }.map { Channel(it, "one") }
        listOf(first, last).forEach {
            tv.history.add(phoneProfile, it, 2.minutes)
            clock.instant += 1.minutes
        }
        removals.add(phoneProfile, listOf(last))
        exchange()
        clock.instant += 1.minutes
        listOf(sources, profiles).forEach { twins(if (isMergedHere) tv else phone).run { if (it is TwinSources) merge(it) else merge(it as TwinProfiles) } }
        converge()
        assertEquals(emptySet(), removals.of(tvProfile), "it was seen still")
        assertEquals(listOf(Channel(tvSource, "one")), tv.history.latest(tvProfile).first())
    }

    @Test
    fun aDoubleOfTheSourceThatGoesTakenOutOfTheRecentOnesLeavesTheOther() = aDoubleTakenOut(isOfGone = true, isMergedHere = true)

    @Test
    fun aDoubleOfTheSourceThatStaysTakenOutOfTheRecentOnesLeavesTheOther() = aDoubleTakenOut(isOfGone = false, isMergedHere = true)

    @Test
    fun aDoubleOfTheSourceThatGoesLeavesTheOtherWhereAnotherDeviceMerged() = aDoubleTakenOut(isOfGone = true, isMergedHere = false)

    @Test
    fun aDoubleOfTheSourceThatStaysLeavesTheOtherWhereAnotherDeviceMerged() = aDoubleTakenOut(isOfGone = false, isMergedHere = false)

    /** The one that goes watched it again on another device, which takes nothing back in here. */
    @Test
    fun aChannelThatOneProfileStillShowsIsThereOnceTheyAreMerged() = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        val channel = Channel(tvSource, "one")
        tv.history.add(phoneProfile, channel, 2.minutes)
        removals.add(phoneProfile, listOf(channel))
        clock.instant += 40.minutes
        tv.history.add(tvProfile, channel, 2.minutes)
        clock.instant += 20.minutes
        phone.history.add(phoneProfile, channel, 2.minutes)
        exchange()
        assertEquals(TwinMerge.DONE, twins(tv).merge(profiles))
        assertEquals(emptySet(), removals.of(tvProfile))
    }

    /** Whenever each was: before or after the other one was watched last. */
    @Test
    fun aChannelTakenOutOfBothStaysOutAndMergingAgainChangesNothing() = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        val (here, there) = listOf(tvSource, phoneSource).map { Channel(it, "one") }
        tv.history.add(phoneProfile, there, 2.minutes)
        removals.add(phoneProfile, listOf(there))
        clock.instant += 1.minutes
        tv.history.add(phoneProfile, here, 2.minutes)
        removals.add(phoneProfile, listOf(here))
        tv.history.add(phoneProfile, Channel(phoneSource, "seen"), 2.minutes)
        // Each merges them, before it knows that the other one did.
        exchange()
        clock.instant += 1.minutes
        listOf(tv, phone).forEach { assertEquals(TwinMerge.DONE, twins(it).merge(sources)) }
        repeat(2) {
            assertEquals(setOf(here), removals.of(phoneProfile))
            converge()
        }
        assertEquals(TwinMerge.DONE, twins(phone).merge(profiles))
        repeat(2) {
            converge()
            assertEquals(setOf(here), removals.of(tvProfile))
        }
    }

    /** Another device took all that the television had twice to one place, [isLater] telling which of the two sources that go was watched last. */
    private fun severalReceivedAtOnce(isLater: Boolean) = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        val third = tv.registry.add("Again", SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        val gone = listOf(phoneSource, third).let { if (isLater) it.reversed() else it }.map { Channel(it, "one") }
        gone.forEach {
            tv.history.add(tvProfile, it, 2.minutes)
            clock.instant += 1.minutes
        }
        removals.add(tvProfile, gone)
        exchange()
        phone.sql("UPDATE source SET last_refreshed_at = 1")
        listOf(sources, TwinSources(tvSource, third)).forEach {
            clock.instant += 1.minutes
            assertEquals(TwinMerge.DONE, twins(phone).merge(it))
        }
        converge()
        assertEquals(listOf(Channel(tvSource, "one")), tv.history.latest(tvProfile).first())
        assertEquals(setOf(Channel(tvSource, "one")), removals.of(tvProfile))
    }

    @Test
    fun aChannelTakenOutOfTwoSourcesThatGoTogetherStaysOut() = severalReceivedAtOnce(isLater = false)

    @Test
    fun aChannelTakenOutOfTwoSourcesThatGoTogetherStaysOutInTheOtherOrder() = severalReceivedAtOnce(isLater = true)

    /** Each of the places it was taken out of was watched at another time. */
    @Test
    fun aChannelTakenOutOfTwoSourcesAndTwoProfilesThatGoTogetherStaysOut() = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        val places = listOf(phoneProfile to phoneSource, tvProfile to phoneSource, phoneProfile to tvSource).map { (profile, source) -> profile to Channel(source, "one") }
        places.forEach { (profile, channel) ->
            tv.history.add(profile, channel, 2.minutes)
            removals.add(profile, listOf(channel))
            clock.instant += 1.minutes
        }
        exchange()
        clock.instant += 1.minutes
        listOf(twins(phone).merge(sources), twins(phone).merge(profiles)).forEach { assertEquals(TwinMerge.DONE, it) }
        converge()
        assertEquals(listOf(Channel(tvSource, "one")), tv.history.latest(tvProfile).first())
        assertEquals(setOf(Channel(tvSource, "one")), removals.of(tvProfile))
    }

    /** The journal comes by pages: the line of the source that stays is there before anything says that it is that of the one that goes. */
    @Test
    fun aChannelTakenOutStaysOutWhenItsLineIsReadBeforeTheMerge() = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        tv.history.add(tvProfile, Channel(phoneSource, "one"), 2.minutes)
        removals.add(tvProfile, listOf(Channel(phoneSource, "one")))
        exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        val told = phone.told()
        val line = told.fields.filter { it.recordId == SharedRecord.History(tvProfile, Channel(tvSource, "one")).encode() }
        assertTrue(tv.receiver.receive(ReceivedRecords(line, emptyList())))
        assertEquals(2, tv.history.latest(tvProfile).first().size)
        assertTrue(tv.receiver.receive(ReceivedRecords(told.fields, told.entries)))
        assertEquals(listOf(Channel(tvSource, "one")), tv.history.latest(tvProfile).first())
        assertEquals(setOf(Channel(tvSource, "one")), removals.of(tvProfile))
    }

    /** All the qualities of a line are taken out at once, those never watched here too: the line of one of them comes from the phone, with the merge. */
    @Test
    fun aChannelTakenOutWithoutEverBeingWatchedHereStaysOut() = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        removals.add(tvProfile, listOf(Channel(phoneSource, "one")))
        clock.instant += 1.minutes
        phone.history.add(tvProfile, Channel(phoneSource, "one"), 2.minutes)
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        assertEquals(listOf(Channel(tvSource, "one")), tv.history.latest(tvProfile).first())
        assertEquals(setOf(Channel(tvSource, "one")), removals.of(tvProfile))
    }

    /** The phone watched it in the source that goes, then merged; the television, which took it out of the other one, hears of it [isReadBefore] the merge or with it. */
    private fun watchedElsewhereThenMerged(isReadBefore: Boolean) = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        tv.history.add(tvProfile, Channel(tvSource, "one"), 2.minutes)
        removals.add(tvProfile, listOf(Channel(tvSource, "one")))
        exchange()
        clock.instant += 1.minutes
        phone.history.add(tvProfile, Channel(phoneSource, "one"), 2.minutes)
        if (isReadBefore) exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        assertEquals(emptySet(), removals.of(tvProfile), "it was watched since, and nobody took that out")
    }

    @Test
    fun aChannelWatchedOnAnotherDeviceThenMergedIsBackWhenReadBefore() = watchedElsewhereThenMerged(isReadBefore = true)

    @Test
    fun aChannelWatchedOnAnotherDeviceThenMergedIsBackWhenReadTogether() = watchedElsewhereThenMerged(isReadBefore = false)

    /** The clock went on too far, then was set right. */
    @Test
    fun aChannelTakenOutInTheFutureIsBackOnceWatched() = filled {
        val removals = RecentRemovals(DeviceSettingStore(tv.database, clock))
        val channel = Channel(tvSource, "one")
        clock.instant += 300.days
        removals.add(phoneProfile, listOf(channel))
        clock.instant -= 300.days
        tv.history.add(tvProfile, channel, 2.minutes)
        assertEquals(TwinMerge.DONE, twins(tv).merge(profiles))
        assertEquals(emptySet(), removals.of(tvProfile))
    }

    /**
     * [body] says which playlists the two profiles watched last on this television, which alone knows it; [expected] is then that of the one that stays,
     * whichever device merges.
     */
    private fun lastPlaylist(expected: String?, isMergedHere: Boolean, body: suspend (LastPlaylistStore, Map<String, String>) -> Unit) = filled {
        val last = LastPlaylistStore(DeviceSettingStore(tv.database, clock))
        val lists = listOf(tvProfile to "stays", phoneProfile to "goes", phoneProfile to "deleted").associate { (profile, name) ->
            name to tv.editor.profile(profile).playlists.create(name).also { it.result.issued() }.id
        }
        tv.editor.profile(phoneProfile).playlists.delete(lists.getValue("deleted")).issued()
        body(last, lists)
        exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(if (isMergedHere) tv else phone).merge(profiles))
        converge()
        assertEquals(expected?.let(lists::getValue), last.follow(tvProfile).first())
        assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE instr(key, '$phoneProfile') > 0"))
        // Nobody is told of it.
        assertNull(LastPlaylistStore(DeviceSettingStore(phone.database, clock)).follow(tvProfile).first())
        listOf(tv, phone).forEach { assertEquals(emptyList(), it.texts("SELECT record_id FROM overlay_field WHERE instr(record_id || field, 'last_playlist') > 0")) }
    }

    private fun searchesOnceMerged(isMergedHere: Boolean) = filled {
        val searches = SearchHistoryStore(tv.settings)
        searches.add(tvProfile, "rugby", showsAdults = false)
        searches.add(phoneProfile, "journal", showsAdults = false)
        assertEquals(TwinMerge.DONE, twins(if (isMergedHere) tv else phone).merge(profiles))
        converge()
        assertEquals(listOf("rugby"), searches.follow(tvProfile, showsAdults = true).first(), "its own alone")
        assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE instr(key, '$phoneProfile') > 0"))
    }

    @Test
    fun theSearchesOfTheProfileThatGoesAreForgottenWhenMergedHere() = searchesOnceMerged(isMergedHere = true)

    @Test
    fun theSearchesOfTheProfileThatGoesAreForgottenWhenMergedOnAnotherDevice() = searchesOnceMerged(isMergedHere = false)

    /** That of the other one was watched later. */
    private fun bothHaveALastPlaylist(isMergedHere: Boolean) = lastPlaylist("stays", isMergedHere) { last, lists ->
        last.save(tvProfile, lists.getValue("stays"))
        clock.instant += 1.minutes
        last.save(phoneProfile, lists.getValue("goes"))
    }

    /** [chosen] are the sources that the two profiles are shown on this television, by the place of the profile; the one that stays is then shown [expected]. */
    private fun shownSource(expected: Int, chosen: List<Int?>, isMergedHere: Boolean) = filled {
        val shown = ShownSourceStore(tv.database, clock, io)
        val sources = listOf(tvSource, phoneSource)
        listOf(tvProfile, phoneProfile).zip(chosen).forEach { (profile, source) -> source?.let { assertTrue(shown.choose(profile, sources[it])) } }
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(if (isMergedHere) tv else phone).merge(profiles))
        converge()
        assertEquals(sources[expected], shown.follow(tvProfile).first().sourceId)
        assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE instr(key, '$phoneProfile') > 0"))
    }

    @Test
    fun theProfileThatStaysIsShownItsOwnSourceStill() = shownSource(expected = 1, chosen = listOf(1, 0), isMergedHere = true)

    @Test
    fun theProfileThatStaysIsShownTheSourceOfTheOtherOneWhenItChoseNone() = shownSource(expected = 1, chosen = listOf(null, 1), isMergedHere = true)

    @Test
    fun theProfileThatStaysIsShownTheSourceOfTheOtherOneWhereAnotherDeviceMerged() = shownSource(expected = 1, chosen = listOf(null, 1), isMergedHere = false)

    @Test
    fun theLastPlaylistOfTheProfileThatStaysIsKept() = bothHaveALastPlaylist(isMergedHere = true)

    @Test
    fun theLastPlaylistOfTheProfileThatStaysIsKeptWhereAnotherDeviceMerged() = bothHaveALastPlaylist(isMergedHere = false)

    private fun oneHasALastPlaylist(isMergedHere: Boolean) = lastPlaylist("goes", isMergedHere) { last, lists -> last.save(phoneProfile, lists.getValue("goes")) }

    @Test
    fun theLastPlaylistOfTheProfileThatGoesIsTakenByOneThatHasNone() = oneHasALastPlaylist(isMergedHere = true)

    @Test
    fun theLastPlaylistOfTheProfileThatGoesIsTakenWhereAnotherDeviceMerged() = oneHasALastPlaylist(isMergedHere = false)

    @Test
    fun aLastPlaylistThatIsDeletedIsNotTaken() = lastPlaylist(null, isMergedHere = true) { last, lists -> last.save(phoneProfile, lists.getValue("deleted")) }

    @Test
    fun aLastPlaylistThatIsDeletedGivesWayToTheOther() = lastPlaylist("goes", isMergedHere = true) { last, lists ->
        last.save(tvProfile, "deleted-long-ago")
        last.save(phoneProfile, lists.getValue("goes"))
    }

    /** Another one that was deleted, and not merged, leaves nothing. */
    @Test
    fun aSourceThatIsOnlyDeletedGivesNothing() = filled {
        phone.editor.profile(phoneProfile).addFavourite(Delivered(Channel(phoneSource, "one"))).issued()
        exchange()
        tv.registry.delete(phoneSource)
        converge()
        assertEquals(emptySet(), phone.editor.profile(phoneProfile).favourites())
    }

    @Test
    fun aGuideChosenAmongThoseOfTheSourceThatGoesBecomesThatOfTheOther() = filled {
        val (gone, kept) = listOf(phoneSource, tvSource).map { phone.guides.addAnnounced(it, "https://panel.example.invalid/$it.xml")!! }
        val other = phone.guides.add("https://example.invalid/fictive-guide.xml")
        phone.guides.link(phoneSource, other, GuideOrigin.MANUAL)
        val editor = phone.editor.profile(phoneProfile)
        editor.correctChannel(Delivered(Channel(phoneSource, "one")), ChannelCorrection.Guide(GuideChannel(gone, "one.be")))!!.issued()
        editor.correctChannel(Delivered(Channel(phoneSource, "two")), ChannelCorrection.Guide(GuideChannel(other, "two.be")))!!.issued()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        listOf(phone, tv).forEach { device ->
            assertEquals(GuideChannel(kept, "one.be"), device.editor.household.channel(Channel(tvSource, "one")).guide)
            assertEquals(GuideChannel(other, "two.be"), device.editor.household.channel(Channel(tvSource, "two")).guide)
        }
    }

    /** What a guide says of a channel is not to be asked of one that is not there. */
    @Test
    fun aGuideThatGoesWithItsSourceLeavesNoChoiceBehind() = filled {
        val gone = phone.guides.addAnnounced(phoneSource, "https://panel.example.invalid/fictive.xml")!!
        val channel = Delivered(Channel(phoneSource, "one"))
        phone.editor.profile(phoneProfile).correctChannel(channel, ChannelCorrection.Guide(GuideChannel(gone, "one.be")), GroupCorrection.Name("Mine"))!!.issued()
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        listOf(phone, tv).forEach { device ->
            assertEquals("Mine" to null, device.editor.household.channel(Channel(tvSource, "one")).let { it.name to it.guide })
        }
    }

    @Test
    fun twoListsAreOneWhenTheirAddressIsAndAFileNeverIs() = filled {
        suspend fun add(name: String, secrets: SourceSecrets, address: SourceAddress?): String {
            clock.instant += 1.seconds
            return tv.registry.add(name, address, secrets)
        }
        val list = "http://list.example.invalid/get?account=fictive"
        val ids = listOf(list, list, "$list-other").map { add("List", SourceSecrets.M3u(it), SourceAddress("list.example.invalid")) }
        repeat(2) { add("File", SourceSecrets.M3u(list), null) }
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        val lists = twins(tv).proposed().filterIsInstance<TwinSources>() - sources
        assertEquals(listOf(TwinSources(ids[0], ids[1])), lists)
    }

    private suspend fun JournalBench.name(channel: Channel) = editor.household.channel(channel).name

    private suspend fun JournalBench.name(channel: Channel, name: String?) =
        editor.profile(profiles.current().id).correctChannel(Delivered(channel), GroupCorrection.Name(name))!!.issued()

    /** The phone was off while the television joined, saw that they are one, and merged. It reads all of it at once. */
    @Test
    fun whatStaysMayBeNewToTheDeviceThatHasWhatGoes() {
        lateinit var olderChild: String
        lateinit var child: String
        filled(
            alone = {
                olderChild = tv.profiles.createChild("Zoé", tv.pins.secretOf(Pin.of("1234")!!))!!
                clock.instant += 1.minutes
                child = phone.profiles.createChild("Zoé", phone.pins.secretOf(Pin.of("1234")!!))!!
            },
            meeting = { listOf(phone, tv).forEach { open(it) } },
        ) {
            assertEquals(1, phone.registry.all().size)
            assertEquals(ProfileChange.DONE, phone.profiles.use(child))
            phone.editor.profile(child).addFavourite(Delivered(Channel(phoneSource, "one"))).issued()
            phone.history.add(child, Channel(phoneSource, "one"), 2.minutes)
            phone.guides.link(phoneSource, phone.guides.add("https://example.invalid/fictive-guide.xml"), GuideOrigin.MANUAL)
            phone.sql("INSERT INTO reminder VALUES ('r1', '$child', '$phoneSource', 'one', $STARTS, ${STARTS + 9}, 'Fictive', 1, 0)")
            assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
            assertEquals(TwinMerge.DONE, twins(tv).merge(TwinProfiles(olderChild, child), tv.pass(child), tv.pass(olderChild)))
            open(tv)
            converge()
            assertEquals(olderChild, phone.profiles.current().id)
            assertEquals(listOf("$olderChild $tvSource"), phone.texts("SELECT profile_id || ' ' || source_id FROM reminder"))
            listOf(tv, phone).forEach { device ->
                assertEquals(setOf(Channel(tvSource, "one")), device.editor.profile(olderChild).favourites())
                assertEquals(listOf("one"), device.history.latest(olderChild).first().map { it.key })
                assertEquals(1, device.guides.guidesOf(tvSource).size)
            }
        }
    }

    /** The one that merges moves what it knew, older than what the other device did meanwhile. */
    @Test
    fun aLaterChangeOfWhatWasMovedIsTold() = filled {
        phone.name(Channel(phoneSource, "one"), "Before")
        exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        clock.instant += 1.minutes
        tv.name(Channel(phoneSource, "one"), "After")
        converge()
        listOf(tv, phone).forEach { assertEquals("After", it.name(Channel(tvSource, "one"))) }
    }

    /** The television undoes it on the one that goes, while the phone gives it to the one that stays. */
    private fun undoneMeanwhile(isMergedByBoth: Boolean) = filled {
        val channel = Channel(phoneSource, "one")
        phone.name(channel, "Mine")
        val editors = listOf(phone, tv).map { it.editor.profile(phoneProfile) }
        editors[0].addFavourite(Delivered(channel)).issued()
        editors[0].hide(Delivered(channel)).issued()
        phone.movies.write(phoneProfile, phoneSource, "m/1", 5_000, 60_000)
        phone.episodes.write(phoneProfile, phoneSource, "s", "e/1", 5_000, 60_000)
        exchange()
        clock.instant += 1.minutes
        tv.name(channel, null)
        editors[1].removeFavourites(listOf(channel)).issued()
        editors[1].show(listOf(channel))!!.issued()
        tv.movies.writeSeen(phoneProfile, phoneSource, "m/1")
        tv.episodes.writeSeen(phoneProfile, phoneSource, "s", "e/1")
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        if (isMergedByBoth) assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        converge()
        listOf(tv, phone).forEach { device ->
            assertNull(device.name(Channel(tvSource, "one")))
            assertEquals(emptySet(), device.editor.profile(phoneProfile).favourites())
            assertEquals(emptySet(), device.editor.profile(phoneProfile).hidden())
            assertNull(device.movies.read(phoneProfile, tvSource, "m/1"))
            assertNull(device.episodes.read(phoneProfile, tvSource, "s", "e/1"))
        }
    }

    @Test
    fun whatWasUndoneOnTheOneThatGoesStaysUndone() = undoneMeanwhile(isMergedByBoth = false)

    @Test
    fun whatWasUndoneOnTheOneThatGoesStaysUndoneWhenBothMerge() = undoneMeanwhile(isMergedByBoth = true)

    /** It was not told yet that the movie was watched to its end. */
    @Test
    fun aMovieWatchedToItsEndDoesNotComeBackFromTheOther() = filled {
        listOf(phoneSource, tvSource).forEach { phone.movies.write(phoneProfile, it, "m/1", 5_000, 60_000) }
        exchange()
        clock.instant += 1.minutes
        phone.movies.writeSeen(phoneProfile, tvSource, "m/1")
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        listOf(tv, phone).forEach { assertNull(it.movies.read(phoneProfile, tvSource, "m/1")) }
    }

    /** One seen on either side is seen, when it was last; and one that waits to be resumed on the side that stays does not, seen on the other since. */
    @Test
    fun theMoviesSeenOfTheOneThatGoesAreSeenInTheOneThatStays() = filled {
        phone.movies.write(phoneProfile, tvSource, "ended", 5_000, 60_000)
        phone.movies.writeSeen(phoneProfile, tvSource, "before")
        phone.movies.writeSeen(phoneProfile, phoneSource, "after")
        clock.instant += 1.minutes
        listOf("before", "ended", "alone").forEach { phone.movies.writeSeen(phoneProfile, phoneSource, it) }
        phone.movies.writeSeen(phoneProfile, tvSource, "after")
        val last = clock.instant.toEpochMilliseconds()
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        listOf(tv, phone).forEach { device ->
            val seen = device.database.movieSeenQueries.selectByProfile(phoneProfile).executeAsList().associate { "${it.source_id} ${it.movie_key}" to it.seen_at }
            assertEquals(listOf("before", "ended", "alone", "after").associate { "$tvSource $it" to last }, seen)
            assertNull(device.movies.read(phoneProfile, tvSource, "ended"))
        }
    }

    /** Too late: the other one is gone. */
    @Test
    fun aRefusalOfWhatWasMergedLosesNothing() = filled {
        phone.editor.profile(tvProfile).addFavourite(Delivered(Channel(phoneSource, "one"))).issued()
        assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).refuse(sources))
        converge()
        listOf(tv, phone).forEach { device ->
            assertEquals(listOf(tvSource), device.registry.all().map { it.id })
            assertEquals(setOf(Channel(tvSource, "one")), device.editor.profile(tvProfile).favourites())
        }
    }

    /** A third source of the same account, that both devices know. */
    private suspend fun addThird(): String {
        clock.instant += 1.minutes
        val third = phone.registry.add("Again", phoneAddress, phoneAccount)
        phone.sql("UPDATE source SET last_refreshed_at = 1")
        exchange()
        phone.editor.profile(tvProfile).addFavourite(Delivered(Channel(third, "one"))).issued()
        clock.instant += 1.minutes
        return third
    }

    private suspend fun mergeInTurn(device: JournalBench, third: String) {
        assertEquals(TwinMerge.DONE, twins(device).refuse(TwinSources(tvSource, third)))
        assertEquals(TwinMerge.DONE, twins(device).merge(TwinSources(phoneSource, third)))
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(device).merge(sources))
    }

    private suspend fun assertGivenByThePhone() = listOf(tv, phone).forEach { device ->
        assertEquals(listOf(tvSource), device.registry.all().map { it.id })
        assertEquals(setOf(Channel(tvSource, "one")), device.editor.profile(tvProfile).favourites())
    }

    @Test
    fun whatGoesTwiceIsFollowedToTheEnd() = filled {
        mergeInTurn(tv, addThird())
        converge()
        assertGivenByThePhone()
    }

    /** Neither knows of the merge of the other: what the first one gave its things to is gone. */
    @Test
    fun whatIsMergedIntoWhatAnotherDeviceMergesIsFollowed() = filled {
        val third = addThird()
        assertEquals(TwinMerge.DONE, twins(tv).refuse(TwinSources(tvSource, third)))
        assertEquals(TwinMerge.DONE, twins(tv).merge(TwinSources(phoneSource, third)))
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        assertGivenByThePhone()
    }

    /** The one that knows of both merges publishes the state of the vault before the other one comes back: the phone, whose source went twice, reads nothing else. */
    @Test
    fun whatGoesIntoWhatIsGoneAlreadyIsFollowedInTheStateToo() = filled {
        val third = addThird()
        val tablet = addTablet()
        // The television says where the third one goes, the tablet that this one goes too.
        assertEquals(TwinMerge.DONE, twins(tv).refuse(TwinSources(tvSource, third)))
        assertEquals(TwinMerge.DONE, twins(tv).merge(TwinSources(phoneSource, third)))
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tablet).merge(sources))
        phone.history.add(phoneProfile, Channel(third, "seen"), 2.minutes)
        open(tv)
        publishAndPurge(tablet)
        open(phone)
        assertEquals(listOf(Channel(tvSource, "seen")), phone.history.latest(phoneProfile).first())
    }

    private suspend fun addTablet(): JournalBench {
        val tablet = JournalBench.launch(driver(), clock, io, TABLET, "Tablet")
        tv.admit(tablet)
        tv.database.keyringQueries.selectLatest().executeAsOne().run { phone.database.keyringQueries.insert(version, epoch, sha256, sealed_, accepted_at) }
        storage.learnFrom(tv)
        exchange()
        open(tablet)
        return tablet
    }

    /** Two devices merged the same: what the tablet says of it stands for nothing by the side of what the television said, but its deletion is all that the phone reads first. */
    @Test
    fun aDeletionNeverComesWithoutTheMergeThatItIsOf() = filled {
        val tablet = addTablet()
        phone.history.add(phoneProfile, Channel(phoneSource, "seen"), 2.minutes)
        assertEquals(TwinMerge.DONE, twins(tablet).merge(sources))
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        open(tv)
        tablet.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(tablet)
        storage.purged = storage.snapshots.last().position.toInt()
        open(phone)
        assertEquals(listOf(Channel(tvSource, "seen")), phone.history.latest(phoneProfile).first())
    }

    /** The journal of the merges is gone: the state of the vault alone tells where things went. */
    @Test
    fun aDeviceThatComesBackToASnapshotGivesWhatItHas() = filled {
        mergeInTurn(tv, addThird())
        repeat(2) { open(tv) }
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(tv)
        storage.purged = storage.snapshots.last().position.toInt()
        converge()
        assertGivenByThePhone()
    }

    private suspend fun publishAndPurge(device: JournalBench) {
        repeat(2) { open(device) }
        device.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(device)
        storage.purged = storage.snapshots.last().position.toInt()
    }

    /** Known by all before the merge, it is in the state of the vault under the name of what stays: its former place was not emptied by someone. */
    @Test
    fun aDeviceThatComesBackToASnapshotTakesNothingAway() = filled {
        phone.editor.profile(phoneProfile).addFavourite(Delivered(Channel(phoneSource, "one"))).issued()
        phone.editor.profile(phoneProfile).hide(Delivered(Channel(tvSource, "two"))).issued()
        converge()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        assertEquals(TwinMerge.DONE, twins(tv).merge(profiles))
        publishAndPurge(tv)
        converge()
        assertGivenByThePhone()
        listOf(tv, phone).forEach { assertEquals(setOf(Channel(tvSource, "two")), it.editor.profile(tvProfile).hidden()) }
    }

    /** No merge here: the guide that a source announced serves another one since, and the television reads all of it at once. */
    @Test
    fun aGuideOutlivesTheSourceThatAnnouncedItWhereAnotherOneUsesIt() = filled {
        val guide = phone.guides.addAnnounced(phoneSource, "https://panel.example.invalid/fictive.xml")!!
        phone.guides.link(tvSource, guide, GuideOrigin.MANUAL)
        clock.instant += 1.minutes
        phone.registry.delete(phoneSource)
        converge()
        listOf(phone, tv).forEach { device -> assertEquals(listOf(guide), device.guides.guidesOf(tvSource).map { it.guideId }) }
    }

    /** As [whatStaysMayBeNewToTheDeviceThatHasWhatGoes], for what the phone chose among the guides of its own source. */
    @Test
    fun aGuideChosenBeforeTheOtherSourceWasKnownBecomesThatOfTheOther() {
        lateinit var gone: String
        lateinit var kept: String
        filled(
            alone = {
                gone = phone.guides.addAnnounced(phoneSource, "https://panel.example.invalid/gone.xml")!!
                kept = tv.guides.addAnnounced(tvSource, "https://panel.example.invalid/kept.xml")!!
            },
            meeting = { listOf(phone, tv).forEach { open(it) } },
        ) {
            phone.editor.profile(phoneProfile).correctChannel(Delivered(Channel(phoneSource, "one")), ChannelCorrection.Guide(GuideChannel(gone, "one.be")))!!.issued()
            assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
            open(tv)
            converge()
            listOf(phone, tv).forEach { assertEquals(GuideChannel(kept, "one.be"), it.editor.household.channel(Channel(tvSource, "one")).guide) }
        }
    }

    /** Told already, but not to the one that merges. */
    @Test
    fun aGuideLinkedMeanwhileIsKept() = filled {
        val guide = phone.guides.add("https://example.invalid/fictive-guide.xml")
        phone.guides.link(phoneSource, guide, GuideOrigin.MANUAL)
        open(phone)
        assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        converge()
        listOf(phone, tv).forEach { device -> assertEquals(listOf(guide), device.guides.guidesOf(tvSource).map { it.guideId }) }
    }

    /** The journal no longer says what the television added, but its state does, which is read last: the merge comes before what stays. */
    @Test
    fun whatStaysMayBeToldOfAfterTheMerge() {
        lateinit var olderChild: String
        lateinit var child: String
        filled(
            alone = {
                olderChild = tv.profiles.createChild("Zoé", tv.pins.secretOf(Pin.of("1234")!!))!!
                clock.instant += 1.minutes
                child = phone.profiles.createChild("Zoé", phone.pins.secretOf(Pin.of("1234")!!))!!
            },
            meeting = {
                open(phone)
                publishAndPurge(tv)
            },
        ) {
            val channel = Channel(phoneSource, "one")
            assertEquals(ProfileChange.DONE, phone.profiles.use(child))
            phone.editor.profile(child).addFavourite(Delivered(channel)).issued()
            phone.history.add(child, channel, 2.minutes)
            phone.movies.write(child, phoneSource, "m/1", 5_000, 60_000)
            phone.guides.link(phoneSource, phone.guides.add("https://example.invalid/fictive-guide.xml"), GuideOrigin.MANUAL)
            phone.sql("INSERT INTO reminder VALUES ('r1', '$child', '$phoneSource', 'one', $STARTS, ${STARTS + 9}, 'Fictive', 1, 0)")
            assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
            assertEquals(TwinMerge.DONE, twins(tv).merge(profiles))
            assertEquals(TwinMerge.DONE, twins(tv).merge(TwinProfiles(olderChild, child), tv.pass(child), tv.pass(olderChild)))
            open(tv)
            converge()
            assertEquals(olderChild, phone.profiles.current().id)
            assertEquals(listOf("$olderChild $tvSource"), phone.texts("SELECT profile_id || ' ' || source_id FROM reminder"))
            listOf(tv, phone).forEach { device ->
                assertEquals(setOf(tvProfile, olderChild), device.profiles.all().map { it.id }.toSet())
                assertEquals(setOf(Channel(tvSource, "one")), device.editor.profile(olderChild).favourites())
                assertEquals(listOf(Channel(tvSource, "one")), device.history.latest(olderChild).first())
                assertEquals(5_000L, device.movies.read(olderChild, tvSource, "m/1")?.positionMs)
                assertEquals(1, device.guides.guidesOf(tvSource).size)
            }
        }
    }

    /** The phone reads the merge and the erasure together, with what it watched before both. */
    @Test
    fun whatWasForgottenAfterTheMergeStaysForgotten() = filled {
        phone.history.add(phoneProfile, Channel(phoneSource, "seen"), 2.minutes)
        exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(profiles))
        clock.instant += 1.minutes
        tv.history.clear(tvProfile)
        converge()
        listOf(tv, phone).forEach { assertEquals(emptyList(), it.history.latest(tvProfile).first()) }
    }

    /** A backup made before the merge; the one it is of never comes back. */
    @Test
    fun whatIsReadLateOfWhatWasMergedFollowsIt() = filled {
        val tablet = addTablet()
        val one = Channel(phoneSource, "one")
        val guide = phone.guides.add("https://example.invalid/fictive-guide.xml")
        phone.guides.link(phoneSource, guide, GuideOrigin.MANUAL)
        phone.editor.profile(phoneProfile).addFavourite(Delivered(one)).issued()
        phone.name(one, "Mine")
        phone.history.add(phoneProfile, one, 2.minutes)
        phone.movies.write(phoneProfile, phoneSource, "m/1", 5_000, 60_000)
        val former = phone.told()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        assertEquals(TwinMerge.DONE, twins(tv).merge(profiles))
        repeat(2) { listOf(tv, tablet).forEach { open(it) } }
        assertTrue(tv.receiver.receive(ReceivedRecords(former.fields, former.entries), isToBeTold = true))
        repeat(2) { listOf(tv, tablet).forEach { open(it) } }
        listOf(tv, tablet).forEach { device ->
            assertEquals(setOf(Channel(tvSource, "one")), device.editor.profile(tvProfile).favourites())
            assertEquals("Mine", device.name(Channel(tvSource, "one")))
            assertEquals(listOf(Channel(tvSource, "one")), device.history.latest(tvProfile).first())
            assertEquals(5_000L, device.movies.read(tvProfile, tvSource, "m/1")?.positionMs)
            assertEquals(listOf(guide), device.guides.guidesOf(tvSource).map { it.guideId })
            assertEquals(emptyList(), device.texts("SELECT record_id FROM overlay_set WHERE instr(record_id || element, '$phoneSource') > 0 AND record_id != 'deleted_sources'"))
            assertEquals(emptyList(), device.texts("SELECT record_id FROM overlay_field WHERE instr(record_id, '$phoneSource') > 0 OR instr(record_id, '$phoneProfile') > 0"))
        }
        // The one it is of comes back after all.
        repeat(2) { listOf(phone, tv, tablet).forEach { open(it) } }
        assertSame()
    }

    @Test
    fun whatWasAddedOfBothAtOnceIsTakenOutOfEachAlone() = filled {
        val editor = phone.editor.profile(phoneProfile)
        editor.addFavourites(listOf(Delivered(Channel(tvSource, "one")), Delivered(Channel(phoneSource, "one")))).issued()
        clock.instant += 1.seconds
        editor.removeFavourite(Channel(phoneSource, "one")).issued()
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        listOf(tv, phone).forEach { assertEquals(setOf(Channel(tvSource, "one")), it.editor.profile(phoneProfile).favourites()) }
    }

    /** The television never heard of it. */
    @Test
    fun anAnnouncedGuideGivenAnotherAddressIsTheUsers() = filled {
        val guide = phone.guides.addAnnounced(phoneSource, "https://panel.example.invalid/fictive.xml")!!
        phone.guides.update(guide, 0, 86_400_000, "https://example.invalid/fictive-guide.xml")
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(phone).merge(sources))
        converge()
        listOf(phone, tv).forEach { device -> assertEquals(listOf(guide), device.guides.guidesOf(tvSource).map { it.guideId }) }
    }

    /** The one that merges reads that it was unlinked only then. */
    @Test
    fun aGuideUnlinkedMeanwhileStaysUnlinked() = filled {
        val guide = phone.guides.add("https://example.invalid/fictive-guide.xml")
        phone.guides.link(phoneSource, guide, GuideOrigin.MANUAL)
        exchange()
        clock.instant += 1.minutes
        phone.guides.unlink(phoneSource, guide)
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        converge()
        listOf(phone, tv).forEach { device -> assertEquals(emptyList(), device.guides.guidesOf(tvSource)) }
    }

    @Test
    fun aGuideFormerlyUnlinkedFromTheOneThatStaysComesWithTheOther() = filled {
        val guide = phone.guides.add("https://example.invalid/fictive-guide.xml")
        phone.guides.link(tvSource, guide, GuideOrigin.MANUAL)
        exchange()
        clock.instant += 1.minutes
        phone.guides.unlink(tvSource, guide)
        clock.instant += 1.minutes
        phone.guides.link(phoneSource, guide, GuideOrigin.MANUAL)
        open(phone)
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(sources))
        converge()
        listOf(phone, tv).forEach { device -> assertEquals(listOf(guide), device.guides.guidesOf(tvSource).map { it.guideId }) }
    }

    /** Merged by both, the link is one: unlinked once, it is unlinked. */
    @Test
    fun aGuideOfASourceMergedTwiceIsUnlinkedAtOnce() = filled {
        val guide = phone.guides.add("https://example.invalid/fictive-guide.xml")
        phone.guides.link(phoneSource, guide, GuideOrigin.MANUAL)
        exchange()
        clock.instant += 1.minutes
        listOf(tv, phone).forEach { assertEquals(TwinMerge.DONE, twins(it).merge(sources)) }
        clock.instant += 1.minutes
        tv.guides.unlink(tvSource, guide)
        converge()
        listOf(phone, tv).forEach { device -> assertEquals(emptyList(), device.guides.guidesOf(tvSource)) }
    }

    private companion object {
        /** A programme that is still to come: nothing is kept of one that is long over. */
        const val STARTS = 4_000_000_000_000
    }
}
