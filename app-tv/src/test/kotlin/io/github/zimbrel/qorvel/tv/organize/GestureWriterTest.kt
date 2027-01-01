package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger

/** What a gesture of the list becomes in the database of the app, and in the lists made from it. Fictive channels only. */
@RunWith(RobolectricTestRunner::class)
class GestureWriterTest {

    @get:Rule
    val app = SourceTestApp()

    /** The app with two countries and two themes of two channels each, once they are classified. */
    private suspend fun started(key: VaultCipher = AesGcmCipher.sessionKey()): Pair<AppGraph, Map<String, Channel>> {
        app.answer("/list.m3u", "#EXTM3U\n" + NAMES.joinToString("") { name ->
            "#EXTINF:-1 tvg-country=\"${name.take(2)}\" tvg-logo=\"http://logos.invalid/$name.png\" group-title=\"${if ("News" in name) "News" else "Sports"}\",$name\nhttp://stream.invalid/$name\n"
        })
        val graph = app.start(key).also { it.start() }
        val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
        val source = graph.sources.await().add("Fictive", entry.addresses.single(), entry.secrets)
        graph.importer.await().import(source)
        val lists = graph.lists { it.channels.size == NAMES.size && it.places() == PLACES }
        return graph to lists.channels.entries.associate { (channel, shown) -> shown.name to channel }
    }

    private fun ChannelLists.places() = of(ChannelRanking.COUNTRY_THEME).groups.map { it.key }.toSet()

    private suspend fun AppGraph.lists(wanted: (ChannelLists) -> Boolean): ChannelLists =
        withTimeout(SourceTestApp.TIMEOUT_MS) { channelLists().filterNotNull().first { it.isCurrent && wanted(it) } }

    private suspend fun AppGraph.write(gesture: OrganizeGesture<Channel>) = assertEquals("$gesture", GestureEnd.Done, organizer.write(gesture).await())

    /** What every ranking shows, group after group. */
    private fun ChannelLists.told(): List<List<Pair<String, List<Channel>>>> = ChannelRanking.entries.map { ranking -> of(ranking).groups.map { it.key to it.channels.toList() } }

    @Test
    fun whatIsHiddenLeavesTheThreeRankingsAndComesBack() = runBlocking {
        val (graph, byName) = started()
        val whole = graph.lists { true }.told()
        val sport = CountryTheme("BE", "sport")
        val cases = listOf(
            OrganizeGesture.HideChannel(byName.getValue("BE News")) to listOf("BE News"),
            OrganizeGesture.HideCountry("BE") to listOf("BE News", "BE Arena"),
            OrganizeGesture.HideTheme("news") to listOf("BE News", "FR News"),
            OrganizeGesture.HideGroup(Country("BE").encode()) to listOf("BE News", "BE Arena"),
            OrganizeGesture.HideGroup(Theme("news").encode()) to listOf("BE News", "FR News"),
            OrganizeGesture.HideGroup(sport.encode()) to listOf("BE Arena"),
        )
        for ((gesture, names) in cases) {
            graph.write(gesture)
            val gone = names.map(byName::getValue).toSet()
            val left = graph.lists { it.channels.size == NAMES.size - gone.size }
            ChannelRanking.entries.forEach { ranking ->
                assertEquals("$gesture, $ranking", byName.values.toSet() - gone, left.of(ranking).groups.flatMap { it.channels }.toSet())
            }
            graph.write(OrganizeGesture.Undo(gesture))
            assertEquals("$gesture undone", whole, graph.lists { it.channels.size == NAMES.size }.told())
        }
    }

    /** The choice is stored, then the profile cannot be read: the screens stay on the former one, and what they ask for with them. */
    @Test
    fun aProfileThatCannotBeTakenLeavesTheGesturesToTheFormerOne() = runBlocking {
        val (graph, byName) = started()
        val former = graph.profile.value!!.id
        assertTrue(graph.createProfile("Second").await().isMade)
        val second = graph.profiles().first { it.size == 2 }.last().id
        app.failOnceTheProfileIsStored()
        assertEquals(false, graph.useProfile(second).await())
        app.beforeQuery = {}
        assertEquals(second, ProfileStore(graph.database.await(), app.clock).current().id)

        assertEquals(former, graph.profile.value!!.id)
        graph.write(OrganizeGesture.AddFavourite(byName.getValue("BE News")))
        val editor = graph.overlayEditor.await()
        assertEquals(listOf(setOf(byName.getValue("BE News")), emptySet()), listOf(former, second).map { editor.profile(it).favourites() })
    }

    /** The qualities of one channel are one line: a gesture on it is one on each of them, and showing it again shows them all. */
    @Test
    fun aGestureOnALineIsWrittenOnEachOfItsQualities() = runBlocking {
        app.answer("/list.m3u", "#EXTM3U\n" + QUALITIES.joinToString("") { name -> "#EXTINF:-1 group-title=\"All\",$name\nhttp://stream.invalid/${name.hashCode()}\n" })
        val graph = app.start().also { it.start() }
        val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
        val source = graph.sources.await().add("Fictive", entry.addresses.single(), entry.secrets)
        graph.importer.await().import(source)
        val lists = graph.lists { it.channels.size == 2 && it.channels.values.any { shown -> shown.variants.size == 3 } }
        val (line, its) = lists.channels.entries.single { it.value.variants.size == 3 }
        assertEquals(listOf("Hexa" to "FHD", "Hexa" to "HD", "Hexa" to "SD"), its.variants.map { it.name to it.quality })
        val qualities = its.variants.map { it.channel }.toSet()
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)

        graph.write(OrganizeGesture.HideChannel(line))
        assertEquals(qualities, profile.hidden())
        assertEquals(listOf(3), withTimeout(SourceTestApp.TIMEOUT_MS) { graph.organizer.hidden.first { it.isNotEmpty() } }.map { it.qualities })
        graph.write(OrganizeGesture.Show(line))
        assertEquals(emptySet<ListItem>(), profile.hidden())

        graph.write(OrganizeGesture.HideChannel(line))
        graph.write(OrganizeGesture.HideCountry("FR"))
        graph.write(OrganizeGesture.ShowAll(setOf(line, Country("FR"))))
        assertEquals("several at once as well", emptySet<ListItem>(), profile.hidden())

        graph.write(OrganizeGesture.AddFavourite(line))
        graph.write(OrganizeGesture.RemoveFavourite(line))
        assertEquals(emptySet<Channel>(), profile.favourites())

        // The line is known from the list in place: the one made while it was hidden has none.
        graph.lists { it.channels[line]?.variants?.size == 3 }
        graph.write(Given(OrganizeGesture.RenameChannel(line), "Mine"))
        val household = graph.overlayEditor.await().household
        assertEquals(qualities.map { "Mine" }, qualities.map { household.channel(it).name })

        val separated = its.variants[1].channel
        graph.write(OrganizeGesture.SetAlone(separated, isAlone = true))
        val apart = graph.lists { it.channels.size == 3 }
        assertEquals(2, apart.channels.getValue(line).variants.size)
        assertTrue(apart.channels.getValue(separated).isAlone)
    }

    /** The removal is what another device is to learn. */
    @Test
    fun undoingLeavesTheRowWithTheDateOfItsRemoval() = runBlocking {
        val (graph, _) = started()
        val record = OverlayRecord.Hidden(ProfileStore(graph.database.await(), graph.clock).current().id).encode()
        suspend fun standing() = graph.database.await().overlaySetQueries.selectAdditions(record).executeAsList()

        graph.write(OrganizeGesture.HideCountry("BE"))
        val addition = standing().single()
        graph.write(OrganizeGesture.Undo(OrganizeGesture.HideCountry("BE")))

        assertEquals(emptyList<Any>(), standing())
        val row = graph.database.await().overlaySetQueries.selectEntry(record, addition.element, addition.tag).executeAsOne()
        assertTrue("no date", row.removed_at != null)
    }

    /** From its group in one ranking, from one of its channels in the others. */
    @Test
    fun aCountryHiddenEitherWayIsTheSameItem() = runBlocking {
        val (graph, _) = started()
        suspend fun hidden(item: ListItem?) = withTimeout(SourceTestApp.TIMEOUT_MS) { graph.organizer.hidden.first { hidden -> hidden.map { it.item } == listOfNotNull(item) } }
        graph.write(OrganizeGesture.HideGroup(Country("BE").encode()))
        hidden(Country("BE"))
        graph.write(OrganizeGesture.Undo(OrganizeGesture.HideCountry("BE")))
        hidden(null)
        graph.write(OrganizeGesture.HideCountry("BE"))
        hidden(Country("BE"))
        Unit
    }

    /** The oldest change too: nothing has to be taken back in order. */
    @Test
    fun whatIsShownAgainComesBackInTheThreeRankings() = runBlocking {
        val (graph, byName) = started()
        val whole = graph.lists { true }.told()
        val news = byName.getValue("BE News")
        graph.write(OrganizeGesture.HideChannel(news))
        graph.write(OrganizeGesture.HideCountry("FR"))
        val hidden = withTimeout(SourceTestApp.TIMEOUT_MS) { graph.organizer.hidden.first { it.size == 2 } }
        assertEquals(listOf(HiddenItem(news, "BE News"), HiddenItem(Country("FR"))), hidden)

        graph.write(OrganizeGesture.Show(news))
        assertEquals(setOf("BE News", "BE Arena"), graph.lists { it.channels.size == 2 }.channels.values.map { it.name }.toSet())
        graph.write(OrganizeGesture.Show(Country("FR")))
        assertEquals(whole, graph.lists { it.channels.size == NAMES.size }.told())
        withTimeout(SourceTestApp.TIMEOUT_MS) { graph.organizer.hidden.first { it.isEmpty() } }
        Unit
    }

    private suspend fun AppGraph.written() = database.await().overlayFieldQueries.selectBetween("", "~").executeAsList().toSet()

    @Test
    fun aMoveWritesOnePositionAndTheListFollowsIt() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena) = listOf("BE News", "BE Arena").map(byName::getValue)
        val (be, fr) = listOf(Country("BE"), Country("FR")).map { it.encode() }
        graph.lists { true }
        val before = graph.written()

        graph.write(OrganizeGesture.MoveChannel(be, beArena, after = null, before = beNews))
        assertEquals(1, (graph.written() - before).size)
        val moved = graph.lists { it.of(ChannelRanking.COUNTRY).groups.first().channels.toList() == listOf(beArena, beNews) }
        assertEquals("each group has its own order", listOf("BE News", "FR News"), moved.of(ChannelRanking.THEME).groups.first().channels.map { moved.channels.getValue(it).name })

        val second = graph.written()
        graph.write(OrganizeGesture.MoveGroup(fr, after = null, before = be))
        assertEquals(1, (graph.written() - second).size)
        graph.lists { it.of(ChannelRanking.COUNTRY).groups.map { group -> group.key } == listOf(fr, be) }
        assertEquals(GestureEnd.Failed, graph.organizer.write(OrganizeGesture.MoveGroup(fr, after = Country("DE").encode(), before = null)).await())
    }

    @Test
    fun aGroupOfTheUserMovesAmongTheirs() = runBlocking {
        val (graph, _) = started()
        val profile = graph.overlayEditor.await().profile(ProfileStore(graph.database.await(), graph.clock).current().id)
        val (one, two) = listOf("V", "W").map { profile.createGroup("Group $it", it).group.encode() }
        graph.lists { lists -> lists.of(ChannelRanking.COUNTRY).groups.map { it.key }.take(2) == listOf(one, two) }
        graph.write(OrganizeGesture.MoveGroup(two, after = null, before = one))
        graph.lists { lists -> lists.of(ChannelRanking.COUNTRY).groups.map { it.key }.take(2) == listOf(two, one) }
        Unit
    }

    private fun ChannelLists.ofUser(ranking: ChannelRanking = ChannelRanking.COUNTRY): List<Pair<String?, List<String>>> = of(ranking).let { ranked ->
        ranked.groups.mapIndexedNotNull { at, group -> if (group.personal) ranked.name(at) to group.channels.map { channels.getValue(it).name } else null }
    }

    private suspend fun AppGraph.make(name: String, channel: Channel?): String =
        (organizer.write(Given(OrganizeGesture.NewGroup(channel), name)).await() as GestureEnd.GroupMade).group

    @Test
    fun aPersonalGroupComesAfterTheFavouritesInEveryRankingAndItsChannelsStayInTheirs() = runBlocking {
        val (graph, byName) = started()
        val news = byName.getValue("BE News")
        val arena = byName.getValue("FR Arena")
        graph.write(OrganizeGesture.AddFavourite(arena))
        val evening = graph.make("Evening", news)
        graph.make("Later", null)
        graph.write(OrganizeGesture.AddToGroup(evening, arena))
        val lists = graph.lists { it.ofUser().map { (name, _) -> name } == listOf("Evening", "Later") && it.ofUser().first().second.size == 2 }
        for (ranking in ChannelRanking.entries) {
            val groups = lists.of(ranking).groups
            assertEquals("$ranking", listOf(true, false, false), groups.take(3).map { it.favourites })
            assertEquals("$ranking", listOf(false, true, true), groups.take(3).map { it.personal })
            assertEquals("$ranking", listOf("Evening" to setOf("BE News", "FR Arena"), "Later" to emptySet()), lists.ofUser(ranking).map { (name, channels) -> name to channels.toSet() })
            assertEquals("$ranking", byName.values.toSet(), groups.filter { !it.favourites && !it.personal }.flatMap { it.channels }.toSet())
        }
        graph.write(OrganizeGesture.RemoveFromGroup(evening, news))
        graph.lists { it.ofUser().first() == "Evening" to listOf("FR Arena") }
        Unit
    }

    @Test
    fun aGroupIsRenamedDeletedAndTakenBackWithItsNameAndItsChannels() = runBlocking {
        val (graph, byName) = started()
        val evening = graph.make("Evening", byName.getValue("BE News"))
        graph.make("Later", null)
        graph.write(Given(OrganizeGesture.RenameGroup(evening), "Night"))
        val whole = listOf("Night" to listOf("BE News"), "Later" to emptyList())
        graph.lists { it.ofUser() == whole }

        val deletion = OrganizeGesture.DeleteGroup(evening)
        graph.write(deletion)
        graph.lists { it.ofUser() == listOf("Later" to emptyList<String>()) }
        assertEquals("renaming it would bring it back", GestureEnd.Failed, graph.organizer.write(Given(OrganizeGesture.RenameGroup(evening), "Dawn")).await())
        graph.write(OrganizeGesture.Undo(deletion))
        graph.lists { it.ofUser() == whole }
        Unit
    }

    /** Encrypted under the key of that session, it could not be read at the next one, nor could the one it had replaced. */
    @Test
    fun aLogoIsNotChangedWhileTheKeystoreFails() = runBlocking {
        val key = AesGcmCipher.sessionKey()
        val (first, byName) = started(key)
        val news = byName.getValue("BE News")
        val logo = OrganizeGesture.ChangeLogo(news)
        first.write(Given(logo, "https://logos.invalid/mine.png"))

        val failing = app.start(key = null).also { it.start() }
        failing.lists { news in it.channels }
        val end = failing.organizer.write(Given(logo, "https://logos.invalid/other.png")).await()
        failing.write(Given(OrganizeGesture.RenameChannel(news), "Mine"))

        val again = app.start(key).also { it.start() }
        again.lists { it.channels[news]?.name == "Mine" }
        assertEquals("https://logos.invalid/mine.png", again.logoUrl(news))
        assertEquals(GestureEnd.NotKept, end)
        again.write(Given(logo, "https://logos.invalid/other.png"))
    }

    @Test
    fun aNameAndALogoReplaceThoseOfTheProviderUntilTheOriginalOnesAreAskedFor() = runBlocking {
        val (graph, byName) = started()
        val news = byName.getValue("BE News")
        val household = graph.overlayEditor.await().household
        val rename = OrganizeGesture.RenameChannel(news)
        val logo = OrganizeGesture.ChangeLogo(news)
        val delivered = graph.logoUrl(news)
        suspend fun shown(name: String) {
            val lists = graph.lists { it.channels[news]?.name == name }
            ChannelRanking.entries.forEach { ranking -> assertTrue("$ranking", news in lists.of(ranking).groups.flatMap { it.channels }) }
        }

        graph.write(Given(rename, "Mine"))
        shown("Mine")
        graph.write(Given(logo, "https://logos.invalid/mine.png"))
        assertEquals("https://logos.invalid/mine.png", graph.logoUrl(news))
        assertEquals("the delivered name stays", "BE News", household.channel(news).deliveredName)
        assertEquals("Mine", graph.organizer.corrections(news)?.name)

        graph.write(Given(logo, "http://logos.invalid/BE%20News.png"))
        assertEquals("typed again, it is the original one", null, household.channel(news).logoUrl)
        graph.write(Given(logo, "https://logos.invalid/mine.png"))
        graph.write(Given(logo, null))
        assertEquals(delivered, graph.logoUrl(news))
        shown("Mine")
        graph.write(Given(rename, null))
        shown("BE News")
        graph.write(Given(rename, "Mine"))
        graph.write(Given(rename, "BE News"))
        assertEquals("typed again, it is the original one", null, household.channel(news).name)
        shown("BE News")
        val gone = OrganizeGesture.RenameChannel(Channel(news.sourceId, "gone"))
        assertEquals(GestureEnd.Failed, graph.organizer.write(Given(gone, "Mine")).await())
    }

    @Test
    fun aChannelAndAGroupGoWhereTheyArePutThenBackWhereTheyWereFound() = runBlocking {
        val (graph, byName) = started()
        val news = byName.getValue("BE News")
        val group = ProviderGroup(news.sourceId, "News")
        val household = graph.overlayEditor.await().household
        suspend fun shown(vararg places: Pair<String, CountryTheme>) = graph.lists { lists -> places.all { (name, place) -> lists.channels[byName.getValue(name)]?.place == place } }

        graph.write(OrganizeGesture.PlaceChannel(news, GroupCorrection.InCountry("DE")))
        shown("BE News" to CountryTheme("DE", "news"))
        graph.write(OrganizeGesture.PlaceGroup(group, GroupCorrection.WithTheme("music")))
        shown("BE News" to CountryTheme("DE", "music"), "FR News" to CountryTheme("FR", "music"), "FR Arena" to CountryTheme("FR", "sport"))
        assertEquals("BE News" to "News", household.channel(news).deliveredName to household.group(group).deliveredName)
        graph.write(OrganizeGesture.PlaceChannel(news, GroupCorrection.InCountry(null)))
        graph.write(OrganizeGesture.PlaceGroup(group, GroupCorrection.WithTheme(null)))
        shown("BE News" to CountryTheme("BE", "news"), "FR News" to CountryTheme("FR", "news"))

        assertEquals(GestureEnd.Failed, graph.organizer.write(OrganizeGesture.PlaceChannel(Channel(news.sourceId, "gone"), GroupCorrection.InCountry("DE"))).await())
        assertEquals(GestureEnd.Failed, graph.organizer.write(OrganizeGesture.PlaceGroup(ProviderGroup(news.sourceId, "gone"), GroupCorrection.InCountry("DE"))).await())
    }

    @Test
    fun aGroupOfTheProviderIsRenamedUntilItsNameIsAskedFor() = runBlocking {
        val (graph, byName) = started()
        val group = ProviderGroup(byName.getValue("BE News").sourceId, "News")
        val rename = OrganizeGesture.RenameGroup(group.encode())
        suspend fun shown(name: String) = graph.lists { lists -> lists.delivered.first { it.container == group }.name == name }

        graph.write(Given(rename, "Mine"))
        shown("Mine")
        graph.write(Given(rename, null))
        shown("News")
        graph.write(Given(rename, "Mine"))
        graph.write(Given(rename, "News"))
        assertEquals("typed again, it is the original one", null, graph.overlayEditor.await().household.group(group).name)
        shown("News")
        Unit
    }

    // What is ticked, at once.

    private fun ChannelLists.favourites(): List<Channel> = of(ChannelRanking.COUNTRY).groups.first { it.favourites }.channels.toList()

    private fun ChannelLists.shownIn(key: String): List<Channel> = of(ChannelRanking.COUNTRY).groups.first { it.key == key }.channels.toList()

    @Test
    fun whatIsTickedIsHiddenAtOnceAndComesBackWhole() = runBlocking {
        val (graph, byName) = started()
        val whole = graph.lists { true }.told()
        val (beNews, beArena, frArena) = listOf("BE News", "BE Arena", "FR Arena").map(byName::getValue)
        val hide = OrganizeGesture.HideAll(setOf(beNews), setOf(Country("FR").encode()))
        graph.write(hide)
        val left = graph.lists { it.channels.size == 1 }
        ChannelRanking.entries.forEach { ranking -> assertEquals("$ranking", setOf(beArena), left.of(ranking).groups.flatMap { it.channels }.toSet()) }
        graph.write(OrganizeGesture.Undo(hide))
        assertEquals(whole, graph.lists { it.channels.size == NAMES.size }.told())

        // What was hidden before stays so; a theme of a country and a group of the provider go with the rest.
        graph.write(OrganizeGesture.HideChannel(frArena))
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)
        val before = profile.hidden()
        val more = OrganizeGesture.HideAll(setOf(frArena), setOf(CountryTheme("BE", "sport").encode(), ProviderGroup(beNews.sourceId, "News").encode()))
        graph.write(more)
        graph.lists { it.channels.isEmpty() }
        graph.write(OrganizeGesture.Undo(more))
        assertEquals(before, profile.hidden())
        assertEquals(setOf("BE News", "BE Arena", "FR News"), graph.lists { it.channels.size == 3 }.channels.values.map { it.name }.toSet())
    }

    /** Only the last gesture on what was ticked is taken back, and once. */
    @Test
    fun aGestureOnTheTickedIsTakenBackOnlyByItsOwnUndo() = runBlocking {
        val (graph, byName) = started()
        val news = byName.getValue("BE News")
        val hide = OrganizeGesture.HideAll(setOf(news), emptySet())
        assertEquals("never written", GestureEnd.Failed, graph.organizer.write(OrganizeGesture.Undo(hide)).await())
        graph.write(hide)
        graph.write(OrganizeGesture.AddFavourites(listOf(byName.getValue("FR News"))))
        assertEquals("another one since", GestureEnd.Failed, graph.organizer.write(OrganizeGesture.Undo(hide)).await())
        graph.write(OrganizeGesture.Undo(OrganizeGesture.AddFavourites(listOf(byName.getValue("FR News")))))
        assertEquals("once", GestureEnd.Failed, graph.organizer.write(OrganizeGesture.Undo(OrganizeGesture.AddFavourites(listOf(byName.getValue("FR News"))))).await())
    }

    /** Alone or with others, what is added goes last: after a batch, before one, and when it was a favourite once. */
    @Test
    fun aFavouriteIsAlwaysAddedLast() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews, frArena) = listOf("BE News", "BE Arena", "FR News", "FR Arena").map(byName::getValue)
        graph.write(OrganizeGesture.AddFavourites(listOf(beArena, beNews)))
        graph.lists { it.favourites().size == 2 }

        graph.write(OrganizeGesture.AddFavourite(frNews))
        assertEquals("alone after a batch", listOf(beArena, beNews, frNews), graph.lists { it.favourites().size == 3 }.favourites())
        graph.write(OrganizeGesture.AddFavourites(listOf(frArena)))
        assertEquals("a batch after one alone", listOf(beArena, beNews, frNews, frArena), graph.lists { it.favourites().size == 4 }.favourites())

        graph.write(OrganizeGesture.RemoveFavourite(beArena))
        graph.lists { it.favourites().size == 3 }
        graph.write(OrganizeGesture.AddFavourite(beArena))
        assertEquals("taken out, then added again", listOf(beNews, frNews, frArena, beArena), graph.lists { it.favourites().size == 4 }.favourites())
        graph.write(OrganizeGesture.AddFavourite(beNews))
        graph.write(OrganizeGesture.HideChannel(frNews))
        assertEquals("one already there does not move", listOf(beNews, frArena, beArena), graph.lists { it.favourites().size == 3 }.favourites())
    }

    /** Those of an older version have no position, or the one the user gave them: nothing is written of them. */
    @Test
    fun aFavouriteAddedLeavesTheOrderOfTheOthers() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews, frArena) = listOf("BE News", "BE Arena", "FR News", "FR Arena").map(byName::getValue)
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)
        val delivered = graph.effectiveLists.await()
        listOf(frNews, beArena, beNews).forEach { profile.addFavourite(checkNotNull(delivered.delivered(it))) }
        val key = graph.lists { it.favourites() == listOf(frNews, beArena, beNews) }.of(ChannelRanking.COUNTRY).groups.first { it.favourites }.key
        graph.write(OrganizeGesture.MoveChannel(key, frNews, after = beNews, before = null))
        graph.lists { it.favourites() == listOf(beArena, beNews, frNews) }
        val given = profile.positions(OrderContainer.Favourites)

        graph.write(OrganizeGesture.AddFavourite(frArena))

        assertEquals(listOf(beArena, beNews, frNews, frArena), graph.lists { it.favourites().size == 4 }.favourites())
        assertEquals(given, profile.positions(OrderContainer.Favourites) - frArena)
    }

    /** Whatever the list on the screen shows of the favourites: one is hidden, or was added since it was made. */
    @Test
    fun aBatchOfFavouritesComesAfterThoseTheListDoesNotShow() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews, frArena) = listOf("BE News", "BE Arena", "FR News", "FR Arena").map(byName::getValue)
        listOf(beArena, frNews, beNews).forEach { graph.write(OrganizeGesture.AddFavourite(it)) }
        val hide = OrganizeGesture.HideAll(setOf(frNews, beNews), emptySet())
        graph.write(hide)
        graph.lists { it.favourites() == listOf(beArena) }

        graph.write(OrganizeGesture.AddFavourites(listOf(frArena)))
        graph.write(OrganizeGesture.ShowAll(setOf(frNews, beNews)))

        assertEquals(listOf(beArena, frNews, beNews, frArena), graph.lists { it.favourites().size == 4 }.favourites())
    }

    /** The first one to be given a position comes after those that have none. */
    @Test
    fun aFavouriteAddedComesAfterThoseWithoutAPosition() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews, frArena) = listOf("BE News", "BE Arena", "FR News", "FR Arena").map(byName::getValue)
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)
        val delivered = graph.effectiveLists.await()
        listOf(frArena, beNews, frNews).forEach { profile.addFavourite(checkNotNull(delivered.delivered(it))) }
        graph.lists { it.favourites() == listOf(frArena, beNews, frNews) }

        graph.write(OrganizeGesture.AddFavourite(beArena))

        assertEquals(listOf(frArena, beNews, frNews, beArena), graph.lists { it.favourites().size == 4 }.favourites())
        assertEquals(setOf(beArena), profile.positions(OrderContainer.Favourites).keys)
    }

    @Test
    fun favouritesAddedAtOnceComeAfterTheLastInTheirOrderAndLeaveAlone() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews) = listOf("BE News", "BE Arena", "FR News").map(byName::getValue)
        graph.write(OrganizeGesture.AddFavourite(frNews))
        graph.lists { it.favourites() == listOf(frNews) }
        val add = OrganizeGesture.AddFavourites(listOf(beArena, frNews, beNews))
        graph.write(add)
        graph.lists { it.favourites() == listOf(frNews, beArena, beNews) }
        graph.write(OrganizeGesture.Undo(add))
        graph.lists { it.favourites() == listOf(frNews) }
        Unit
    }

    /** Back where they were: at the place given them, or at the one of the order they were added in. */
    @Test
    fun favouritesRemovedAtOnceComeBackToTheirPlaces() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews) = listOf("BE News", "BE Arena", "FR News").map(byName::getValue)
        listOf(frNews, beArena, beNews).forEach { graph.write(OrganizeGesture.AddFavourite(it)) }
        graph.lists { it.favourites() == listOf(frNews, beArena, beNews) }
        val remove = OrganizeGesture.RemoveFavourites(setOf(frNews, beNews))
        graph.write(remove)
        graph.lists { it.favourites() == listOf(beArena) }
        graph.write(OrganizeGesture.Undo(remove))
        graph.lists { it.favourites() == listOf(frNews, beArena, beNews) }

        val key = graph.lists { true }.of(ChannelRanking.COUNTRY).groups.first { it.favourites }.key
        graph.write(OrganizeGesture.MoveChannel(key, beNews, after = null, before = frNews))
        graph.lists { it.favourites() == listOf(beNews, frNews, beArena) }
        val again = OrganizeGesture.RemoveFavourites(setOf(beNews, beArena))
        graph.write(again)
        graph.lists { it.favourites() == listOf(frNews) }
        graph.write(OrganizeGesture.Undo(again))
        graph.lists { it.favourites() == listOf(beNews, frNews, beArena) }
        Unit
    }

    @Test
    fun aPersonalGroupTakesTheTickedInOrIsMadeOfThem() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews, frArena) = NAMES.map(byName::getValue)
        val evening = graph.make("Evening", beNews)
        val add = OrganizeGesture.AddAllToGroup(evening, setOf(beNews, frNews, frArena))
        graph.write(add)
        graph.lists { it.ofUser() == listOf("Evening" to listOf("BE News", "FR News", "FR Arena")) }
        graph.write(OrganizeGesture.Undo(add))
        graph.lists { it.ofUser() == listOf("Evening" to listOf("BE News")) }

        val made = graph.organizer.write(Given(OrganizeGesture.NewGroupOf(setOf(beArena, frNews)), "Night")).await()
        assertTrue("$made", made is GestureEnd.GroupMade)
        graph.lists { lists -> lists.ofUser().map { (name, channels) -> name to channels.toSet() } == listOf("Evening" to setOf("BE News"), "Night" to setOf("BE Arena", "FR News")) }
        graph.write(OrganizeGesture.Undo(OrganizeGesture.NewGroupOf(setOf(beArena, frNews))))
        graph.lists { it.ofUser() == listOf("Evening" to listOf("BE News")) }
        Unit
    }

    /** As the favourites: after one the user moved, alone or with others, and when it was in the group once. */
    @Test
    fun aChannelIsAlwaysAddedLastToAPersonalGroup() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews, frArena) = NAMES.map(byName::getValue)
        val evening = graph.make("Evening", beNews)
        graph.write(OrganizeGesture.AddToGroup(evening, beArena))
        graph.write(OrganizeGesture.MoveChannel(evening, beNews, after = beArena, before = null))
        graph.lists { it.ofUser() == listOf("Evening" to listOf("BE Arena", "BE News")) }

        graph.write(OrganizeGesture.AddToGroup(evening, frNews))
        assertEquals("alone", listOf("BE Arena", "BE News", "FR News"), graph.lists { it.ofUser().single().second.size == 3 }.ofUser().single().second)
        graph.write(OrganizeGesture.RemoveFromGroup(evening, beNews))
        graph.lists { it.ofUser().single().second.size == 2 }
        graph.write(OrganizeGesture.AddToGroup(evening, beNews))
        assertEquals("taken out, then added again", listOf("BE Arena", "FR News", "BE News"), graph.lists { it.ofUser().single().second.size == 3 }.ofUser().single().second)

        graph.write(OrganizeGesture.RemoveFromGroup(evening, beArena))
        graph.lists { it.ofUser().single().second.size == 2 }
        val add = OrganizeGesture.AddAllToGroup(evening, setOf(frArena, beArena))
        graph.write(add)
        assertEquals("with another, as they are delivered", listOf("FR News", "BE News", "BE Arena", "FR Arena"), graph.lists { it.ofUser().single().second.size == 4 }.ofUser().single().second)
        graph.write(OrganizeGesture.Undo(add))
        graph.lists { it.ofUser() == listOf("Evening" to listOf("FR News", "BE News")) }
        Unit
    }

    /** Read in batches, and no more for the order they come in. */
    @Test
    fun manyChannelsAddedToAPersonalGroupAreNotReadOneByOne() = runBlocking {
        val names = List(MANY) { "Fictive k${'a' + it / 26 / 26}${'a' + it / 26 % 26}${'a' + it % 26}z" }
        app.answer("/list.m3u", "#EXTM3U\n" + names.joinToString("") { name -> "#EXTINF:-1 group-title=\"All\",$name\nhttp://stream.invalid/${name.substringAfter(' ')}\n" })
        val graph = app.start().also { it.start() }
        val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
        val source = graph.sources.await().add("Fictive", entry.addresses.single(), entry.secrets)
        graph.importer.await().import(source)
        val byName = graph.lists { it.channels.size == MANY }.channels.entries.associate { (channel, shown) -> shown.name to channel }
        val evening = graph.make("Evening", null)
        val oneByOne = AtomicInteger()
        app.beforeQuery = { sql -> if (ONE_CHANNEL in sql) oneByOne.incrementAndGet() }

        graph.write(OrganizeGesture.AddAllToGroup(evening, names.reversed().map(byName::getValue).toSet()))

        assertTrue("$oneByOne channels read alone", oneByOne.get() < 10)
        assertEquals("as they are delivered", names, graph.lists { it.ofUser().single().second.size == MANY }.ofUser().single().second)
    }

    @Test
    fun nothingIsAddedToAPersonalGroupDeletedMeanwhile() = runBlocking {
        val (graph, byName) = started()
        val evening = graph.make("Evening", null)
        graph.write(OrganizeGesture.DeleteGroup(evening))
        assertEquals(GestureEnd.Failed, graph.organizer.write(OrganizeGesture.AddToGroup(evening, byName.getValue("BE News"))).await())
    }

    /** Another quality may lead the line later: it is not to take the line back where that one was once. */
    @Test
    fun aLineAddedKeepsNoFormerPlaceOfItsQualities() = runBlocking {
        val (graph, byName) = qualities(QUALITIES)
        val line = graph.lists { true }.channels.entries.single { it.value.variants.size == 3 }.key
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)
        val evening = graph.make("Evening", null)
        val former = (byName.values - line).associateWith<ListItem, String> { "1" }
        for (container in listOf(OrderContainer.Favourites, OrderContainer.decode(evening) as PersonalGroup)) {
            profile.place(container, former)
            graph.write(if (container is PersonalGroup) OrganizeGesture.AddToGroup(evening, line) else OrganizeGesture.AddFavourite(line))
            val other = byName.values.single { it.key !in graph.lists { true }.channels.getValue(line).variants.map { variant -> variant.channel.key } }
            assertEquals("$container", setOf(line, other), profile.positions(container).keys)
        }
    }

    /** Those of an older version have no position, or the one the user gave them: nothing is written of them. */
    @Test
    fun aChannelAddedToAPersonalGroupLeavesTheOrderOfTheOthers() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews, frArena) = NAMES.map(byName::getValue)
        val evening = graph.make("Evening", null)
        val group = OrderContainer.decode(evening) as PersonalGroup
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)
        val delivered = graph.effectiveLists.await()
        listOf(frNews, beArena).forEach { profile.addMembers(group, listOf(checkNotNull(delivered.delivered(it)))) }
        graph.lists { it.ofUser() == listOf("Evening" to listOf("FR News", "BE Arena")) }

        graph.write(OrganizeGesture.AddToGroup(evening, beNews))
        assertEquals("none had a position", listOf("FR News", "BE Arena", "BE News"), graph.lists { it.ofUser().single().second.size == 3 }.ofUser().single().second)
        graph.write(OrganizeGesture.MoveChannel(evening, frNews, after = beNews, before = null))
        graph.lists { it.ofUser() == listOf("Evening" to listOf("BE Arena", "BE News", "FR News")) }
        val given = profile.positions(group)
        graph.write(OrganizeGesture.AddToGroup(evening, frArena))
        assertEquals("one was moved", listOf("BE Arena", "BE News", "FR News", "FR Arena"), graph.lists { it.ofUser().single().second.size == 4 }.ofUser().single().second)
        assertEquals(given, profile.positions(group) - frArena)
    }

    private suspend fun AppGraph.mine() = overlayEditor.await().profile(ProfileStore(database.await(), clock).current().id)

    /** The undoing is offered on a list that another device may change: what it does is written past the gestures of this one. */
    @Test
    fun aGroupMadeOfTheTickedStaysWithWhatWasAddedToItElsewhere() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews) = NAMES.map(byName::getValue)
        val of = OrganizeGesture.NewGroupOf(setOf(beArena, frNews))
        val made = graph.organizer.write(Given(of, "Night")).await() as GestureEnd.GroupMade
        val group = OrderContainer.decode(made.group) as PersonalGroup
        graph.mine().addMembers(group, listOf(Delivered(beNews, "BE News")))

        assertEquals(GestureEnd.GroupKept, graph.organizer.write(OrganizeGesture.Undo(of)).await())
        graph.lists { it.ofUser() == listOf("Night" to listOf("BE News")) }
        assertEquals("once", GestureEnd.Failed, graph.organizer.write(OrganizeGesture.Undo(of)).await())
    }

    @Test
    fun aGroupMadeOfTheTickedAndRenamedOrDeletedElsewhereStaysSo() = runBlocking {
        val (graph, byName) = started()
        val of = OrganizeGesture.NewGroupOf(setOf(byName.getValue("BE Arena")))
        val renamed = graph.organizer.write(Given(of, "Night")).await() as GestureEnd.GroupMade
        graph.mine().renameGroup(OrderContainer.decode(renamed.group) as PersonalGroup, "Dawn")
        assertEquals(GestureEnd.GroupRenamed, graph.organizer.write(OrganizeGesture.Undo(of)).await())
        graph.lists { it.ofUser() == listOf("Dawn" to listOf("BE Arena")) }

        val deleted = graph.organizer.write(Given(of, "Noon")).await() as GestureEnd.GroupMade
        graph.mine().deleteGroup(OrderContainer.decode(deleted.group) as PersonalGroup)
        graph.write(OrganizeGesture.Undo(of))
        graph.lists { it.ofUser() == listOf("Dawn" to listOf("BE Arena")) }
        Unit
    }

    /** The list no longer offers it by then: the writer is not to do it either. */
    @Test
    fun aChannelAddedToAGroupLeavesNoGestureToTakeBack() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena) = NAMES.map(byName::getValue)
        val of = OrganizeGesture.NewGroupOf(setOf(beArena))
        val made = graph.organizer.write(Given(of, "Night")).await() as GestureEnd.GroupMade
        graph.write(OrganizeGesture.AddToGroup(made.group, beNews))
        assertEquals(GestureEnd.Failed, graph.organizer.write(OrganizeGesture.Undo(of)).await())
        graph.lists { lists -> lists.ofUser().map { (name, channels) -> name to channels.toSet() } == listOf("Night" to setOf("BE News", "BE Arena")) }
        Unit
    }

    @Test
    fun channelsLeaveAPersonalGroupAtOnceAndComeBackToTheirPlaces() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews, frArena) = NAMES.map(byName::getValue)
        val evening = graph.make("Evening", beNews)
        listOf(beArena, frNews, frArena).forEach { graph.write(OrganizeGesture.AddToGroup(evening, it)) }
        graph.write(OrganizeGesture.MoveChannel(evening, frArena, after = beNews, before = beArena))
        val order = listOf("BE News", "FR Arena", "BE Arena", "FR News")
        graph.lists { it.ofUser() == listOf("Evening" to order) }
        val remove = OrganizeGesture.RemoveAllFromGroup(evening, setOf(frArena, frNews))
        graph.write(remove)
        graph.lists { it.ofUser() == listOf("Evening" to listOf("BE News", "BE Arena")) }
        graph.write(OrganizeGesture.Undo(remove))
        graph.lists { it.ofUser() == listOf("Evening" to order) }
        Unit
    }

    /** Scattered, they come together between two in their order; taken back, those never placed go back to the order by default. */
    @Test
    fun channelsMovedTogetherGoBackToTheirOrder() = runBlocking {
        val (graph, byName) = started()
        val (beNews, beArena, frNews, frArena) = NAMES.map(byName::getValue)
        val evening = graph.make("Evening", beNews)
        listOf(beArena, frNews, frArena).forEach { graph.write(OrganizeGesture.AddToGroup(evening, it)) }
        val order = listOf("BE News", "BE Arena", "FR News", "FR Arena")
        graph.lists { it.ofUser() == listOf("Evening" to order) }
        val move = OrganizeGesture.MoveChannels(evening, listOf(beNews, frNews), after = frArena, before = null)
        graph.write(move)
        graph.lists { it.ofUser() == listOf("Evening" to listOf("BE Arena", "FR Arena", "BE News", "FR News")) }
        graph.write(OrganizeGesture.Undo(move))
        graph.lists { it.ofUser() == listOf("Evening" to order) }

        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)
        val be = Country("BE").encode()
        val country = OrganizeGesture.MoveChannels(be, listOf(beArena), after = null, before = beNews)
        graph.write(country)
        graph.lists { it.shownIn(be) == listOf(beArena, beNews) }
        graph.write(OrganizeGesture.Undo(country))
        graph.lists { it.shownIn(be) == listOf(beNews, beArena) }
        assertEquals("no position given any more", emptyMap<ListItem, Any>(), profile.positions(Country("BE")))
    }

    @Test
    fun groupsMovedTogetherGoBackToTheirOrder() = runBlocking {
        val (graph, _) = started()
        val (be, fr) = listOf(Country("BE"), Country("FR")).map { it.encode() }
        fun ChannelLists.countries() = of(ChannelRanking.COUNTRY).groups.filter { !it.favourites && !it.personal }.map { it.key }
        val countries = OrganizeGesture.MoveGroups(listOf(fr), after = null, before = be)
        graph.write(countries)
        graph.lists { it.countries() == listOf(fr, be) }
        graph.write(OrganizeGesture.Undo(countries))
        graph.lists { it.countries() == listOf(be, fr) }

        val (one, two, three) = listOf("One", "Two", "Three").map { graph.make(it, null) }
        graph.lists { it.ofUser().map { (name, _) -> name } == listOf("One", "Two", "Three") }
        val personal = OrganizeGesture.MoveGroups(listOf(one, three), after = two, before = null)
        graph.write(personal)
        graph.lists { it.ofUser().map { (name, _) -> name } == listOf("Two", "One", "Three") }
        graph.write(OrganizeGesture.Undo(personal))
        graph.lists { it.ofUser().map { (name, _) -> name } == listOf("One", "Two", "Three") }
        Unit
    }

    /** A line ticked is all its qualities. */
    @Test
    fun aLineTickedIsAllItsQualities() = runBlocking {
        app.answer("/list.m3u", "#EXTM3U\n" + QUALITIES.joinToString("") { name -> "#EXTINF:-1 group-title=\"All\",$name\nhttp://stream.invalid/${name.hashCode()}\n" })
        val graph = app.start().also { it.start() }
        val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
        val source = graph.sources.await().add("Fictive", entry.addresses.single(), entry.secrets)
        graph.importer.await().import(source)
        val lists = graph.lists { it.channels.size == 2 && it.channels.values.any { shown -> shown.variants.size == 3 } }
        val (line, its) = lists.channels.entries.single { it.value.variants.size == 3 }
        val qualities = its.variants.map { it.channel }.toSet()
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)

        // A line enters by the channel that leads it, as a gesture on it alone, and leaves with all its qualities.
        graph.write(OrganizeGesture.AddFavourites(listOf(line)))
        assertEquals(setOf(line), profile.favourites())
        graph.write(OrganizeGesture.RemoveFavourites(setOf(line)))
        assertEquals(emptySet<Channel>(), profile.favourites())

        val other = (qualities - line).first()
        val evening = graph.make("Evening", null)
        val group = OrderContainer.decode(evening) as PersonalGroup
        profile.addMembers(group, listOf(checkNotNull(graph.effectiveLists.await().delivered(other))))
        graph.write(OrganizeGesture.AddAllToGroup(evening, setOf(line)))
        assertEquals("already in it by another quality", setOf(other), profile.members(group))
        graph.write(OrganizeGesture.RemoveAllFromGroup(evening, setOf(line)))
        assertEquals(emptySet<Channel>(), profile.members(group))
        val made = graph.organizer.write(Given(OrganizeGesture.NewGroupOf(setOf(line)), "Night")).await() as GestureEnd.GroupMade
        assertEquals(setOf(line), profile.members(OrderContainer.decode(made.group) as PersonalGroup))

        graph.write(OrganizeGesture.HideAll(setOf(line), emptySet()))
        assertEquals(qualities, profile.hidden())
        graph.write(OrganizeGesture.Undo(OrganizeGesture.HideAll(setOf(line), emptySet())))
        assertEquals(emptySet<ListItem>(), profile.hidden())
    }

    /** A list of [names] in one group, once its two lines show. */
    private suspend fun qualities(names: List<String>): Pair<AppGraph, Map<String, Channel>> {
        app.answer("/list.m3u", "#EXTM3U\n" + names.joinToString("") { name -> "#EXTINF:-1 group-title=\"All\",$name\nhttp://stream.invalid/${name.hashCode()}\n" })
        val graph = app.start().also { it.start() }
        val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
        val source = graph.sources.await().add("Fictive", entry.addresses.single(), entry.secrets)
        graph.importer.await().import(source)
        graph.lists { it.channels.size == 2 && it.channels.values.any { shown -> shown.variants.size == names.size - 1 } }
        val lists = graph.effectiveLists.await()
        return graph to lists.delivered(lists.origins(graph.profile.value!!.id).keys).entries.associate { (channel, its) -> its.name to channel }
    }

    /** What was hidden before the gesture stays so, were it the best quality of the line; what the gesture hid all comes back. */
    @Test
    fun aHiddenLineIsTakenBackByItsUndoAndNoMoreThanIt() = runBlocking {
        val (graph, byName) = qualities(QUALITIES)
        val (best, line) = listOf("|FR| Hexa FHD", "|FR| Hexa HD").map(byName::getValue)
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)
        profile.hide(checkNotNull(graph.effectiveLists.await().delivered(best)))
        graph.lists { it.channels[line]?.variants?.size == 2 }

        graph.write(OrganizeGesture.HideChannel(line))
        assertEquals(3, profile.hidden().size)
        graph.write(OrganizeGesture.Undo(OrganizeGesture.HideChannel(line)))

        assertEquals(setOf<ListItem>(best), profile.hidden())
    }

    /** The light level leads a line by another quality than the best one. */
    @Test
    fun aHiddenLineIsTakenBackWholeAtTheLightLevel() = runBlocking {
        val (graph, byName) = qualities(listOf("|FR| Hexa 4K", "|FR| Hexa HD", "|FR| Arena"))
        graph.effectiveLists.await().usePlayOrder(RenderLevel.LIGHT)
        val line = byName.getValue("|FR| Hexa HD")
        graph.lists { it.channels[line]?.variants?.size == 2 }
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)

        graph.write(OrganizeGesture.HideChannel(line))
        assertEquals(2, profile.hidden().size)
        graph.write(OrganizeGesture.Undo(OrganizeGesture.HideChannel(line)))

        assertEquals(emptySet<ListItem>(), profile.hidden())
    }

    /** A device that shows the lighter quality first has the line where it was moved to, not where that quality once was. */
    @Test
    fun aLineMovedIsAtTheSamePlaceAtTheLightLevel() = runBlocking {
        val (graph, byName) = qualities(listOf("|FR| Hexa 4K", "|FR| Hexa HD", "|FR| Arena"))
        val (best, light, other) = listOf("|FR| Hexa 4K", "|FR| Hexa HD", "|FR| Arena").map(byName::getValue)
        val profile = graph.overlayEditor.await().profile(graph.profile.value!!.id)
        val container = Country("FR")
        profile.place(container, mapOf<ListItem, String>(light to "zz", other to "z"))
        graph.lists { it.shownIn(container.encode()) == listOf(other, best) }

        val move = OrganizeGesture.MoveChannels(container.encode(), listOf(best), after = null, before = other)
        graph.write(move)
        graph.lists { it.shownIn(container.encode()) == listOf(best, other) }
        graph.effectiveLists.await().usePlayOrder(RenderLevel.LIGHT)
        graph.lists { it.shownIn(container.encode()) == listOf(light, other) }

        graph.write(OrganizeGesture.Undo(move))
        graph.lists { it.shownIn(container.encode()) == listOf(other, light) }
        assertEquals(setOf<ListItem>(light, other), profile.positions(container).keys)

        // The other way round, by the gesture on one alone.
        profile.place(container, best, "zzz")
        graph.write(OrganizeGesture.MoveChannel(container.encode(), light, after = null, before = other))
        graph.lists { it.shownIn(container.encode()) == listOf(light, other) }
        graph.effectiveLists.await().usePlayOrder(RenderLevel.STANDARD)
        graph.lists { it.shownIn(container.encode()) == listOf(best, other) }
        assertEquals(setOf<ListItem>(light, other), profile.positions(container).keys)
    }

    private companion object {
        const val MANY = 2_000
        const val ONE_CHANNEL = "FROM channel WHERE source_id = ? AND key = ?"
        val NAMES = listOf("BE News", "BE Arena", "FR News", "FR Arena")
        val QUALITIES = listOf("|FR| Hexa HD", "|FR| Hexa FHD", "|FR| Arena", "|FR| Hexa SD")
        val PLACES = setOf("BE", "FR").flatMap { country -> listOf("news", "sport").map { CountryTheme(country, it).encode() } }.toSet()
    }
}
