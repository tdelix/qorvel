package io.github.zimbrel.qorvel.tv.settings

import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping

/** Keys the table reacts to, but while it learns one. */
enum class TableKey { UP, DOWN, LEFT, RIGHT, OK, BACK }

enum class TableMode {
    /** The remote goes from cell to cell. */
    GRID,

    /** The next key pressed, whichever it is, is the one to set. */
    LEARNING,

    /** An action is chosen for the cell. */
    PICKING,
}

/**
 * Where the table of the remote stands. Its rows are the [keys], then the one that learns another; its columns, [TABLE_CONTEXTS].
 *
 * @param isOnGestures the remote is above the rows, on the gestures.
 * @param learned the key just learned, until another cell is opened.
 * @param choice the place of the remote among the actions.
 */
data class RemoteTableState(
    val keys: List<Int>,
    val row: Int = 0,
    val column: Int = TABLE_CONTEXTS.indexOf(RemoteContext.LIVE),
    val gesture: Gesture = Gesture.SHORT,
    val isOnGestures: Boolean = false,
    val mode: TableMode = TableMode.GRID,
    val learned: Int? = null,
    val choice: Int = 0,
) {
    val context: RemoteContext? get() = TABLE_CONTEXTS[column]

    /** The key of the row, null on the last one. */
    val press: KeyPress? get() = keys.getOrNull(row)?.let { KeyPress(it, gesture) }
}

/** The state after a key, and the place of the action chosen for its cell, null when none was. */
data class TableStep(val state: RemoteTableState, val chosen: Int? = null)

/** Every screen first, the setting a key falls back on, then each of them. */
internal val TABLE_CONTEXTS: List<RemoteContext?> = listOf(null) + RemoteContext.entries

/** The keys of most remotes, then any other that [mapping] sets. */
fun openRemoteTable(mapping: RemoteMapping): RemoteTableState =
    RemoteTableState((USUAL_KEYS + (mapping.overrides.keys.map { it.keyCode } + mapping.global.keys.map { it.keyCode }).sorted()).distinct())

/** [choices] is how many actions the cell the remote is on may be given, none when it keeps its own. */
fun stepRemoteTable(state: RemoteTableState, key: TableKey, choices: Int): TableStep = when (state.mode) {
    TableMode.LEARNING -> TableStep(state)
    TableMode.PICKING -> when (key) {
        TableKey.UP -> TableStep(state.copy(choice = (state.choice - 1).coerceAtLeast(0)))
        TableKey.DOWN -> TableStep(state.copy(choice = (state.choice + 1).coerceIn(0, (choices - 1).coerceAtLeast(0))))
        TableKey.LEFT -> TableStep(state.toGesture(-1))
        TableKey.RIGHT -> TableStep(state.toGesture(1))
        TableKey.OK -> TableStep(state.copy(mode = TableMode.GRID), state.choice.takeIf { it < choices })
        TableKey.BACK -> TableStep(state.copy(mode = TableMode.GRID))
    }
    TableMode.GRID -> TableStep(if (state.isOnGestures) state.onGestures(key) else state.onCells(key))
}

/** The key with the code [keyCode] was pressed to be set: its row is added where there is none. */
fun RemoteTableState.learn(keyCode: Int): RemoteTableState {
    val known = if (keyCode in keys) keys else keys + keyCode
    return copy(keys = known, row = known.indexOf(keyCode), mode = TableMode.PICKING, learned = keyCode, choice = 0)
}

private fun RemoteTableState.onGestures(key: TableKey) = when (key) {
    TableKey.LEFT -> toGesture(-1)
    TableKey.RIGHT -> toGesture(1)
    TableKey.DOWN, TableKey.OK -> copy(isOnGestures = false)
    TableKey.UP, TableKey.BACK -> this
}

private fun RemoteTableState.onCells(key: TableKey) = when (key) {
    TableKey.UP -> if (row == 0) copy(isOnGestures = true) else copy(row = row - 1)
    TableKey.DOWN -> copy(row = (row + 1).coerceAtMost(keys.size))
    TableKey.LEFT -> copy(column = (column - 1).coerceAtLeast(0))
    TableKey.RIGHT -> copy(column = (column + 1).coerceAtMost(TABLE_CONTEXTS.lastIndex))
    TableKey.OK -> if (row == keys.size) copy(mode = TableMode.LEARNING) else copy(mode = TableMode.PICKING, learned = null, choice = 0)
    TableKey.BACK -> this
}

/** The actions are those of another cell then. */
private fun RemoteTableState.toGesture(by: Int) = copy(gesture = Gesture.entries[(gesture.ordinal + by).coerceIn(Gesture.entries.indices)], choice = 0)

private val USUAL_KEYS = RemoteKeys.ARROWS + listOf(
    RemoteKeys.DPAD_CENTER, RemoteKeys.BACK, RemoteKeys.CHANNEL_UP, RemoteKeys.CHANNEL_DOWN, RemoteKeys.GUIDE, RemoteKeys.SEARCH, RemoteKeys.MEDIA_PLAY_PAUSE,
) + RemoteKeys.COLOURS
