package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.SameChannel
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.organize.SameMember
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the menu of a channel and of a group offers, and how it opens. */
@OptIn(ExperimentalComposeUiApi::class)
class ItemMenuTest {
    private val alpha = LiveChannel(Channel("s", "1"), "Alpha", place = CountryTheme("FR", "sport"))
    private val mike = LiveChannel(Channel("s", "2"), "Mike", place = CountryTheme("FR", "news"))
    private val favourites = LiveGroup(OrderContainer.Favourites.encode(), null, listOf(mike))
    private val france = LiveGroup(Country("FR").encode(), null, listOf(alpha, mike))
    private val sport = LiveGroup(Theme("sport").encode(), null, listOf(alpha))
    private val mine = LiveGroup(PersonalGroup("p").encode(), "Mine", listOf(alpha))
    private val groups = listOf(favourites, mine, france)

    private fun offered(menu: ItemMenu, ranking: ListGrouping = ListGrouping.COUNTRY, hidden: Set<ListItem> = emptySet(), hasEngines: Boolean = false) = menu.actions(groups, ranking, hidden, hasEngines)

    @Test
    fun aChannelIsAFavouriteOrIsNot() {
        assertEquals(listOf(true, false), offered(ItemMenu(france, alpha)).let { listOf(ItemAction.ADD_FAVOURITE in it, ItemAction.REMOVE_FAVOURITE in it) })
        assertEquals(listOf(false, true), offered(ItemMenu(france, mike)).let { listOf(ItemAction.ADD_FAVOURITE in it, ItemAction.REMOVE_FAVOURITE in it) })
    }

    private fun line(isAlone: Boolean, vararg marks: String?) = EffectiveChannel(
        "Alpha", 1, CountryTheme("FR", "sport"), hasReplay = false, replayDays = null, isAlone = isAlone,
        variants = marks.mapIndexed { at, mark -> Variant(Channel("s", "$at"), "Alpha", at, isProviderNumber = true, mark) },
    )

    @Test
    fun aQualityIsSeparatedFromSeveralAndPutBackWhereItIsAlone() {
        val both = setOf<ItemEntry>(ItemAction.SEPARATE_VARIANT, ItemAction.REGROUP_VARIANTS)
        fun of(line: EffectiveChannel) = offered(ItemMenu(france, alpha.copy(line = line))).filter { it in both }
        assertEquals(listOf<ItemEntry>(ItemAction.SEPARATE_VARIANT), of(line(isAlone = false, "HD", "SD")))
        assertEquals(emptyList(), of(line(isAlone = false)))
        assertEquals(listOf<ItemEntry>(ItemAction.REGROUP_VARIANTS), of(line(isAlone = true)))
        assertEquals(emptyList(), offered(ItemMenu(france)).filter { it in both }, "a group has none")
        assertEquals(null, ItemMenu(france, alpha).gesture(ItemAction.SEPARATE_VARIANT), "which one is asked first")
        assertEquals(OrganizeGesture.SetAlone(alpha.channel, isAlone = false), ItemMenu(france, alpha).gesture(ItemAction.REGROUP_VARIANTS))
    }

    @Test
    fun whatIsHiddenFromAChannelIsWhatItsGroupIsNotAlready() {
        fun hiding(menu: ItemMenu, ranking: ListGrouping, hidden: Set<ListItem> = emptySet()) = offered(menu, ranking, hidden).filter { it is ItemAction && it.name.startsWith("HIDE_") }
        assertEquals(listOf(ItemAction.HIDE_CHANNEL, ItemAction.HIDE_GROUP, ItemAction.HIDE_THEME), hiding(ItemMenu(france, alpha), ListGrouping.COUNTRY))
        assertEquals(listOf(ItemAction.HIDE_CHANNEL, ItemAction.HIDE_GROUP, ItemAction.HIDE_COUNTRY), hiding(ItemMenu(sport, alpha), ListGrouping.THEME))
        // In a group of the viewer, one hidden already is not offered again.
        assertEquals(listOf(ItemAction.HIDE_CHANNEL, ItemAction.HIDE_COUNTRY), hiding(ItemMenu(mine, alpha), ListGrouping.COUNTRY_THEME, setOf(Theme("sport"))))
    }

    @Test
    fun theFavouritesAndTheGroupsOfTheViewerAreNotHidden() {
        assertEquals(listOf(ItemAction.TICK_ALL, ItemAction.NEW_GROUP, ItemAction.HIDDEN_ITEMS), offered(ItemMenu(favourites)))
        assertEquals(listOf(ItemAction.TICK_ALL, ItemAction.RENAME, ItemAction.DELETE_GROUP, ItemAction.NEW_GROUP, ItemAction.HIDDEN_ITEMS), offered(ItemMenu(mine)))
        assertEquals(listOf(ItemAction.TICK_ALL, ItemAction.NEW_GROUP, ItemAction.HIDE_GROUP, ItemAction.HIDDEN_ITEMS), offered(ItemMenu(france)))
        val provided = LiveGroup(ProviderGroup("s", "News").encode(), "News", listOf(alpha))
        assertEquals(listOf(ItemAction.TICK_ALL, ItemAction.RENAME, ItemAction.NEW_GROUP, ItemAction.HIDE_GROUP, ItemAction.HIDDEN_ITEMS), offered(ItemMenu(provided), ListGrouping.PROVIDER))
    }

    @Test
    fun aChannelGoesToTheGroupsOfTheViewerItIsNotInAndLeavesTheOneItIsIn() {
        assertEquals(listOf<ItemEntry>(AddToGroup(mine)), offered(ItemMenu(france, mike)).filterIsInstance<AddToGroup>())
        assertEquals(emptyList(), offered(ItemMenu(france, alpha)).filterIsInstance<AddToGroup>())
        assertEquals(listOf(false, true), listOf(france, mine).map { ItemAction.REMOVE_FROM_GROUP in offered(ItemMenu(it, alpha)) })
    }

    @Test
    fun theEngineIsChosenForAChannelWhereThereAreTwo() {
        assertEquals(true, ItemAction.CHOOSE_ENGINE in offered(ItemMenu(france, alpha), hasEngines = true))
        assertEquals(false, ItemAction.CHOOSE_ENGINE in offered(ItemMenu(france, alpha)))
        assertEquals(false, ItemAction.CHOOSE_ENGINE in offered(ItemMenu(france), hasEngines = true), "a group has none")
        assertEquals(null, ItemMenu(france, alpha).gesture(ItemAction.CHOOSE_ENGINE), "which one is asked first")
    }

    @Test
    fun aChannelIsMovedAloneOnlyWhereThereIsAnOrderToChange() {
        val recent = LiveGroup(OrderContainer.Recent.encode(), null, listOf(alpha, mike))
        assertEquals(listOf(true, false, false), listOf(france, mine, recent).map { ItemAction.MOVE in offered(ItemMenu(it, alpha)) }, "alone in its group, there is nowhere to go")
        assertEquals(listOf(true, true, true), listOf(france, mine, recent).map { ItemAction.SELECT in offered(ItemMenu(it, alpha)) })
        assertEquals(false, ItemAction.TICK_ALL in offered(ItemMenu(LiveGroup(PersonalGroup("q").encode(), "Empty", emptyList()))))
    }

    /** A line of 200 by 56 that opens its menu, or does what a touch does. */
    private fun after(events: ImageComposeScene.(settle: (Int) -> Unit) -> Unit): List<String> {
        val heard = mutableListOf<String>()
        val scene = ImageComposeScene(200, 56, density = Density(1f)) {
            UiAppTheme { Box(Modifier.touched({ heard += "menu" }) { heard += "touch" }.then(FILLED)) }
        }
        try {
            var nanos = 0L
            fun settle(times: Int) = repeat(times) { Thread.sleep(20); nanos += 20_000_000; scene.render(nanos).close() }
            settle(5)
            scene.events(::settle)
            settle(5)
        } finally {
            scene.close()
        }
        return heard
    }

    private val at = Offset(50f, 20f)

    @Test
    fun aTouchIsNotTheMenu() = assertEquals(
        listOf("touch"),
        after { settle -> sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch); settle(2); sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch) },
    )

    @Test
    fun aLongPressOpensTheMenu() = assertEquals(
        listOf("menu"),
        after { settle -> sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch); settle(60); sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch) },
    )

    @Test
    fun theRightButtonOfAMouseOpensTheMenu() = assertEquals(
        listOf("menu"),
        after { settle ->
            sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
            settle(2)
            sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, buttons = PointerButtons(), button = PointerButton.Secondary)
        },
    )

    private companion object {
        val FILLED = Modifier.fillMaxSize()
    }

    @Test
    fun theOtherSourcesOfAChannelAreToldLast() {
        val member = { channel: Channel, source: String -> SameMember(channel, source, channel, "Alpha", isAccepted = false) }
        val its = SameChannel(listOf(member(alpha.channel, "Home"), member(Channel("t", "1"), "Travel")), variant = null)
        fun of(menu: ItemMenu) = menu.actions(groups, ListGrouping.COUNTRY, emptySet(), same = SameList(listOf(its)))
        assertEquals(AlsoAt("Travel", its), of(ItemMenu(france, alpha)).last())
        assertEquals(emptyList(), (of(ItemMenu(france, mike)) + of(ItemMenu(france))).filterIsInstance<AlsoAt>())
        assertEquals(null, ItemMenu(france, alpha).gesture(AlsoAt("Travel", its)))
    }

}
