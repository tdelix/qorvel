package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.settings.TableKey.BACK
import io.github.zimbrel.qorvel.tv.settings.TableKey.DOWN
import io.github.zimbrel.qorvel.tv.settings.TableKey.LEFT
import io.github.zimbrel.qorvel.tv.settings.TableKey.OK
import io.github.zimbrel.qorvel.tv.settings.TableKey.RIGHT
import io.github.zimbrel.qorvel.tv.settings.TableKey.UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each key makes of the table of the remote. */
class RemoteTableReducerTest {

    private fun RemoteTableState.press(vararg keys: TableKey, choices: Int = ACTIONS) = keys.fold(this) { state, key -> stepRemoteTable(state, key, choices).state }

    private val opened = openRemoteTable(RemoteMapping())

    @Test
    fun theRemoteOpensOnTheFirstKeyOfLive() {
        assertEquals(KeyPress(RemoteKeys.DPAD_UP, Gesture.SHORT), opened.press)
        assertEquals(RemoteContext.LIVE, opened.context)
    }

    /** One column for each screen, the setting for every screen before them. */
    @Test
    fun everyScreenHasItsColumn() {
        assertNull(opened.press(LEFT, LEFT).context)
        val seen = generateSequence(opened.press(LEFT)) { it.press(RIGHT) }.take(20).map { it.context }.toList().distinct()
        assertEquals(listOf(null) + RemoteContext.entries, seen)
    }

    /** Its row is at the end, and is there again as long as it does something. */
    @Test
    fun aKeyWithoutARowMakesItsOwn() {
        val learning = opened.press(*Array(opened.keys.size) { DOWN }, OK)
        assertEquals(TableMode.LEARNING, learning.mode)
        assertEquals("the arrows are learned too", learning, learning.press(UP))
        val learned = learning.learn(1234)
        assertEquals(opened.keys + 1234, learned.keys)
        assertEquals(KeyPress(1234, Gesture.SHORT), learned.press)
        assertEquals(TableMode.PICKING to 1234, learned.mode to learned.learned)
        assertEquals("a second time", learned, learned.copy(mode = TableMode.LEARNING).learn(1234))

        val red = learning.learn(RemoteKeys.COLOURS.first())
        assertEquals("it had one", opened.keys, red.keys)
        assertEquals(KeyPress(RemoteKeys.COLOURS.first(), Gesture.SHORT), red.press)

        val mapping = RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE, 1234, Gesture.LONG) to RemoteAction.GUIDE), mapOf(KeyPress(99, Gesture.SHORT) to RemoteAction.GUIDE))
        assertEquals(opened.keys + listOf(99, 1234), openRemoteTable(mapping).keys)
    }

    @Test
    fun theGestureIsChosenAboveTheRowsAndBesideTheActions() {
        val above = opened.press(UP)
        assertTrue(above.isOnGestures)
        assertEquals(listOf(Gesture.LONG, Gesture.DOUBLE, Gesture.DOUBLE), listOf(above.press(RIGHT), above.press(RIGHT, RIGHT), above.press(RIGHT, RIGHT, RIGHT)).map { it.gesture })
        assertEquals(opened.copy(gesture = Gesture.LONG), above.press(RIGHT, DOWN))
        val beside = opened.press(OK, DOWN, DOWN, RIGHT)
        assertEquals("the actions of another cell", Gesture.LONG to 0, beside.gesture to beside.choice)
        assertEquals(TableMode.PICKING, beside.mode)
    }

    @Test
    fun okChoosesTheActionAndBackGivesUp() {
        val picking = opened.press(OK, DOWN, DOWN)
        assertEquals(TableStep(opened.copy(choice = 2), chosen = 2), stepRemoteTable(picking, OK, ACTIONS))
        assertEquals(TableStep(opened.copy(choice = 2), chosen = null), stepRemoteTable(picking, BACK, ACTIONS))
    }

    /** It is explained instead. */
    @Test
    fun aKeyThatKeepsItsRoleIsGivenNoOther() {
        val explained = opened.press(OK, choices = 0)
        assertEquals(TableMode.PICKING, explained.mode)
        assertEquals(explained, explained.press(DOWN, choices = 0))
        assertEquals(TableStep(opened, chosen = null), stepRemoteTable(explained, OK, choices = 0))
    }

    /**
     * step-remote-trace.txt: 4,000 keys drawn at random and where each must lead. Each line: key (K and its row for one learned), row,
     * column, gesture, on the gestures, mode, place among the actions, place chosen.
     */
    @Test
    fun followsTheRecordedKeysStepByStep() {
        val keys = mapOf("U" to UP, "D" to DOWN, "L" to LEFT, "R" to RIGHT, "OK" to OK, "B" to BACK)
        val modes = mapOf("grid" to TableMode.GRID, "learn" to TableMode.LEARNING, "pick" to TableMode.PICKING)
        val trace = checkNotNull(javaClass.getResource("/settings/step-remote-trace.txt")).readText().trim().lines()
        assertEquals(4000, trace.size)
        var state = opened
        trace.forEachIndexed { index, line ->
            val (key, row, column, gesture, above) = line.split(' ')
            val (mode, choice, chosen) = line.split(' ').drop(5)
            val step = if (key.startsWith("K")) TableStep(state.learn(state.keys.getOrElse(key.drop(1).toInt()) { 1234 })) else stepRemoteTable(state, keys.getValue(key), ACTIONS)
            val place = step.state.run { listOf(this.row, this.column, this.gesture.ordinal, if (isOnGestures) 1 else 0, this.mode, this.choice) }
            assertEquals("step ${index + 1}: $line", listOf(row.toInt(), column.toInt(), gesture.toInt(), above.toInt(), modes.getValue(mode), choice.toInt()), place)
            assertEquals("step ${index + 1}: $line", chosen.toInt().takeIf { it >= 0 }, step.chosen)
            state = step.state
        }
    }

    private companion object {
        const val ACTIONS = 13
    }

    /** Of the remotes, of the keyboards and of the gamepads. */
    @Test
    fun everyOkIsOne() = listOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.ButtonA).forEach { key ->
        assertEquals("$key", OK, tableKey(key, LayoutDirection.Ltr))
    }
}
