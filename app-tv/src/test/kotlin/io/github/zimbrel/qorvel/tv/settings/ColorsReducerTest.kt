package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.tv.settings.ColorsKey.DOWN
import io.github.zimbrel.qorvel.tv.settings.ColorsKey.LEFT
import io.github.zimbrel.qorvel.tv.settings.ColorsKey.OK
import io.github.zimbrel.qorvel.tv.settings.ColorsKey.RIGHT
import io.github.zimbrel.qorvel.tv.settings.ColorsKey.UP
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.freeAccent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each key makes of the choice of the colours. */
class ColorsReducerTest {

    private val blue = Color(0xFF5B7CFA)

    private fun ColorsState.press(vararg keys: ColorsKey) = keys.fold(this, ::stepColors)

    @Test
    fun theRemoteOpensOnTheAccentInUse() {
        assertEquals(5, openColors(ChosenColors(blue)).place)
        assertEquals(ColorsRow.ACCENT, openColors(ChosenColors(blue)).row)
    }

    @Test
    fun anAccentAndABackgroundAreChosenByOkAlone() {
        val onBlue = openColors(ChosenColors()).press(RIGHT, RIGHT, RIGHT, RIGHT, RIGHT)
        assertEquals(ChosenColors(), onBlue.chosen)
        assertEquals(ChosenColors(blue), onBlue.press(OK).chosen)
        val onInk = onBlue.press(OK, DOWN, DOWN, RIGHT, RIGHT, RIGHT)
        assertEquals(ChosenColors(blue), onInk.chosen)
        assertEquals(ChosenColors(blue, CadranBackground.INK), onInk.press(OK).chosen)
    }

    @Test
    fun aFreeHueIsChosenAtEachStepAndGoesRound() {
        val state = openColors(ChosenColors()).press(DOWN, RIGHT)
        assertEquals(freeAccent(55), state.chosen.accent)
        assertEquals(freeAccent(40), state.press(LEFT).chosen.accent)
        assertEquals(355, state.press(LEFT, LEFT, LEFT, LEFT).hue)
        assertEquals("all of them", 55, (1..24).fold(state) { it, _ -> it.press(RIGHT) }.hue)
    }

    /** It opens again where it was left. */
    @Test
    fun aFreeHueIsFoundAgain() {
        val state = openColors(ChosenColors(freeAccent(250)))
        assertEquals(250, state.hue)
        assertEquals("none of the accents offered", 0, state.place)
    }

    /** The free choice starts from the accent in use: the nearest hue, without being that one. */
    @Test
    fun anAccentOfferedIsNearAHue() {
        val onBlue = openColors(ChosenColors(blue))
        assertEquals(235, onBlue.hue)
        assertFalse(onBlue.isFree)
        assertEquals("as once the remote chose it", 235, openColors(ChosenColors()).press(RIGHT, RIGHT, RIGHT, RIGHT, RIGHT, OK).hue)
        val free = onBlue.press(DOWN, RIGHT)
        assertEquals(ChosenColors(freeAccent(250)), free.chosen)
        assertTrue(free.isFree)
        assertEquals("without one, as the original", 40, openColors(ChosenColors(Color(0xFFC9C9C9))).hue)
    }

    @Test
    fun theHueFollowsWhatAnotherDeviceChose() {
        val state = openColors(ChosenColors()).press(DOWN).received(ChosenColors(), ChosenColors(blue))
        assertEquals(235, state.hue)
        assertEquals(ColorsRow.HUE, state.row)
    }

    @Test
    fun theWayBackGivesTheOriginalColours() {
        val state = openColors(ChosenColors(freeAccent(250), CadranBackground.BLACK)).press(DOWN, DOWN, DOWN, DOWN, OK)
        assertEquals(ChosenColors(CadranColors.DefaultAccent, CadranBackground.NIGHT), state.chosen)
        assertEquals(40, state.hue)
        assertEquals(ColorsRow.ORIGINAL, state.row)
        assertEquals(0, state.press(UP, UP, UP).place)
    }

    /**
     * step-colours-trace.txt: 4,000 keys drawn at random and where each must lead. Each line: key, row, place in it, accent (#rrggbb, or the
     * degrees of a free hue), background, free hue.
     */
    @Test
    fun followsTheRecordedKeysStepByStep() {
        val keys = mapOf("U" to UP, "D" to DOWN, "L" to LEFT, "R" to RIGHT, "OK" to OK)
        val trace = checkNotNull(javaClass.getResource("/settings/step-colours-trace.txt")).readText().trim().lines()
        assertEquals(4000, trace.size)
        var state = openColors(ChosenColors())
        trace.forEachIndexed { index, line ->
            val (key, row, place, accent, background) = line.split(' ')
            state = stepColors(state, keys.getValue(key))
            val color = if (accent.startsWith("#")) Color(0xFF000000 or accent.drop(1).toLong(16)) else freeAccent(accent.toInt())
            val expected = ColorsState(ChosenColors(color, CadranBackground.entries[background.toInt()]), ColorsRow.entries[row.toInt()], place.toInt())
            assertEquals("step ${index + 1}: $line", expected to line.substringAfterLast(' ').toInt(), state to state.hue)
        }
    }

    /** Of the remotes, of the keyboards and of the gamepads. */
    @Test
    fun everyOkIsOne() = listOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.ButtonA).forEach { key ->
        assertEquals("$key", OK, colorsKey(key, LayoutDirection.Ltr))
    }
}
