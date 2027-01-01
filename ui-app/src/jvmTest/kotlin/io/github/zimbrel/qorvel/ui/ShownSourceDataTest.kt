package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.profile.ChildAnswer
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.refresh.GuideImportResult
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.over
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.ui.live.ChannelListScreen
import io.github.zimbrel.qorvel.ui.live.ChannelListSource
import io.github.zimbrel.qorvel.ui.live.RECENT
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** The phone and the PC with a list for each of two sources: one is shown, and what is said of a list is said of that one. Fictive channels only. */
class ShownSourceDataTest {
    private val support = TestAppData(isListPerSource = true)
    private val data get() = support.data
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(when (request.url.encodedPath) { "/first.m3u" -> listing(BE); "/second.m3u" -> listing(FR); "/third.m3u" -> listing(NL); else -> GUIDE }).build()
        }
        start()
    }
    private lateinit var first: String
    private lateinit var second: String

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend () -> Unit) = runBlocking {
        withTimeout(60_000) {
            val (its, other) = listOf("first", "second").map { name ->
                data.sources.await().add(name, null, SourceSecrets.M3u(server.url("/$name.m3u").toString())).also { data.importer.await().import(it) }
            }
            first = its
            second = other
            shows(BE)
            body()
        }
    }

    private fun EffectiveList.names() = groups.flatMap { it.channels }.map { channels.getValue(it).name }.toSet()

    /** Waits for the list shown to be of [names], in the groups as in the list. */
    private suspend fun shows(names: Set<String>): EffectiveList {
        data.liveGroups().first { groups -> groups?.flatMap { it.channels }?.map { it.name }?.toSet() == names }
        return data.effectiveList(ListGrouping.PROVIDER).first { it != null && it.isCurrent && it.names() == names }!!
    }

    private suspend fun show(source: String) = assertEquals(SettingEnd.DONE, data.chooseSource(source).await())

    private suspend fun write(gesture: OrganizeGesture<Channel>) = assertEquals(GestureEnd.Done, data.organize(gesture.over(data.shownSource().first()!!.sourceId)).await(), "$gesture")

    @Test
    fun theListOfTheSourceChosenShowsToThoseWhoFollowItAlready() = test {
        coroutineScope {
            val following = launch { data.effectiveList(ListGrouping.COUNTRY).first { it?.names() == FR } }
            show(second)
            following.join()
        }
        shows(FR)
        assertEquals(SettingEnd.FAILED, data.chooseSource("nowhere").await())
        show(first)
        shows(BE)
    }

    @Test
    fun aGestureIsWrittenInTheListOfTheSourceShownThen() = test {
        val news = OrganizeGesture.HideGroup(Theme("news").encode())
        // The first one of all: what writes for a source is kept from then on.
        write(OrganizeGesture.AddFavourite(shows(BE).channels.entries.first().key))
        show(second)
        shows(FR)
        write(news)
        shows(setOf("FR Arena"))
        show(first)
        shows(BE)
        // "Undo" still says where it was done.
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.Undo(news).over(second)).await())
        show(second)
        shows(FR)
    }

    @Test
    fun eachSourceHasItsOwnModeOfTheGroups() = test {
        assertEquals(SettingEnd.DONE, data.chooseGroupMode(GroupMode.GLOBAL, first).await())
        show(second)
        assertEquals(GroupMode.COUNTRY, data.groupMode())
        show(first)
        assertEquals(GroupMode.GLOBAL, data.groupMode())
    }

    /** A menu, a name or a PIN asked for over the list of a source is answered after another one shows: that one is not to have it. */
    @Test
    fun whatWasAskedForOverTheListOfASourceIsNotWrittenInThatOfTheNextOne() = test {
        val news = OrganizeGesture.HideGroup(Theme("news").encode())
        val choice = data.chooseSource(second)
        // Held by the choice that is under way.
        val late = data.organize(news.over(first))
        val mode = data.chooseGroupMode(GroupMode.GLOBAL, first)
        assertEquals(SettingEnd.DONE, choice.await())
        assertEquals(GestureEnd.Failed to SettingEnd.FAILED, late.await() to mode.await())
        assertEquals(GestureEnd.Failed, data.organize(news).await(), "nor without a word of where")
        assertEquals(SettingEnd.FAILED, data.chooseGroupMode(GroupMode.GLOBAL).await())
        assertEquals(GroupMode.COUNTRY, data.groupMode())
        shows(FR)
    }

    /** What plays goes on as another source is shown, and is still held to what its own list says. */
    @Test
    fun aChannelOfTheOtherSourceIsStillKnown() = test {
        val arena = shows(BE).channels.entries.single { it.value.name == "BE Arena" }.key
        // It has none of their channels: they all wait for one.
        val guide = data.guides.await().add(server.url("/guide.xml").toString())
        listOf(first, second).forEach { data.guides.await().link(it, guide, GuideOrigin.MANUAL) }
        assertEquals(1, (data.guideImporter.await().import(guide) as GuideImportResult.Imported).channels)
        show(second)
        shows(FR)
        assertEquals(false, data.rated(arena, start = null).first().isOnAdultChannel)
        assertEquals(setOf("BE News", "BE Arena"), data.channelNames(first).values.map { it.first }.toSet())
        assertEquals(setOf(first, second), data.guideGaps().first { it.unmatched.size == 4 }.unmatched.map { it.sourceId }.toSet())
    }

    @Test
    fun theChannelsWatchedLastAreThoseOfTheSourceShown() = test {
        val arena = shows(BE).channels.entries.single { it.value.name == "BE Arena" }.key
        data.watched(data.profileId(), arena, 10.seconds).join()
        data.readRecentAgain()
        data.listWithRecent(ListGrouping.PROVIDER).first { list -> list?.groups?.any { it.key == RECENT } == true }
        show(second)
        assertEquals(FR, data.listWithRecent(ListGrouping.PROVIDER).first { it?.names() == FR || it?.channels?.keys?.any { channel -> channel.sourceId == second } == true }!!.names())
    }

    @Test
    fun aSourceRefusedToAChildIsInNothingThatItIsGiven() = test {
        assertTrue(data.viewers.source.create("Child", PIN, null).await().isMade)
        val child = data.viewers.all.first().single { it.isChild }.id
        assertTrue(data.viewers.use(child).await())
        show(second)
        shows(FR)
        refuse(child, second)
        shows(BE)
        assertEquals(listOf(first) to null, data.shownSource().first()!!.let { it.choices to it.deleted })
        assertEquals(SettingEnd.FAILED, data.chooseSource(second).await())
        assertEquals(emptyMap(), data.channelNames(second))

        coroutineScope {
            var last: EffectiveList? = null
            val following = launch { data.effectiveList(ListGrouping.PROVIDER).collect { last = it } }
            while (last == null) delay(10)
            refuse(child, first)
            while (last != null) delay(10)
            following.cancelAndJoin()
        }
        assertNull(data.shownSource().first()!!.sourceId)
        assertEquals(GestureEnd.Failed, data.organize(OrganizeGesture.HideGroup(Theme("news").encode())).await(), "nothing is left to write in")
        listOf(null, first).forEach { assertEquals(SettingEnd.FAILED, data.chooseGroupMode(GroupMode.GLOBAL, it).await()) }
    }

    private suspend fun everywhere(wanted: (EffectiveList) -> Boolean): EffectiveList = data.listOfAll(ListGrouping.PROVIDER).first { it != null && wanted(it) }!!

    /** How many lists were read whole since. */
    private fun countReads() = AtomicInteger().also { reads -> support.refuses = { sql -> false.also { if (READS_A_LIST.all { it in sql }) reads.incrementAndGet() } } }

    /** Run as its screens do. */
    private suspend fun sceneOf(content: @Composable () -> Unit, until: () -> Boolean) {
        val loop = SceneLoop()
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait { scene = ImageComposeScene(400, 600, coroutineContext = loop) { content() } }
        try {
            var nanos = 0L
            while (!until()) {
                SwingUtilities.invokeAndWait {
                    loop.run()
                    nanos += 16_000_000
                    scene.render(nanos).close()
                    loop.run()
                }
                delay(10)
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    /** A list is read in one transaction, which whatever the first screen still asks for would wait for. */
    @Test
    fun theOtherListIsReadOnceTheFirstOneShows() = test {
        val reads = countReads()
        coroutineScope {
            val first = CompletableDeferred<KnownGroups>()
            val known = async { data.groupsOfAll().filterNotNull().onEach { first.complete(it) }.first { it.groups.flatMap { group -> group.channels }.size == 4 } }
            assertEquals(2, first.await().groups.flatMap { it.channels }.size)
            shows(BE)
            delay(500)
            assertEquals(1, reads.get(), "none but the one that shows")
            val source = ChannelListSource(data)
            sceneOf({ ChannelListScreen(source, null, {}, { _, _ -> }, null) }) { known.isCompleted }
            known.await()
            assertEquals(2, reads.get())
        }
    }

    /** What plays is of the other source: nothing was drawn yet, and what it is held to is known. */
    @Test
    fun aChannelOfTheOtherSourceDoesNotWaitForTheListToShow() = test {
        val news = everywhere { it.isCurrent && it.channels.size == 4 }.channels.entries.single { it.value.name == "FR News" }.key
        val arena = shows(BE).channels.keys.first()
        val reads = countReads()
        assertEquals(false, data.rated(arena, start = null).first().isOnAdultChannel)
        assertEquals(1, reads.get(), "one of the list shown asks for no other")
        assertEquals(false, data.rated(news, start = null).first().isOnAdultChannel)
    }

    /** For a reminder, what the app opens on, and the name of what plays. */
    @Test
    fun whatIsLookedForWhereverItIsIsFoundInEverySourceThoseOfTheOneShownFirst() = test {
        val all = everywhere { it.isCurrent && it.channels.size == 4 }
        assertEquals(BE + FR, all.names())
        assertEquals(listOf(first, second), all.groups.map { it.channels.first().sourceId }.distinct())
        val known = withTheOthers { data.groupsOfAll().first { it?.groups?.flatMap { group -> group.channels }?.size == 4 }!! }
        val news = all.channels.entries.single { it.value.name == "FR News" }.key
        assertEquals(news to false, known.lineOf(news) to known.awaits(news))
        show(second)
        assertEquals(listOf(second, first), everywhere { it.channels.size == 4 && it.groups.first().channels.first().sourceId == second }.groups.map { it.channels.first().sourceId }.distinct())
    }

    @Test
    fun whatOpensHasTheListOfItsSourceShown() = test {
        val news = everywhere { it.isCurrent && it.channels.size == 4 }.channels.entries.single { it.value.name == "FR News" }.key
        assertEquals(SettingEnd.DONE, data.showSourceOf(news))
        assertEquals(second, data.shownSource().first()!!.sourceId)
        assertEquals(SettingEnd.FAILED, data.showSourceOf(Channel("nowhere", "1")))
        assertEquals(second, data.shownSource().first()!!.sourceId)
    }

    /** A reminder, or a channel that falls, may come as a list is not made yet: what it is for is not gone. */
    @Test
    fun aChannelWhoseListIsStillToComeIsToldAsSuchAndWaitedForToTakeOver() = test {
        val arena = shows(BE).channels.entries.single { it.value.name == "BE Arena" }.key
        support.refuses = { ASKS_WHAT_TO_MAKE in it }
        val third = data.sources.await().add("third", null, SourceSecrets.M3u(server.url("/third.m3u").toString())).also { data.importer.await().import(it) }
        val late = Channel(third, data.channels.await().names(third).single { it.name == "NL Arena" }.key)
        assertEquals(BE + FR, everywhere { !it.isCurrent && it.channels.size == 4 }.names())
        assertTrue(data.groupsOfAll().first { it != null }!!.awaits(late))
        assertTrue(data.overlayEditor.await().profile(data.profileId()).variants.accept(listOf(Delivered(arena, "Arena"), Delivered(late, "Arena"))) is HlcResult.Issued)
        coroutineScope {
            val playing = launch { data.whileChannelPlays() }
            val found = async { data.standInsOf(arena) }
            delay(500)
            assertFalse(found.isCompleted, "no answer yet")
            support.refuses = { false }
            write(OrganizeGesture.AddFavourite(arena))
            assertEquals(listOf(late), found.await())
            playing.cancelAndJoin()
        }
        assertEquals(first, data.shownSource().first()!!.sourceId, "what stands in leaves the list as it is")
        assertEquals(BE + FR + NL, everywhere { it.isCurrent && it.channels.size == 6 }.names())
        assertEquals(late, withTheOthers { data.groupsOfAll().first { it?.awaits(late) == false }!! }.lineOf(late))
    }

    /** The list of the last one watched does not come: the one before it opens all the same, its source being another one than that shown. */
    @Test
    fun theOneWatchedBeforeOpensWithTheListOfItsSourceWhereThatOfTheLastOneDoesNotCome() = test {
        val news = everywhere { it.isCurrent && it.channels.size == 4 }.channels.entries.single { it.value.name == "FR News" }.key
        support.refuses = { ASKS_WHAT_TO_MAKE in it }
        val third = data.sources.await().add("third", null, SourceSecrets.M3u(server.url("/third.m3u").toString())).also { data.importer.await().import(it) }
        val watched = listOf(Channel(third, data.channels.await().names(third).single { it.name == "NL Arena" }.key), news)
        var opens: FirstLine? = null
        sceneOf({
            val shown = remember { data.liveGroups() }.collectAsState(null).value
            if (shown != null && opens == null) opens = firstLine(data, knownGroups(data, shown), shown, watched)
        }) { opens != null }
        assertEquals(news to second, opens?.channel to data.shownSource().first()!!.sourceId)
    }

    /** As once the first list shows. */
    private suspend fun <T> withTheOthers(read: suspend () -> T): T = coroutineScope {
        val asking = launch { data.whileOtherListsAreRead() }
        read().also { asking.cancelAndJoin() }
    }

    private suspend fun refuse(child: String, source: String) {
        val pass = (data.viewers.pin(child).attempt(PIN) as PinAttempt.Right).pass
        assertEquals(ChildAnswer.DONE, data.childAnswers().answer(child, source, isAllowed = false, pass))
    }

    private companion object {
        const val GUIDE = "<tv><channel id=\"other.invalid\"><display-name>Other</display-name></channel><programme channel=\"other.invalid\" start=\"20200101000000\" stop=\"20200101010000\"><title>Old</title></programme></tv>"
        val PIN = Pin.of("2468")!!
        val BE = setOf("BE News", "BE Arena")
        val FR = setOf("FR News", "FR Arena")
        val NL = setOf("NL News", "NL Arena")

        /** Of the query that alone asks which lists are to be made. */
        const val ASKS_WHAT_TO_MAKE = "CROSS JOIN source"

        /** What a list is read whole with, when there is one for each source. */
        val READS_A_LIST = listOf("channel.has_catchup", "effective_list.source_id = ?")

        fun listing(channels: Set<String>) = "#EXTM3U\n" + channels.joinToString("") { "#EXTINF:-1 tvg-country=\"${it.take(2)}\" group-title=\"${it.drop(3)}\",$it\nhttp://s.invalid/${it.replace(' ', '-')}\n" }
    }
}
