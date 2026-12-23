package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.ui.LiveGroup
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the entry of the live TV shows when the list has no channel. */
class TvPlaceTest {
    private fun place(groups: List<LiveGroup>? = emptyList(), hasSources: Boolean = true, hasHidden: Boolean = false, hidesAdults: Boolean = false, isPlaying: Boolean = false) =
        tvPlace(groups, hasSources, hasHidden, hidesAdults, isPlaying)

    @Test fun nothingIsReadYet() = assertEquals(TvPlace.PREPARING, place(groups = null, hasHidden = true))

    @Test fun aListThatIsMadeWithoutAnyChannelYetIsAboutToCome() = assertEquals(TvPlace.PREPARING, place())

    @Test fun everythingHiddenIsNotAListThatIsAboutToCome() = assertEquals(TvPlace.ALL_HIDDEN, place(hasHidden = true, hidesAdults = true))

    @Test fun whatPlaysGoesOnOnceEverythingIsHidden() = assertEquals(TvPlace.CHANNELS, place(hasHidden = true, isPlaying = true))

    @Test fun adultsAlone() = assertEquals(TvPlace.ADULTS_ALONE, place(hidesAdults = true))

    @Test fun noSourceComesFirst() = assertEquals(TvPlace.NO_SOURCE, place(hasSources = false, hasHidden = true))
}
