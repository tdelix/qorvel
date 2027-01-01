package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.capture
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** Channels ticked, then moved, in the frame of the app, in French: on a phone upright and on its side, with large texts, and on a tablet. */
class ArrangingCaptureTest {
    private val before = Locale.getDefault()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private fun channel(at: Int) = Channel("s", "$at")
    private val session = LiveSession(scope, FakePlaybackEngine<Any>(), MutableStateFlow(listOf(channel(1))), channel(1)) { PlaybackItem("http://stream.invalid/live") }
    private val mine = LiveGroup(
        PersonalGroup("p").encode(), "Mes chaînes",
        listOf("Un", "Deux", "La chaîne dont le nom est bien plus long que la ligne UHD 4K HDR", "Quatre", "Cinq", "Six", "Sept", "Huit").mapIndexed { at, name -> LiveChannel(channel(at), name, at + 1) },
    )
    private val groups = listOf(LiveGroup(OrderContainer.Favourites.encode(), null, listOf(mine.channels[1])), mine)
    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { CompletableDeferred(GestureEnd.Done) })

    @BeforeTest
    fun french() = Locale.setDefault(Locale.FRANCE)

    @AfterTest
    fun stop() {
        session.close()
        scope.cancel()
        Locale.setDefault(before)
    }

    private fun shown(name: String, width: Int, height: Int, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, ticked: Set<Int> = setOf(1, 3), moves: Boolean = false) {
        session.start()
        runBlocking { delay(300) }
        val held = HeldChannelList(ChannelListState(open = mine.key))
        held.selection = ListSelection(ticked.map(::channel).toSet())
        if (moves) held.move = ListMove.of(mine, ticked.map(::channel).toSet())?.down()
        val source = ChannelListSource({ flowOf(groups) }, { flowOf("Le journal") }, { flowOf(emptyList()) })
        capture(name, width, height, fontScale, direction) {
            MainFrame(MainEntry.TV, {}) {
                LiveScreen(session, listOf(channel(1)), { "Deux" }, { m -> Box(m.background(Color(0xFF1B2F4B))) }, listAlone = held.isArranging, list = { m ->
                    ChannelListScreen(source, channel(1), {}, { _, _ -> }, editing, m, held)
                })
            }
        }
    }

    @Test fun ticked360() = shown("arranging-ticked-360", 360, 740)

    @Test fun noneTicked360() = shown("arranging-none-360", 360, 740, ticked = emptySet())

    @Test fun tickedText130() = shown("arranging-ticked-360-text130", 360, 740, 1.3f)

    @Test fun tickedText200() = shown("arranging-ticked-360-text200", 360, 740, 2f)

    @Test fun tickedSideways() = shown("arranging-ticked-740x360", 740, 360)

    @Test fun tickedSidewaysText130() = shown("arranging-ticked-740x360-text130", 740, 360, 1.3f)

    @Test fun ticked1280() = shown("arranging-ticked-1280", 1280, 800)

    @Test fun moved360() = shown("arranging-moved-360", 360, 740, moves = true)

    @Test fun movedAlone360() = shown("arranging-moved-alone-360", 360, 740, ticked = setOf(2), moves = true)

    @Test fun movedText130() = shown("arranging-moved-360-text130", 360, 740, 1.3f, moves = true)

    @Test fun movedText200() = shown("arranging-moved-360-text200", 360, 740, 2f, moves = true)

    @Test fun movedSideways() = shown("arranging-moved-740x360", 740, 360, moves = true)

    @Test fun movedSidewaysText200() = shown("arranging-moved-740x360-text200", 740, 360, 2f, moves = true)

    @Test fun movedRightToLeft() = shown("arranging-moved-360-rtl", 360, 740, direction = LayoutDirection.Rtl, moves = true)

    @Test fun moved1280() = shown("arranging-moved-1280", 1280, 800, moves = true)

    @Test fun groupChoice360() = capture("arranging-groups-360", 360, 480, 1.3f) { GroupChoice(listOf(mine), {}, {}, "Retirer du groupe personnel" to {}) }

    private fun leaving(name: String, width: Int, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) = capture(name, width, 400, fontScale, direction) {
        LeavingAsked(LeavingTicks().also { it.count = 3; it.leave {} }, 3) {}
    }

    @Test fun leaving360() = leaving("arranging-leave-360", 360)

    @Test fun leavingText200() = leaving("arranging-leave-360-text200", 360, 2f)

    @Test fun leavingRightToLeft() = leaving("arranging-leave-360-rtl", 360, direction = LayoutDirection.Rtl)

    @Test fun leaving1024() = leaving("arranging-leave-1024", 1024)

    private val recent = LiveGroup(OrderContainer.Recent.encode(), null, listOf(5, 2, 0).map(mine.channels::get))

    private fun recent(name: String, width: Int, height: Int, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) = capture(name, width, height, fontScale, direction) {
        val source = ChannelListSource({ flowOf(listOf(groups[0], recent, mine)) }, { flowOf("Le journal") }, { flowOf(emptyList()) })
        ChannelListScreen(source, channel(5), {}, { _, _ -> }, editing, held = HeldChannelList(ChannelListState(open = recent.key)))
    }

    @Test fun recent360() = recent("list-recent-360", 360, 640)

    @Test fun recentText200() = recent("list-recent-360-text200", 360, 640, 2f)

    @Test fun recentRightToLeft() = recent("list-recent-360-rtl", 360, 640, direction = LayoutDirection.Rtl)

    @Test fun recent1024() = recent("list-recent-1024", 1024, 640)

    @Test fun recentMenu360() = capture("item-menu-recent-360", 360, 640, 1.3f) {
        val menu = ItemMenu(recent, recent.channels[0])
        ItemMenuPanel(menu, menu.actions(listOf(groups[0], recent, mine), ListGrouping.COUNTRY, emptySet()), {})
    }

    @Test
    fun toldOfSeveralRecent360() {
        editing.edits.make(OrganizeGesture.RemoveFromRecent(setOf(channel(1), channel(3))))
        runBlocking { editing.edits.told.first { it != null } }
        capture("arranging-recent-told-360", 360, 120, 1.3f) { EditTold(editing.edits) }
    }

    private val countries = listOf("FR", "BE", "CH", "LATAM").mapIndexed { at, code -> LiveGroup(Country(code).encode(), null, listOf(mine.channels[at])) }

    /** Groups ticked among the others, the one that is open having its channels; the favourites cannot be. */
    private fun groups(name: String, width: Int, height: Int, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, ticked: Set<String>? = countries.take(2).map { it.key }.toSet(), channels: Set<Channel> = emptySet(), moves: Boolean = false) =
        capture(name, width, height, fontScale, direction) {
            val all = groups + countries
            val held = HeldChannelList(ChannelListState(open = countries[1].key)).also { it.selection = ticked?.let { keys -> ListSelection(channels, keys) } }
            if (moves) held.move = held.selection?.moveOfGroups(all)?.down()
            ChannelListScreen(ChannelListSource({ flowOf(all) }, { flowOf("Le journal") }, { flowOf(emptyList()) }), null, {}, { _, _ -> }, editing, held = held)
        }

    @Test fun groupsTicked360() = groups("arranging-groups-ticked-360", 360, 640)

    /** The same list before anything is ticked. */
    @Test fun groupsBefore360() = groups("arranging-groups-before-360", 360, 640, ticked = null)

    @Test fun groupsTickedText200() = groups("arranging-groups-ticked-360-text200", 360, 640, 2f)

    @Test fun groupsTickedRightToLeft() = groups("arranging-groups-ticked-360-rtl", 360, 640, direction = LayoutDirection.Rtl)

    /** On a computer, beside the picture, with a channel ticked too. */
    @Test
    fun groupsTicked1280() {
        session.start()
        runBlocking { delay(300) }
        val held = HeldChannelList(ChannelListState(open = countries[1].key)).also { it.selection = ListSelection(setOf(channel(1)), setOf(countries[0].key)) }
        val source = ChannelListSource({ flowOf(groups + countries) }, { flowOf("Le journal") }, { flowOf(emptyList()) })
        capture("arranging-groups-ticked-1280", 1280, 800) {
            MainFrame(MainEntry.TV, {}) {
                LiveScreen(session, listOf(channel(1)), { "Deux" }, { m -> Box(m.background(Color(0xFF1B2F4B))) }, listAlone = held.isArranging, list = { m ->
                    ChannelListScreen(source, channel(1), {}, { _, _ -> }, editing, m, held)
                })
            }
        }
    }

    /** One of the viewer and a country have nothing in common that can be done to them. */
    @Test fun groupsWithNothingInCommon360() = groups("arranging-groups-none-360", 360, 640, 1.3f, ticked = setOf(mine.key, countries[0].key))

    @Test fun groupsMoved360() = groups("arranging-groups-moved-360", 360, 640, moves = true)

    @Test fun groupsMovedText200() = groups("arranging-groups-moved-360-text200", 360, 640, 2f, moves = true)

    @Test fun groupsMovedRightToLeft() = groups("arranging-groups-moved-360-rtl", 360, 640, direction = LayoutDirection.Rtl, moves = true)

    @Test
    fun toldOfBoth360() {
        editing.edits.make(OrganizeGesture.HideAll(setOf(channel(1), channel(3)), countries.take(2).map { it.key }.toSet()))
        runBlocking { editing.edits.told.first { it != null } }
        capture("arranging-both-told-360", 360, 120, 1.3f) { EditTold(editing.edits) }
    }

    /** What came of a change of several channels names none of them, and offers the way back. */
    @Test
    fun toldOfSeveral360() {
        editing.edits.make(OrganizeGesture.HideAll(setOf(channel(1), channel(3), channel(4)), emptySet()))
        runBlocking { editing.edits.told.first { it != null } }
        capture("arranging-told-360", 360, 120) { EditTold(editing.edits) }
    }
}
