package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The positions of what was never moved: their order is the default one, and there is always room between two of them. */
class DefaultPositionTest {

    private fun assertInOrder(positions: List<String>) {
        assertEquals(positions.sorted(), positions)
        (listOf(null) + positions + null).zipWithNext().forEach { (before, after) ->
            val between = FractionalIndex.between(before, after)
            assertTrue((before == null || before < between) && (after == null || between < after), "$between between $before and $after")
        }
    }

    @Test
    fun channelsFollowTheirSourceThenItsOrder() = assertInOrder(
        listOf(ADDED to 0L, ADDED to 1L, ADDED to 61L, ADDED to 62L, ADDED to 30_000L, ADDED + 1 to 0L, Long.MAX_VALUE to 0L, Long.MAX_VALUE to Long.MAX_VALUE)
            .map { (source, order) -> DefaultPosition.channel(DefaultPosition.delivery(source, order)) },
    )

    @Test
    fun whatTheUserAddedFollowsTheTimeOfItsAddition() {
        val delivery = DefaultPosition.delivery(ADDED, 5)
        assertInOrder(
            listOf(
                DefaultPosition.added(null, delivery),
                DefaultPosition.added(Hlc(ADDED, 0, "b"), delivery),
                DefaultPosition.added(Hlc(ADDED, 0, "a"), DefaultPosition.delivery(ADDED, 6)),
                DefaultPosition.added(Hlc(ADDED, 1, "a"), delivery),
                DefaultPosition.added(Hlc(ADDED + 1, 0, "a"), delivery),
                DefaultPosition.added(Hlc(Hlc.MAX_PHYSICAL_MILLIS, Int.MAX_VALUE, "a"), delivery),
            ),
        )
    }

    @Test
    fun groupsOfAProviderThatItDidNotDeliverFollowThoseItDid() = assertInOrder(
        listOf(
            DefaultPosition.providerGroup(ADDED, 0, first = 900, isNone = false),
            DefaultPosition.providerGroup(ADDED, 300, first = 0, isNone = false),
            DefaultPosition.providerGroup(ADDED, null, first = 1, isNone = false),
            DefaultPosition.providerGroup(ADDED, null, first = 2, isNone = false),
            DefaultPosition.providerGroup(ADDED, null, first = 0, isNone = true),
            DefaultPosition.providerGroup(ADDED + 1, 0, first = 0, isNone = false),
        ),
    )

    @Test
    fun theThemesOfACountryStayTogether() {
        fun delivery(order: Long) = DefaultPosition.delivery(ADDED, order)
        val countries = listOf(
            DefaultPosition.detected(true, delivery(9), preferred = 0), DefaultPosition.detected(true, delivery(0), preferred = 1),
            DefaultPosition.detected(true, delivery(1)), DefaultPosition.detected(true, delivery(2)), DefaultPosition.detected(false, delivery(0)),
        )
        val themes = listOf(DefaultPosition.detected(true, delivery(3)), DefaultPosition.detected(true, delivery(4)), DefaultPosition.detected(false, delivery(0)))
        assertInOrder(countries.flatMap { country -> themes.map { DefaultPosition.group(country, it) } })
        assertInOrder(countries.map { DefaultPosition.group(it) })
    }

    @Test
    fun theRegionalChannelsThenTheVodThenThePlatformsComeAfterTheThemesAndBeforeTheRadios() {
        val themes = listOf(
            "general" to 0L, "sport" to Long.MAX_VALUE, "regional" to 5L, "vod_entertainment" to 4L, "vod_kids" to 3L, "pluto_tv" to 2L,
            "samsung_tv_plus" to 2L, "rakuten_tv" to 1L, "tf1_plus" to 1L, "molotov" to 1L, "m6_plus" to 0L, "radio" to 0L, "other" to 0L,
        )
        assertInOrder(themes.map { (theme, first) -> DefaultPosition.group(DefaultPosition.theme(theme, DefaultPosition.delivery(first, first))) })
    }

    private companion object {
        const val ADDED = 1_797_069_600_000L
    }
}
