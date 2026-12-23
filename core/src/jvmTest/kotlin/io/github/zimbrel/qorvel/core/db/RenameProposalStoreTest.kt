package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** What is proposed of the channels and of the groups a source renamed, and what becomes of what was given to them. Fictive values only. */
class RenameProposalStoreTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val sources = SourceStore(database, clock)
    private val source = sources.add(SourceType.M3U, "Fictive", SourceAddress("example.invalid"))
    private val store = ChannelStore(database, vault, io)
    private val proposals = RenameProposalStore(database, vault, io)
    private val editor = OverlayEditor(database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io)), io)
    private val main by lazy { ProfileStore(database, clock).run { ensureDefault(); current().id } }
    private val mine by lazy { editor.profile(main) }
    private val other by lazy { editor.profile(ProfileStore(database, clock).create("Other")!!) }

    @BeforeTest
    fun insertAChild() {
        main
        database.profileQueries.insertChild(SMALL, SMALL, ByteArray(32), ByteArray(16), LATER, LATER)
    }

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    /** Its key is its name unless told otherwise, as that of a list without identifiers. */
    private fun channel(name: String, group: String? = null, key: String = name, stream: String = name, adult: Boolean = false) =
        ReadChannel(key = key, name = name, stream = StreamRef.Address("http://s.invalid/$stream.ts"), groupKey = group, adult = adult)

    /** Its groups are those its channels name. */
    private suspend fun import(day: Int, vararg list: ReadChannel, adults: Set<String> = emptySet(), isLookedFor: Boolean = true) {
        val groups = list.mapNotNull { it.groupKey }.distinct().mapIndexed { order, it -> ReadCategory(it, it, order, adult = it in adults) }
        store.replaceCache(source, groups, list.toList(), refreshedAt = FIXED_INSTANT + day.days)
        if (isLookedFor) proposals.computeDue()
    }

    private suspend fun shown(profile: String = main, pass: PinPass? = null) = proposals.follow(profile, pass).first()

    private suspend fun names(profile: String = main, pass: PinPass? = null) = shown(profile, pass).map { "${it.goneName} > ${it.newName}" }

    private fun of(name: String) = Channel(source, name)

    private fun delivered(name: String) = Delivered(of(name), name)

    private fun group(key: String) = ProviderGroup(source, key)

    private fun count(table: String) = driver.rows("SELECT count(*) FROM $table").single().single()!!.toInt()

    private val history = WatchHistoryStore(database, clock, io)

    @Test
    fun onlyWhatSomeoneOrganisedIsProposed() = test {
        import(0, channel("Alpha"), channel("Bravo"), channel("Charlie"), channel("Delta"), channel("Echo"), channel("Stays"))
        mine.hide(delivered("Alpha")).issued()
        other.place(OrderContainer.Favourites, of("Bravo"), "V").issued()
        mine.correctChannel(delivered("Charlie"), GroupCorrection.Name("Mine")).issued()
        // Given, then taken back.
        mine.addFavourite(delivered("Delta")).issued()
        mine.removeFavourite(of("Delta")).issued()

        import(1, channel("Alpha HD"), channel("Bravo HD"), channel("Charlie HD"), channel("Delta HD"), channel("Echo HD"), channel("Stays"))

        assertEquals(setOf("Alpha > Alpha HD", "Bravo > Bravo HD", "Charlie > Charlie HD"), names().toSet())
        assertEquals(setOf(SameChannelReason.NAME), shown().first().reasons)
        assertEquals(of("Alpha") to of("Alpha HD"), shown().first { it.goneName == "Alpha" }.run { gone to new })
    }

    /** Nobody is to wait for the one that looks for them: it runs apart, when nothing plays. */
    @Test
    fun aRefreshEmptiesWhatWasProposedUntilItIsLookedForAgain() = test {
        import(0, channel("Alpha"), channel("Stays"))
        mine.hide(delivered("Alpha")).issued()
        import(1, channel("Alpha HD"), channel("Stays"))
        assertEquals(listOf("Alpha > Alpha HD"), names())

        import(2, channel("Alpha HD"), channel("Stays"), channel("New"), isLookedFor = false)
        assertEquals(emptyList(), names())
        proposals.computeDue()
        assertEquals(listOf("Alpha > Alpha HD"), names())
        // The same list: nothing to look for.
        import(3, channel("Alpha HD"), channel("Stays"), channel("New"), isLookedFor = false)
        assertEquals(listOf("Alpha > Alpha HD"), names())

        import(4, channel("Alpha"), channel("Alpha HD"), channel("Stays"))
        assertEquals(emptyList(), names(), "it is back")
    }

    @Test
    fun allThatWasGivenGoesToTheNewNameInEveryProfile() = test {
        import(0, channel("Alpha", "news"), channel("Stays", "news"))
        val alpha = delivered("Alpha")
        val guide = GuideChannel("guide", "alpha.be")
        mine.correctChannel(
            alpha, GroupCorrection.Name("Mine"), ChannelCorrection.Logo("http://l.invalid/mine.png"), GroupCorrection.InCountry("BE"), GroupCorrection.WithTheme("news"),
            ChannelCorrection.Guide(guide),
        ).issued()
        mine.addFavourite(alpha).issued()
        mine.place(OrderContainer.Favourites, of("Alpha"), "V").issued()
        mine.place(group("news"), of("Alpha"), "X").issued()
        val personal = mine.createGroup("Own", position = null, listOf(alpha)).group
        val playlist = other.playlists.create("Evening", listOf(delivered("Stays"), alpha)).id
        val elsewhere = Channel("elsewhere", "alpha")
        mine.variants.accept(listOf(alpha, Delivered(elsewhere, "Alpha"))).issued()
        other.hide(alpha).issued()
        other.place(Country("BE"), of("Alpha"), "W").issued()
        editor.profile(SMALL).addFavourite(alpha).issued()
        history.add(main, of("Alpha"), 5.minutes)
        history.add(other.profileId, of("Stays"), 5.minutes)
        history.add(other.profileId, of("Alpha"), 5.minutes)

        import(1, channel("Alpha HD", "news"), channel("Stays", "news"))
        // Nothing before someone says so.
        assertEquals(setOf(of("Alpha")), mine.favourites())
        assertEquals(setOf<Any>(of("Alpha")), other.hidden())
        mine.rename(of("Alpha"), delivered("Alpha HD")).issued()

        val new = of("Alpha HD")
        val corrections = editor.household.channel(new)
        assertEquals(listOf("Mine", "http://l.invalid/mine.png", "BE", "news", "Alpha HD"), corrections.run { listOf(name, logoUrl, country, theme, deliveredName) })
        assertEquals(guide, corrections.guide)
        assertEquals(setOf(new), mine.favourites())
        assertEquals("V", mine.positions(OrderContainer.Favourites)[new]?.key)
        assertEquals("X", mine.positions(group("news"))[new]?.key)
        assertEquals(setOf(new), mine.members(personal))
        assertEquals(listOf(of("Stays"), new), other.playlists.members(playlist))
        assertEquals(setOf<Any>(of("Stays"), new), other.playlists.all().getValue(playlist).order.keys)
        assertEquals(listOf(new, elsewhere), mine.variants.all().single().channels)
        assertEquals(setOf<Any>(new), other.hidden())
        assertEquals("W", other.positions(Country("BE"))[new]?.key)
        assertEquals(setOf(new), editor.profile(SMALL).favourites())
        assertEquals(listOf(new), history.latest(main).first())
        assertEquals(listOf(new, of("Stays")), history.latest(other.profileId).first())
        // Nothing is left of the former one.
        assertEquals(listOf(null, null, null, null), editor.household.channel(of("Alpha")).run { listOf(name, logoUrl, country, theme) })
        assertEquals(setOf(new), mine.positions(OrderContainer.Favourites).keys)
        assertEquals(emptyList(), shown())
        import(2, channel("Alpha HD", "news"), channel("Stays", "news"), channel("More", "news"))
        assertEquals(emptyList(), shown())
        assertEquals(emptyList(), driver.rows("SELECT * FROM overlay_field WHERE value_text LIKE '%l.invalid%'"), "the address of the logo stays encrypted")
    }

    /** What is moved is read before the gesture is made: what was written in between is moved too, not lost. */
    @Test
    fun whatIsWrittenWhileTheRenamingIsMadeIsNotLost() = test {
        import(0, channel("Alpha"), channel("Stays"))
        mine.correctChannel(delivered("Alpha"), GroupCorrection.Name("Mine")).issued()
        import(1, channel("Alpha HD"), channel("Stays"))
        var transactions = 0
        driver.beforeTransaction = {
            // Once the fields to move were read, before the gesture is written: as another gesture would.
            if (transactions++ == 1) {
                driver.execute(null, "UPDATE overlay_field SET value_text = 'Later' WHERE value_text = 'Mine'", 0)
            }
        }
        mine.rename(of("Alpha"), delivered("Alpha HD")).issued()
        driver.beforeTransaction = null

        assertEquals("Later", editor.household.channel(of("Alpha HD")).name)
        assertEquals(null, editor.household.channel(of("Alpha")).name)
    }

    /** The one it became may have been organised meanwhile: what was given last is kept. */
    @Test
    fun whatTheNewOneWasGivenIsKept() = test {
        import(0, channel("Alpha"), channel("Stays"))
        mine.correctChannel(delivered("Alpha"), GroupCorrection.Name("Former"), GroupCorrection.InCountry("BE")).issued()
        mine.place(OrderContainer.Favourites, of("Alpha"), "V").issued()
        import(1, channel("Alpha HD"), channel("Stays"))
        mine.correctChannel(delivered("Alpha HD"), GroupCorrection.Name("Latter")).issued()
        mine.place(OrderContainer.Favourites, of("Alpha HD"), "X").issued()

        mine.rename(of("Alpha"), delivered("Alpha HD")).issued()

        assertEquals("Latter" to "BE", editor.household.channel(of("Alpha HD")).run { name to country })
        assertEquals("X", mine.positions(OrderContainer.Favourites)[of("Alpha HD")]?.key)
    }

    @Test
    fun whatIsRefusedIsNotProposedAgain() = test {
        import(0, channel("Alpha"), channel("Stays"))
        other.hide(delivered("Alpha")).issued()
        import(1, channel("Alpha HD"), channel("Stays"))
        // Asked about a list that changed meanwhile.
        mine.refuseRename(of("Alpha"), of("Alpha 4K")).issued()
        assertEquals(listOf("Alpha > Alpha HD"), names())
        mine.refuseRename(of("Alpha"), of("Alpha HD")).issued()
        assertEquals(emptyList(), names())
        assertEquals(setOf<Any>(of("Alpha")), other.hidden())

        import(2, channel("Alpha HD"), channel("Stays"), channel("New"))
        assertEquals(emptyList(), names(), "the same one")
        assertEquals(emptyList(), names(other.profileId))
        import(3, channel("Alpha HD"), channel("Stays"), channel("New"), channel("Omega", stream = "Alpha"))
        assertEquals(listOf("Alpha > Omega"), names(), "another one")
    }

    @Test
    fun theNextOneIsProposedOnceTheSurestIsRefused() = test {
        import(0, channel("Alpha"), channel("Stays"))
        mine.hide(delivered("Alpha")).issued()
        val both = arrayOf(channel("Alpha HD", stream = "Alpha"), channel("Alpha 4K"), channel("Stays"))
        import(1, *both)
        assertEquals(listOf("Alpha > Alpha HD"), names())
        mine.refuseRename(of("Alpha"), of("Alpha HD")).issued()
        import(2, *both, channel("New"))
        assertEquals(listOf("Alpha > Alpha 4K"), names())
    }

    /** The last channel watched stays the last one. */
    @Test
    fun whatWasWatchedOfBothIsAddedUp() = test {
        import(0, channel("Alpha"), channel("Stays"))
        mine.hide(delivered("Alpha")).issued()
        history.add(main, of("Alpha"), 5.minutes)
        history.add(other.profileId, of("Alpha"), 5.minutes)
        history.add(main, of("Stays"), 1.minutes)
        import(1, channel("Alpha HD"), channel("Stays"))
        history.add(main, of("Alpha HD"), 2.minutes)
        mine.rename(of("Alpha"), delivered("Alpha HD")).issued()

        assertEquals(listOf(of("Alpha HD"), of("Stays")), history.latest(main).first())
        assertEquals(listOf(of("Alpha HD")), history.latest(other.profileId).first())
        val watched = database.historyQueries.selectLatest(main, 10L).executeAsList().associate { it.channel_key to it.watched_ms }
        assertEquals(mapOf("Alpha HD" to 7.minutes.inWholeMilliseconds, "Stays" to 1.minutes.inWholeMilliseconds), watched)
    }

    @Test
    fun twoThatAreAsLikelyAreNotProposed() = test {
        import(0, channel("Alpha"), channel("Stays"))
        mine.hide(delivered("Alpha")).issued()
        import(1, channel("Alpha HD", stream = "1"), channel("Alpha 4K", stream = "2"), channel("Stays"))
        assertEquals(emptyList(), names())
    }

    @Test
    fun nothingIsWrittenOfWhatDoesNotHoldAnyMore() = test {
        import(0, channel("Alpha"), channel("Stays"))
        mine.hide(delivered("Alpha")).issued()
        import(1, channel("Alpha HD"), channel("Stays"))
        import(2, channel("Alpha"), channel("Alpha HD"), channel("Stays"), isLookedFor = false)
        assertFailsWith<IllegalStateException> { mine.rename(of("Alpha"), delivered("Alpha HD")) }
        assertEquals(setOf<Any>(of("Alpha")), mine.hidden())

        import(3, channel("Alpha HD"), channel("Stays"))
        assertFailsWith<IllegalStateException>("never proposed") { mine.rename(of("Alpha"), delivered("Stays")) }
        sources.delete(source)
        assertFailsWith<IllegalStateException> { mine.rename(of("Alpha"), delivered("Alpha HD")) }
        assertEquals(emptySet(), mine.hidden())
    }

    /** They change the lists of everyone. */
    @Test
    fun aChildsProfileAnswersWithItsPinAlone() = test {
        import(0, channel("Alpha"), channel("Bravo"), channel("Stays"))
        mine.hide(delivered("Alpha")).issued()
        mine.hide(delivered("Bravo")).issued()
        import(1, channel("Alpha HD"), channel("Bravo HD"), channel("Stays"))
        val small = editor.profile(SMALL)
        for (pass in listOf(null, PinPass(main))) {
            assertNull(small.rename(of("Alpha"), delivered("Alpha HD"), pass))
            assertNull(small.refuseRename(of("Alpha"), of("Alpha HD"), pass))
        }
        assertEquals(2, names(SMALL).size)
        assertEquals(setOf<Any>(of("Alpha"), of("Bravo")), mine.hidden())

        small.rename(of("Alpha"), delivered("Alpha HD"), PinPass(SMALL)).issued()
        small.refuseRename(of("Bravo"), of("Bravo HD"), PinPass(SMALL)).issued()
        assertEquals(setOf<Any>(of("Alpha HD"), of("Bravo")), mine.hidden())
        assertEquals(emptyList(), names())
    }

    /** By the provider, by their name or by their group, on either side: not even the name is to be read. */
    @Test
    fun whatIsForAdultsIsNamedToThePinOfAnAdultAlone() = test {
        import(0, channel("Alpha"), channel("Bravo", adult = true), channel("Zeta", "night"), channel("Night XXX", "more"), channel("Stays"), adults = setOf("night"))
        listOf("Alpha", "Bravo", "Zeta", "Night XXX").forEach { mine.hide(delivered(it)).issued() }
        mine.hide(Delivered(group("night"), "night")).issued()
        import(1, channel("Alpha HD"), channel("Bravo HD", stream = "b"), channel("Zeta HD", "NIGHT+"), channel("Night XXX HD", "more"), channel("Stays"))

        val all = setOf("Alpha > Alpha HD", "Bravo > Bravo HD", "Zeta > Zeta HD", "Night XXX > Night XXX HD", "night > NIGHT+")
        assertEquals(all, names(pass = PinPass(main)).toSet())
        assertEquals(listOf("Alpha > Alpha HD"), names())
        assertEquals(listOf("Alpha > Alpha HD"), names(SMALL))
        assertEquals(listOf("Alpha > Alpha HD"), names(SMALL, PinPass(SMALL)))
    }

    /** Its key is its title: its channels, which kept theirs, tell where it went. */
    @Test
    fun aRenamedGroupIsProposedAndTakesItsOrganisationAlong() = test {
        import(0, channel("Alpha", "Infos"), channel("Bravo", "Infos"), channel("Charlie", "Infos"), channel("Stays", "Others"))
        val infos = Delivered(group("Infos"), "Infos")
        mine.hide(infos).issued()
        mine.place(group("Infos"), of("Bravo"), "B").issued()
        other.place(OrderContainer.Groups, group("Infos"), "V").issued()
        mine.correctGroup(infos, GroupCorrection.WithTheme("news")).issued()
        import(1, channel("Alpha", "Actualité"), channel("Bravo", "Actualité"), channel("Charlie", "Others"), channel("Stays", "Others"))

        val found = shown().single()
        assertEquals(group("Infos") to group("Actualité"), found.gone to found.new)
        assertEquals(setOf(SameChannelReason.STREAM), found.reasons)
        mine.rename(found.gone, Delivered(group("Actualité"), "Actualité")).issued()

        assertEquals(setOf<Any>(group("Actualité")), mine.hidden())
        assertEquals("B", mine.positions(group("Actualité"))[of("Bravo")]?.key)
        assertEquals(emptyMap(), mine.positions(group("Infos")))
        assertEquals("V", other.positions(OrderContainer.Groups)[group("Actualité")]?.key)
        assertEquals("news" to "Actualité", editor.household.group(group("Actualité")).run { theme to deliveredName })
        assertEquals(emptyList(), shown())
    }

    /** Without an identifier, the key of a channel comes from its group too: both are new, and one tells the other. */
    @Test
    fun aRenamedGroupIsFoundByItsRenamedChannels() = test {
        fun list(group: String) = arrayOf(channel("Alpha", group, key = "Alpha/$group"), channel("Bravo", group, key = "Bravo/$group"), channel("Stays"))
        import(0, *list("Infos"))
        mine.hide(Delivered(group("Infos"), "Infos")).issued()
        mine.addFavourite(Delivered(of("Alpha/Infos"), "Alpha")).issued()
        import(1, *list("Actualité"))
        assertEquals(setOf("Infos > Actualité", "Alpha > Alpha"), names().toSet())
    }

    /** A few channels with an identifier kept their key: they do not tell where the others went. */
    @Test
    fun aGroupIsNotFoundByAFewOfItsChannels() = test {
        fun rest(group: String) = arrayOf("Alpha", "Bravo", "Charlie").map { channel(it, group, key = "$it/$group") }.toTypedArray()
        import(0, channel("One", "Infos"), channel("Two", "Infos"), *rest("Infos"), channel("Stays"))
        mine.hide(Delivered(group("Infos"), "Infos")).issued()
        import(1, channel("One", "Best of"), channel("Two", "Best of"), *rest("Actualité"), channel("Stays"))
        assertEquals(listOf("Infos > Actualité"), names())
    }

    @Test
    fun aGroupThatIsBackSplitOrMergedIsNotProposed() = test {
        import(0, channel("Alpha", "Infos"), channel("Bravo", "Infos"), channel("Charlie", "Jeux"), channel("Stays", "Others"))
        for (name in listOf("Infos", "Jeux")) mine.hide(Delivered(group(name), name)).issued()
        import(1, channel("Alpha", "North"), channel("Bravo", "South"), channel("Charlie", "Others"), channel("Stays", "Others"))
        assertEquals(emptyList(), names(), "split, and one into a group that was there")
        import(2, channel("Alpha", "All"), channel("Bravo", "All"), channel("Charlie", "All"), channel("Stays", "Others"))
        import(3, channel("Alpha", "Infos"), channel("Bravo", "Infos"), channel("Charlie", "Jeux"), channel("Stays", "Others"))
        assertEquals(emptyList(), names(), "back")
    }

    @Test
    fun nothingIsProposedAcrossAChangeOfSecrets() = test {
        import(0, channel("Alpha", "Infos"), channel("Stays"))
        mine.hide(delivered("Alpha")).issued()
        mine.hide(Delivered(group("Infos"), "Infos")).issued()
        import(1, channel("Alpha HD", "INFOS"), channel("Stays"))
        assertEquals(2, names().size)

        sources.update(source, "Fictive", SourceAddress("example.invalid"), streamFormatOverride = null, newSecrets = true)
        assertEquals(emptyList(), names())
        assertFailsWith<IllegalStateException> { mine.rename(of("Alpha"), delivered("Alpha HD")) }
        import(2, channel("Alpha 4K", "Infos+"), channel("Stays"))
        assertEquals(emptyList(), names())
        assertEquals(0, count("group_turnover"))
    }

    @Test
    fun nothingIsKeptForEverNorOfADeletedSource() = test {
        suspend fun renamed(day: Int, name: String) {
            import(day, channel(name, "Infos $name"), channel("Stays"))
            mine.hide(delivered(name)).issued()
            import(day + 1, channel("$name HD", "News $name"), channel("Stays"))
            assertEquals(listOf(2, 1), listOf(count("group_turnover"), count("rename_proposal")))
        }
        renamed(0, "Alpha")
        store.noteUnchanged(source, FIXED_INSTANT + 93.days)
        assertEquals(listOf(0, 0), listOf(count("group_turnover"), count("rename_proposal")))

        import(94, channel("Stays"))
        store.noteUnchanged(source, FIXED_INSTANT + 187.days)
        renamed(188, "Bravo")
        import(190, channel("Bravo HD", "News Bravo"), channel("Stays"), channel("New"), isLookedFor = false)
        sources.delete(source)
        assertEquals(listOf(0, 0), listOf(count("group_turnover"), count("rename_proposal")))
        assertEquals(emptyList(), driver.rows("SELECT key FROM device_setting WHERE key LIKE '%$source%'"))
    }

    /** One too short to be believed stays out, and one that never came whole. */
    @Test
    fun nothingIsNotedOfAListThatIsNotPutInPlace() = test {
        val whole = (1..150).map { channel("Channel $it", "Group $it") }
        import(0, channel("Alpha", "Infos"), *whole.toTypedArray())
        mine.hide(delivered("Alpha")).issued()
        fun noted() = listOf("group_turnover", "rename_proposal", "channel_appeared").map(::count) to database.deviceSettingQueries.selectByKey("renames_due:$source").executeAsOneOrNull()
        val before = noted()

        val short = listOf(channel("Alpha HD", "INFOS"))
        store.stage(source, store.seal(source, short.withIndex().toList()))
        val swap = store.commitImport(source, listOf(ReadCategory("INFOS", "INFOS", 0)), store.sealGuides(source, emptyList()), FIXED_INSTANT + 1.days)
        assertEquals(ListSwap.Refused::class, swap::class)
        assertEquals(before, noted())

        // One that failed as it was read.
        store.clearImport(source)
        store.stage(source, store.seal(source, short.withIndex().toList()))
        store.clearImport(source)
        proposals.computeDue()
        assertEquals(before, noted())
        assertEquals(emptyList(), names())
    }

    private companion object {
        const val SMALL = "small"

        /** Made after the first one, which stays the one in use. */
        val LATER = FIXED_INSTANT.toEpochMilliseconds() + 1
    }
}
