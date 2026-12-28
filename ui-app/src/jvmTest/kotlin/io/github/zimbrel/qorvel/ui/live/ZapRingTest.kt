package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.TestAppData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** The next and the previous channels follow the list as it shows, by the buttons and by the swipes alike. Fictive values only. */
class ZapRingTest {
    private val held = HeldChannelList()
    private val ring = ZapRing()
    private val rings = MutableStateFlow(emptyList<Channel>())
    private val session = LiveSession(CoroutineScope(Dispatchers.Default), FakePlaybackEngine<Any>(), rings, id("a")) { PlaybackItem("http://stream.invalid/live") }

    private fun id(key: String) = Channel("s", key)

    private fun group(container: OrderContainer, vararg keys: String) = LiveGroup(container.encode(), null, keys.map { LiveChannel(id(it), it) })

    // a: France sport, b: France news, c: Belgium sport, d: Belgium news, e: France sport.
    private val lists = mapOf(
        ListGrouping.COUNTRY to listOf(group(Country("FR"), "a", "b", "e"), group(Country("BE"), "c", "d")),
        ListGrouping.THEME to listOf(group(Theme("sport"), "a", "c", "e"), group(Theme("news"), "b", "d")),
        ListGrouping.COUNTRY_THEME to listOf(group(CountryTheme("FR", "sport"), "a", "e"), group(CountryTheme("FR", "news"), "b"), group(CountryTheme("BE", "sport"), "c"), group(CountryTheme("BE", "news"), "d")),
    )

    private fun shows(ranking: ListGrouping) {
        held.state = held.state.ranked(ranking)
    }

    private fun zap(forward: Boolean, groups: List<LiveGroup> = lists.getValue(held.state.ranking)): String {
        rings.value = ring.of(groups, session.state.value.channel)
        session.zap(forward)
        return session.state.value.channel.key
    }

    private fun next(groups: List<LiveGroup> = lists.getValue(held.state.ranking)) = zap(forward = true, groups)

    private fun previous(groups: List<LiveGroup> = lists.getValue(held.state.ranking)) = zap(forward = false, groups)

    @Test
    fun eachRankingHasItsOwnNeighboursRoundTheEndsOfTheGroup() {
        assertEquals(listOf("b", "e", "a"), List(3) { next() })
        assertEquals("e", previous())
        assertEquals("a", next())
        shows(ListGrouping.THEME)
        assertEquals(listOf("c", "e", "a"), List(3) { next() })
        shows(ListGrouping.COUNTRY_THEME)
        assertEquals(listOf("e", "a"), List(2) { next() })
    }

    /** The order of the qualities changed while it plays. */
    @Test
    fun aChannelWhoseLineAnotherQualityLeadsKeepsItsPlace() {
        assertEquals("b", next())
        val lines = listOf(LiveGroup(Country("FR").encode(), null, listOf(LiveChannel(id("a"), "a"), LiveChannel(id("b2"), "b", qualities = setOf(id("b2"), id("b"))), LiveChannel(id("e"), "e"))))
        assertEquals("e", next(lines))
        assertEquals("b2", previous(lines))
        assertEquals("a", previous(lines))
    }

    @Test
    fun aRankingChangedWhileAChannelPlaysChangesItsNeighbours() {
        assertEquals("b", next())
        shows(ListGrouping.THEME)
        assertEquals("d", next())
        shows(ListGrouping.COUNTRY)
        assertEquals("c", next())
    }

    @Test
    fun aChannelAloneInItsGroupStays() {
        session.tune(id("b"))
        shows(ListGrouping.COUNTRY_THEME)
        assertEquals("b", next())
    }

    private val favourites = OrderContainer.Favourites.encode()
    private val withFavourites = listOf(group(OrderContainer.Recent, "a", "d"), group(OrderContainer.Favourites, "a", "c")) + lists.getValue(ListGrouping.COUNTRY)

    @Test
    fun theGroupOfTheLastLaunchIsGoneRoundAndNotTheOneOnlyOpened() {
        val groups = withFavourites
        assertEquals("b", next(groups), "neither the recent ones nor the favourites unless launched from there")
        assertEquals("a", previous(groups))
        held.state = held.state.toggled(favourites)
        assertEquals("b", next(groups), "the favourites are only looked at")
        assertEquals("a", previous(groups))
        ring.launchedInList(held.state.open)
        assertEquals("c", next(groups))
        held.state = held.state.toggled(Country("BE").encode())
        assertEquals("a", next(groups), "another group that has the channel is only looked at")
        ring.launchedInList(Country("FR").encode())
        assertEquals("b", next(groups), "the same channel, launched again from another group")
    }

    @Test
    fun aChannelLaunchedFromTheGuideStaysInItsGroupUntilOneIsLaunchedFromTheList() {
        ring.launchedInGuide(ListGrouping.COUNTRY, favourites)
        assertEquals(listOf("c", "a", "c"), List(3) { next(withFavourites) })
        held.state = held.state.toggled(Country("BE").encode())
        assertEquals("a", next(withFavourites))
        assertEquals(ListGrouping.COUNTRY, ring.guideGrouping)
        ring.launchedInList(Country("FR").encode())
        assertEquals("b", next(withFavourites))
        assertEquals(null, ring.guideGrouping)
    }

    @Test
    fun anotherProfileStartsFromTheGroupOfItsOwnList() {
        ring.launchedInGuide(ListGrouping.THEME, favourites)
        assertEquals("c", next(withFavourites))
        assertEquals("a", next(withFavourites))
        ring.forget()
        assertEquals(null, ring.guideGrouping)
        assertEquals("b", next(withFavourites), "not the favourites of the one before")
        ring.launchedInList(favourites)
        ring.forget()
        session.tune(id("a"))
        assertEquals("b", next(withFavourites), "nor a launch not followed yet")
    }

    @Test
    fun aGroupOfTheGuideThatIsGoneGivesWayToThatOfTheChannel() {
        ring.launchedInGuide(ListGrouping.COUNTRY, favourites)
        assertEquals("c", next(withFavourites))
        assertEquals("d", next(lists.getValue(ListGrouping.COUNTRY)))
    }

    @Test
    fun aChannelFoundElsewhereDoesNotKeepTheGroupOfTheGuide() {
        ring.launchedInGuide(ListGrouping.COUNTRY, favourites)
        assertEquals("c", next(withFavourites))
        ring.launchedInList(null)
        assertEquals("d", next(withFavourites))
    }

    @Test
    fun aChannelGoneFromItsGroupIsLeftFromItsRow() {
        assertEquals("b", next())
        rings.value = ring.of(lists.getValue(ListGrouping.COUNTRY), id("b"))
        val without = listOf(group(Country("FR"), "a", "e"), group(Country("BE"), "c", "d"))
        assertEquals("e", next(without))
        session.tune(id("b"))
        rings.value = ring.of(lists.getValue(ListGrouping.COUNTRY), id("b"))
        assertEquals("a", previous(without))
    }

    @Test
    fun aChannelWhoseGroupIsGoneGoesToTheFirstOneLeft() {
        next()
        val without = listOf(group(Country("BE"), "c", "d"))
        assertEquals("c", next(without))
    }

    @Test
    fun noAdultChannelIsEverANeighbour() {
        val server = MockWebServer().apply { enqueue(MockResponse.Builder().body(WITH_ADULTS).build()); start() }
        TestAppData().use { support ->
            runBlocking {
                withTimeout(60_000) {
                    val data = support.data
                    data.importer.await().import(data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())))
                    ListGrouping.entries.forEach { ranking ->
                        shows(ranking)
                        val groups = data.liveGroups(ranking).first { !it.isNullOrEmpty() }!!
                        val named = groups.flatMap { it.channels }.associate { it.channel to it.name }
                        assertEquals(setOf("Alpha", "Mike"), ring.of(groups, named.keys.first()).map { named.getValue(it) }.toSet(), ranking.name)
                    }
                }
            }
        }
        assertTrue(server.requestCount == 1)
        server.close()
    }

    private companion object {
        val WITH_ADULTS = """
            #EXTM3U
            #EXTINF:-1 group-title="FR| Sport",Alpha
            http://s.invalid/1
            #EXTINF:-1 group-title="XXX Night",Night
            http://s.invalid/3
            #EXTINF:-1 group-title="FR| Sport",Night XXX HD
            http://s.invalid/4
            #EXTINF:-1 group-title="FR| Sport",Mike
            http://s.invalid/2
        """.trimIndent() + "\n"
    }
}
