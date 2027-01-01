package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.ProfilePlaylists
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.live.passOf
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import kotlin.time.Clock
import kotlin.time.Instant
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

/** What a gesture on a playlist becomes in the database of the app, and in the lists made from it. Fictive channels only. */
@RunWith(RobolectricTestRunner::class)
class PlaylistWriterTest {

    @get:Rule
    val app = SourceTestApp()

    private lateinit var graph: AppGraph

    /** Alpha, Beta and Gamma, and Hexa in three qualities. */
    private suspend fun started(): Map<String, Channel> {
        deliver(NAMES)
        graph = app.start().also { it.start() }
        val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
        val source = graph.sources.await().add("Fictive", entry.addresses.single(), entry.secrets)
        graph.importer.await().import(source)
        return lists { it.channels.size == 4 }.channels.entries.associate { (channel, its) -> its.name to channel }
    }

    private fun deliver(names: List<String>) =
        app.answer("/list.m3u", "#EXTM3U\n" + names.joinToString("") { "#EXTINF:-1 group-title=\"All\",$it\nhttp://stream.invalid/${it.hashCode()}\n" })

    private suspend fun lists(wanted: (ChannelLists) -> Boolean): ChannelLists =
        withTimeout(SourceTestApp.TIMEOUT_MS) { graph.channelLists().filterNotNull().first { it.isCurrent && wanted(it) } }

    private suspend fun write(gesture: OrganizeGesture<Channel>): GestureEnd = graph.organizer.write(gesture).await()

    private suspend fun done(gesture: OrganizeGesture<Channel>) = assertEquals("$gesture", GestureEnd.Done, write(gesture))

    private suspend fun playlists(): ProfilePlaylists = graph.overlayEditor.await().profile(graph.profile.value!!.id).playlists

    /** The playlists with the names of their channels, once the lists have [count] of them. */
    private suspend fun told(wanted: (List<EffectivePlaylist>) -> Boolean): Map<String, List<String?>> =
        lists { wanted(it.playlists) }.playlists.associate { list -> list.name to list.channels.map { it.name } }

    private suspend fun make(name: String, channel: Channel? = null): String {
        val made = write(Given(PlaylistGesture.Make(channel), name)) as GestureEnd.GroupMade
        return made.group.also { key -> lists { all -> all.playlistOf(key)?.name == name } }
    }

    @Test
    fun aPlaylistIsMadeFilledRenamedAndOrdered() = runBlocking {
        val byName = started()
        val evening = make("Evening", byName.getValue("Alpha"))
        val sport = make("Sport")
        done(PlaylistGesture.Add(evening, byName.getValue("Beta")))
        done(PlaylistGesture.Add(evening, byName.getValue("Gamma")))
        assertEquals(mapOf("Evening" to listOf("Alpha", "Beta", "Gamma"), "Sport" to emptyList()), told { it.first().channels.size == 3 })

        done(OrganizeGesture.MoveChannel(evening, byName.getValue("Gamma"), after = null, before = byName.getValue("Alpha")))
        done(OrganizeGesture.MoveChannel(evening, byName.getValue("Alpha"), after = byName.getValue("Beta"), before = null))
        assertEquals(listOf("Gamma", "Beta", "Alpha"), told { it.first().channels.last().name == "Alpha" }.getValue("Evening"))
        done(OrganizeGesture.MoveGroup(sport, after = null, before = evening))
        done(Given(PlaylistGesture.Rename(evening), "Night"))
        assertEquals(listOf("Sport", "Night"), told { it.last().name == "Night" }.keys.toList())
    }

    @Test
    fun theNumbersOfAPlaylistBeginWhereTheyAreTold() = runBlocking {
        val byName = started()
        val evening = make("Evening", byName.getValue("Alpha"))
        done(PlaylistGesture.Add(evening, byName.getValue("Beta")))
        done(Given(PlaylistGesture.Renumber(evening), "100"))
        val its = lists { all -> all.playlists.single().let { it.firstNumber == 100 && it.channels.size == 2 } }.playlists.single()
        assertEquals(listOf(100, 101), its.channels.map { it.number })
        assertEquals(listOf("Alpha", "Beta"), its.channels.map { it.name })
    }

    /** A line enters by the channel that leads it, and leaves with whichever of its qualities is there. */
    @Test
    fun aLineIsInAPlaylistOnceWhateverItsQualities() = runBlocking {
        val byName = started()
        val hexa = byName.getValue("Hexa")
        val other = lists { it.channels[hexa]?.variants?.size == 3 }.channels.getValue(hexa).variants[1].channel
        val evening = make("Evening", byName.getValue("Alpha"))
        val id = checkNotNull(EffectivePlaylist.idOf(evening))
        done(PlaylistGesture.Add(evening, other))
        assertEquals(listOf("Alpha", "Hexa"), told { it.single().channels.size == 2 }.getValue("Evening"))
        done(PlaylistGesture.Add(evening, hexa))
        assertEquals("already there", listOf(byName.getValue("Alpha"), other), playlists().members(id))

        done(OrganizeGesture.MoveChannel(evening, hexa, after = null, before = byName.getValue("Alpha")))
        assertEquals(listOf(other, byName.getValue("Alpha")), playlists().members(id))
        val removal = PlaylistGesture.Remove(evening, hexa)
        done(removal)
        assertEquals(listOf(byName.getValue("Alpha")), playlists().members(id))
        done(OrganizeGesture.Undo(removal))
        assertEquals("where it was", listOf(other, byName.getValue("Alpha")), playlists().members(id))
    }

    /** The quality it entered by is no longer delivered: it is moved and removed by the ones that are. */
    @Test
    fun aLineWhoseBestQualityIsGoneIsStillMovedAndRemoved() = runBlocking {
        val byName = started()
        val (alpha, hexa) = listOf("Alpha", "Hexa").map(byName::getValue)
        val evening = make("Evening", alpha)
        done(PlaylistGesture.Add(evening, hexa))
        deliver(NAMES - "Hexa FHD")
        graph.importer.await().import(alpha.sourceId)
        val on = lists { all -> all.channels.none { it.key == hexa } && all.channels.any { it.value.name == "Hexa" } }.channels.entries.single { it.value.name == "Hexa" }.key
        assertEquals(listOf("Alpha", "Hexa"), told { all -> all.single().channels.none { it.isMissing } }.getValue("Evening"))

        val id = checkNotNull(EffectivePlaylist.idOf(evening))
        done(OrganizeGesture.MoveChannel(evening, on, after = null, before = alpha))
        assertEquals(listOf(hexa, alpha), playlists().members(id))
        done(PlaylistGesture.Add(evening, on))
        assertEquals("already there", listOf(hexa, alpha), playlists().members(id))
        done(PlaylistGesture.Remove(evening, on))
        assertEquals(listOf(alpha), playlists().members(id))
    }

    @Test
    fun aDeletedPlaylistComesBackAsItWas() = runBlocking {
        val byName = started()
        val evening = make("Evening", byName.getValue("Beta"))
        done(PlaylistGesture.Delete(evening))
        assertTrue(told { it.isEmpty() }.isEmpty())
        assertEquals("the channel itself stays", 4, lists { true }.channels.size)
        done(OrganizeGesture.Undo(PlaylistGesture.Delete(evening)))
        assertEquals(mapOf("Evening" to listOf("Beta")), told { it.isNotEmpty() })
    }

    /** Deleted from another device meanwhile, it is not to come back by the name it is given, nor to be filled. */
    @Test
    fun nothingIsWrittenOnAPlaylistThatIsGone() = runBlocking {
        val byName = started()
        val alpha = byName.getValue("Alpha")
        val evening = make("Evening", alpha)
        playlists().delete(checkNotNull(EffectivePlaylist.idOf(evening)))
        val gone = Channel(alpha.sourceId, "gone")
        for (gesture in listOf(
            Given(PlaylistGesture.Rename(evening), "Night"), Given(PlaylistGesture.Renumber(evening), "100"), PlaylistGesture.Add(evening, byName.getValue("Beta")), PlaylistGesture.Remove(evening, alpha), PlaylistGesture.Delete(evening),
            OrganizeGesture.MoveChannel(evening, alpha, null, null), OrganizeGesture.MoveGroup(evening, null, null), Given(PlaylistGesture.Make(gone), "New"),
        )) assertEquals("$gesture", GestureEnd.Failed, write(gesture))
        assertEquals(emptyMap<String, Any>(), playlists().all())
    }

    private suspend fun membersOf(playlist: String) = playlists().members(checkNotNull(EffectivePlaylist.idOf(playlist)))

    /** When each of [channels] was given its place in [playlist]. */
    private suspend fun writingsOf(playlist: String, channels: List<Channel>): Set<Pair<Long, Long>> {
        val fields = channels.map { it.encode() }
        return graph.database.await().overlayFieldQueries.selectBetween("", "\uFFFF").executeAsList()
            .filter { checkNotNull(EffectivePlaylist.idOf(playlist)) in it.record_id && it.field_ in fields }.map { it.hlc_time to it.hlc_counter }.toSet()
    }

    /** Last, in the order given, and those that are there stay where they are; Back takes out what it put in, and no other. */
    @Test
    fun severalAreAddedAtTheEndAtOnceAndTakenBack() = runBlocking {
        val byName = started()
        val (alpha, beta, gamma, hexa) = listOf("Alpha", "Beta", "Gamma", "Hexa").map(byName::getValue)
        val evening = make("Evening", beta)
        val adding = PlaylistGesture.AddAll(evening, listOf(hexa, beta, gamma, alpha))
        done(adding)
        assertEquals(listOf(beta, hexa, gamma, alpha), membersOf(evening))
        assertEquals("written at once", 1, writingsOf(evening, listOf(hexa, gamma, alpha)).size)
        done(OrganizeGesture.Undo(adding))
        assertEquals(listOf(beta), membersOf(evening))
        done(adding)
        assertEquals("again", listOf(beta, hexa, gamma, alpha), membersOf(evening))
    }

    /** The same asked for again: the taking back of the first time is not to be made for the second. */
    @Test
    fun nothingIsTakenOutOnceAllWereThereAlready() = runBlocking {
        val byName = started()
        val both = listOf("Alpha", "Beta").map(byName::getValue)
        val evening = make("Evening")
        val adding = PlaylistGesture.AddAll(evening, both)
        done(adding)
        done(adding)
        done(OrganizeGesture.Undo(adding))
        assertEquals(both, membersOf(evening))
    }

    /** A line enters by the quality that leads it, and not at all when it is there by another, one its provider no longer delivers included. */
    @Test
    fun aLineAlreadyThereByAnyOfItsQualitiesIsNotAddedAgain() = runBlocking {
        val byName = started()
        val (alpha, beta, hexa) = listOf("Alpha", "Beta", "Hexa").map(byName::getValue)
        val other = lists { it.channels[hexa]?.variants?.size == 3 }.channels.getValue(hexa).variants[1].channel
        val evening = make("Evening")
        done(PlaylistGesture.Add(evening, other))
        val adding = PlaylistGesture.AddAll(evening, listOf(hexa, beta))
        done(adding)
        assertEquals(listOf(other, beta), membersOf(evening))
        done(OrganizeGesture.Undo(adding))
        assertEquals(listOf(other), membersOf(evening))

        val night = make("Night", hexa)
        deliver(NAMES - "Hexa FHD")
        graph.importer.await().import(alpha.sourceId)
        val on = lists { all -> all.channels.none { it.key == hexa } && all.channels.any { it.value.name == "Hexa" } }.channels.entries.single { it.value.name == "Hexa" }.key
        done(PlaylistGesture.AddAll(night, listOf(on, alpha)))
        assertEquals(listOf(hexa, alpha), membersOf(night))
    }

    @Test
    fun aPlaylistIsMadeOfSeveralAndTakenBack() = runBlocking {
        val byName = started()
        val some = listOf("Gamma", "Hexa", "Alpha").map(byName::getValue)
        val making = PlaylistGesture.MakeOf(some)
        val key = (write(Given(making, "Evening")) as GestureEnd.GroupMade).group
        assertEquals(some, membersOf(key))
        val its = lists { all -> all.playlists.singleOrNull()?.channels?.size == 3 }.playlists.single()
        assertEquals(listOf(1, 2, 3), its.channels.map { it.number })
        assertEquals("written at once", 1, writingsOf(key, some).size)
        done(OrganizeGesture.Undo(making))
        assertEquals(emptyMap<String, Any>(), playlists().all())
    }

    /** One that is gone, a playlist that is, or a device with the wrong time: none is written. */
    @Test
    fun severalAreAllWrittenOrNone() = runBlocking {
        var now: Instant? = null
        app.clock = object : Clock { override fun now() = now ?: Clock.System.now() }
        val byName = started()
        val (alpha, beta) = listOf("Alpha", "Beta").map(byName::getValue)
        val gone = Channel(alpha.sourceId, "gone")
        val evening = make("Evening", alpha)
        assertEquals(GestureEnd.Failed, write(PlaylistGesture.AddAll(evening, listOf(beta, gone))))
        assertEquals(GestureEnd.Failed, write(Given(PlaylistGesture.MakeOf(listOf(beta, gone)), "Night")))
        now = Instant.fromEpochSeconds(0)
        assertEquals(GestureEnd.WrongTime, write(PlaylistGesture.AddAll(evening, listOf(beta))))
        assertEquals(GestureEnd.WrongTime, write(Given(PlaylistGesture.MakeOf(listOf(beta)), "Night")))
        now = null
        assertEquals(1, playlists().all().size)
        assertEquals(listOf(alpha), membersOf(evening))
        playlists().delete(checkNotNull(EffectivePlaylist.idOf(evening)))
        assertEquals(GestureEnd.Failed, write(PlaylistGesture.AddAll(evening, listOf(beta))))
        assertEquals(emptyMap<String, Any>(), playlists().all())
    }

    @Test
    fun aChildGivesItsPinForEveryChangeOfAPlaylist() = runBlocking {
        val byName = started()
        val (alpha, beta) = listOf("Alpha", "Beta").map(byName::getValue)
        assertTrue(graph.createProfile("Small", Pin.of("4711")).await().isMade)
        val child = graph.profiles().first { all -> all.any { it.isChild } }.first { it.isChild }.id
        assertTrue(graph.useProfile(child).await())
        val pass = passOf(child)

        val making = Given(PlaylistGesture.Make(alpha), "Cartoons")
        assertEquals(GestureEnd.Locked, write(making))
        assertEquals(emptyMap<String, Any>(), playlists().all())
        val key = (write(Unlocked(making, pass)) as GestureEnd.GroupMade).group
        assertEquals(EffectivePlaylist.keyOf(playlists().all().keys.single()), key)
        val removal = PlaylistGesture.Remove(key, alpha)
        val adding = PlaylistGesture.AddAll(key, listOf(byName.getValue("Gamma"), alpha))
        for (gesture in listOf(
            PlaylistGesture.Add(key, beta), adding, OrganizeGesture.Undo(adding), OrganizeGesture.MoveChannel(key, beta, null, alpha), OrganizeGesture.MoveGroup(key, null, null),
            Given(PlaylistGesture.Rename(key), "Others"), Given(PlaylistGesture.Renumber(key), "100"), removal, OrganizeGesture.Undo(removal), PlaylistGesture.Delete(key), OrganizeGesture.Undo(PlaylistGesture.Delete(key)),
        )) {
            val before = playlists().all() to playlists().members(checkNotNull(EffectivePlaylist.idOf(key)))
            assertEquals("$gesture", GestureEnd.Locked, write(gesture))
            assertEquals("$gesture", before, playlists().all() to playlists().members(checkNotNull(EffectivePlaylist.idOf(key))))
            assertEquals("$gesture with the PIN", GestureEnd.Done, write(Unlocked(gesture, pass)))
        }
        assertEquals("what is there already asks for nothing", GestureEnd.Done, write(PlaylistGesture.Add(key, alpha)))
        val again = PlaylistGesture.AddAll(key, listOf(alpha, beta))
        assertEquals("for several too", GestureEnd.Done, write(again))
        assertEquals("nor to take nothing back", GestureEnd.Done, write(OrganizeGesture.Undo(again)))
        val several = PlaylistGesture.MakeOf(listOf(alpha, beta))
        assertEquals(GestureEnd.Locked, write(Given(several, "Two")))
        assertTrue(write(Unlocked(Given(several, "Two"), pass)) is GestureEnd.GroupMade)
        assertEquals(GestureEnd.Locked, write(OrganizeGesture.Undo(several)))
        assertEquals(GestureEnd.Done, write(Unlocked(OrganizeGesture.Undo(several), pass)))
        assertEquals("nor do the groups", GestureEnd.Done, write(OrganizeGesture.AddFavourite(alpha)))
    }

    private companion object {
        val NAMES = listOf("Alpha", "Beta", "Gamma", "Hexa FHD", "Hexa HD", "Hexa SD")
    }
}
