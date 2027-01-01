package io.github.zimbrel.qorvel.tv.sources

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.profile.ChildAnswer
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.over
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The app with a list for each of two sources: one is shown, and all that is said of a list is said of that one. Fictive channels only. */
@RunWith(RobolectricTestRunner::class)
class ShownSourceAppTest {

    @get:Rule
    val app = SourceTestApp()

    private lateinit var first: String
    private lateinit var second: String

    private suspend fun started(): AppGraph {
        val graph = app.start(isListPerSource = true).also { it.start() }
        first = graph.added("First", "BE News", "BE Arena")
        second = graph.added("Second", "FR News", "FR Arena")
        graph.lists { it.others.isNotEmpty() }
        return graph
    }

    private suspend fun AppGraph.added(name: String, vararg channels: String): String {
        app.answer("/$name.m3u", "#EXTM3U\n" + channels.joinToString("") { "#EXTINF:-1 tvg-country=\"${it.take(2)}\" group-title=\"${it.drop(3)}\",$it\nhttp://stream.invalid/${it.replace(' ', '-')}\n" })
        val entry = SourceEntry.M3u(app.address("/$name.m3u")).resolve()
        return sources.await().add(name, entry.addresses.single(), entry.secrets).also { importer.await().import(it) }
    }

    private suspend fun AppGraph.lists(wanted: (ChannelLists) -> Boolean): ChannelLists =
        withTimeout(SourceTestApp.TIMEOUT_MS) { channelLists().filterNotNull().first { its -> its.ofEverySource.all { it.isCurrent && it.channels.isNotEmpty() } && wanted(its) } }

    private suspend fun AppGraph.show(source: String) = assertEquals(SettingEnd.DONE, chooseSource(source).await())

    private suspend fun AppGraph.write(gesture: OrganizeGesture<Channel>) = assertEquals("$gesture", GestureEnd.Done, organizer.write(gesture.over(shownSource().first()!!.sourceId)).await())

    private fun ChannelLists.names() = of(ChannelRanking.COUNTRY).groups.flatMap { it.channels }.map { channels.getValue(it).name }.toSet()

    /** The names shown, then those of the other source. */
    private fun ChannelLists.told() = names() to others.values.single().names()

    @Test
    fun theListOfTheSourceChosenShowsAndThatOfTheOtherOneStaysAtHand() = runBlocking {
        val graph = started()
        val before = graph.lists { it.others.isNotEmpty() }
        assertEquals(first to (BE to FR), before.sourceId to before.told())
        graph.show(second)
        val after = graph.lists { it.sourceId == second && it.others.isNotEmpty() }
        assertEquals(FR to BE, after.told())
        assertEquals(setOf(first), after.others.keys)
        assertEquals("what is found among them is of the one shown", emptyList<Any>(), after.search.run { after.channels.keys.filter { it.sourceId != second } })
        assertEquals(SettingEnd.FAILED, graph.chooseSource("nowhere").await())
    }

    @Test
    fun aGestureIsWrittenInTheListOfTheSourceShownThen() = runBlocking {
        val graph = started()
        val news = OrganizeGesture.HideGroup(Theme("news").encode())
        // The first one of all: what writes for a source is kept from then on.
        graph.write(OrganizeGesture.AddFavourite(graph.lists { true }.channels.entries.single { it.value.name == "BE Arena" }.key))
        graph.show(second)
        graph.write(news)
        assertEquals(setOf("FR Arena") to BE, graph.lists { it.sourceId == second && it.names() != FR && it.others.isNotEmpty() }.told())

        graph.show(first)
        assertEquals(GestureEnd.Done, graph.organizer.write(OrganizeGesture.Undo(news).over(second)).await())
        assertEquals("taken back where it was done", BE to FR, graph.lists { it.sourceId == first && it.others[second]?.names() == FR }.told())
    }

    @Test
    fun eachSourceHasItsOwnRankingAndGroups() = runBlocking<Unit> {
        val graph = started()
        graph.chooseRanking(ChannelRanking.THEME, first).join()
        graph.groups.chooseMode(GroupMode.GLOBAL, first)
        graph.rankingKept()
        graph.show(second)
        graph.chooseRanking(ChannelRanking.COUNTRY_THEME, second).join()
        assertEquals(ChannelRanking.COUNTRY_THEME to GroupMode.COUNTRY, graph.ranking() to graph.groups.mode())
        graph.show(first)
        assertEquals(ChannelRanking.THEME to GroupMode.GLOBAL, graph.rankingKept() to graph.groups.mode())
    }

    /** A menu, a name or a PIN asked for over the list of a source is answered after another one shows: that one is not to have it. */
    @Test
    fun whatWasAskedForOverTheListOfASourceIsNotWrittenInThatOfTheNextOne() = runBlocking {
        val graph = started()
        graph.show(second)
        val before = graph.rankingKept() to graph.groups.mode()
        graph.show(first)
        val news = OrganizeGesture.HideGroup(Theme("news").encode())
        val choice = graph.chooseSource(second)
        // Held by the choice that is under way.
        val late = graph.organizer.write(news.over(first))
        val ranking = graph.chooseRanking(ChannelRanking.THEME, first)
        graph.groups.chooseMode(GroupMode.GLOBAL, first)
        assertEquals(SettingEnd.DONE, choice.await())
        ranking.join()
        assertEquals(GestureEnd.Failed, late.await())
        assertEquals("nor without a word of where", GestureEnd.Failed, graph.organizer.write(news).await())
        graph.chooseRanking(ChannelRanking.THEME).join()
        assertEquals(before, graph.rankingKept() to graph.groups.mode())
        assertEquals(FR to BE, graph.lists { it.sourceId == second && it.others.isNotEmpty() }.told())
    }

    @Test
    fun theSourceShownIsThatOfTheProfileInUseForThoseWhoFollowItAlready() = runBlocking {
        val graph = started()
        assertTrue(graph.createProfile("Second").await().isMade)
        val other = graph.profiles().first { it.size == 2 }.last().id
        graph.show(second)
        val seen = MutableStateFlow<String?>(null)
        val following = launch { graph.shownSource().collect { seen.value = it?.sourceId } }
        withTimeout(SourceTestApp.TIMEOUT_MS) {
            seen.first { it == second }
            assertTrue(graph.useProfile(other).await())
            seen.first { it == first }
        }
        following.cancelAndJoin()
    }

    @Test
    fun theChoiceOfAProfileIsItsOwnStaysForTheNextLaunchAndGoesWithIt() = runBlocking {
        val graph = started()
        val former = graph.profile.value!!.id
        assertTrue(graph.createProfile("Second").await().isMade)
        val other = graph.profiles().first { it.size == 2 }.last().id
        graph.show(second)
        assertTrue(graph.useProfile(other).await())
        assertEquals(first, graph.shownSource().first()?.sourceId)
        graph.show(second)
        assertTrue(graph.useProfile(former).await())
        graph.show(first)
        assertTrue(graph.useProfile(other).await())

        val next = app.start(isListPerSource = true).also { it.start() }
        assertEquals(second, next.shownSource().first()?.sourceId)
        assertTrue(next.useProfile(former).await())
        assertTrue(next.deleteProfile(other).await())
        val settings = DeviceSettingStore(next.database.await(), app.clock)
        withTimeout(SourceTestApp.TIMEOUT_MS) { while (settings.get("source_shown:$other") != null) delay(10) }
        assertEquals(first, settings.get("source_shown:$former"))
    }

    @Test
    fun aSourceRefusedToAChildIsInNothingThatItIsGiven() = runBlocking {
        val graph = started()
        val pin = Pin.of("2468")!!
        assertTrue(graph.createProfile("Lea", pin).await().isMade)
        val child = graph.profiles().first { it.size == 2 }.last().id
        graph.show(second)
        assertTrue(graph.useProfile(child).await())
        graph.show(second)
        assertEquals(setOf(first), graph.lists { it.sourceId == second && it.others.isNotEmpty() }.others.keys)
        // The chosen one is refused, and the app goes to the other one without a word.
        assertEquals(ChildAnswer.DONE, graph.answer(child, second, pin, isAllowed = false))
        val left = graph.lists { it.sourceId == first }
        assertEquals(emptyMap<String, ChannelLists>(), left.others)
        // Were it only late, it would be one that may show.
        assertFalse("it is refused, not awaited", left.mayShow(second))
        assertEquals(listOf(first) to null, graph.shownSource().first()!!.let { it.choices to it.deleted })
        assertEquals(SettingEnd.FAILED, graph.chooseSource(second).await())

        assertEquals(ChildAnswer.DONE, graph.answer(child, first, pin, isAllowed = false))
        withTimeout(SourceTestApp.TIMEOUT_MS) { graph.channelLists().first { it == null } }
        assertNull(graph.shownSource().first()!!.sourceId)
        assertEquals("nothing is left to write in", GestureEnd.Failed, graph.organizer.write(OrganizeGesture.HideGroup(Theme("news").encode())).await())
        listOf(null, first).forEach { from ->
            graph.chooseRanking(ChannelRanking.THEME, from).join()
            graph.groups.chooseMode(GroupMode.GLOBAL, from)
        }
        graph.rankingKept()
        // Where there is one list of them all, which nobody organised.
        val next = app.start(isListPerSource = false).also { it.start() }
        assertEquals(child, next.profile.first { it != null }!!.id)
        assertEquals(ChannelRanking.COUNTRY to GroupMode.COUNTRY, next.ranking() to next.groups.mode())
    }

    private suspend fun AppGraph.answer(child: String, source: String, pin: Pin, isAllowed: Boolean) = childSources.await().answer(child, source, isAllowed, (pin(child).attempt(pin) as PinAttempt.Right).pass)

    private companion object {
        val BE = setOf("BE News", "BE Arena")
        val FR = setOf("FR News", "FR Arena")
    }
}
