package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaylistNameTest {

    private fun refusal(typed: String, vararg others: String) = PlaylistName.refusal(PlaylistName.of(typed), others.asList())

    @Test
    fun aNameIsKeptWithoutTheSpacesTypedAroundIt() {
        assertEquals("Movie night", PlaylistName.of("  Movie   night "))
        assertNull(refusal(" Movie night ", "Sports"))
    }

    @Test
    fun aNameIsNeitherEmptyNorTooLong() {
        assertEquals(PlaylistName.Refusal.EMPTY, refusal(""))
        assertEquals(PlaylistName.Refusal.EMPTY, refusal("   "))
        assertNull(refusal("a".repeat(PlaylistName.MAX_LENGTH) + "  "))
        assertEquals(PlaylistName.Refusal.TOO_LONG, refusal("a".repeat(PlaylistName.MAX_LENGTH + 1)))
    }

    /** Two of them could not be told from one another in a menu. */
    @Test
    fun aNameIsNotThatOfAnotherPlaylistWhateverItsCapitals() {
        assertEquals(PlaylistName.Refusal.TAKEN, refusal(" evening ", "Sports", "Evening"))
        assertEquals(PlaylistName.Refusal.TAKEN, refusal("ÉTÉ", "Été"))
        assertNull(refusal("Evenings", "Evening"))
    }
}
