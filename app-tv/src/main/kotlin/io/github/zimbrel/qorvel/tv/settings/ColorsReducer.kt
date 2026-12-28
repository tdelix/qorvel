package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.ui.graphics.Color
import io.github.zimbrel.qorvel.core.settings.ProfileAccents
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.freeAccent

/** Keys the choice of the colours reacts to. */
enum class ColorsKey { UP, DOWN, LEFT, RIGHT, OK }

/** The rows of the choice, from the top: the accents, any hue for it, the backgrounds, and the way back to the original colours. */
enum class ColorsRow { ACCENT, HUE, BACKGROUND, ORIGINAL }

/** Where the choice stands. [place] is that of the remote in its [row]; [hue] the one the free choice is at, in degrees. */
data class ColorsState(val chosen: ChosenColors, val row: ColorsRow = ColorsRow.ACCENT, val place: Int = 0, val hue: Int = FIRST_HUE)

/** On the accent in use. */
fun openColors(chosen: ChosenColors): ColorsState = ColorsState(chosen, place = placeOf(chosen.accent), hue = HUES.firstOrNull { freeAccent(it) == chosen.accent } ?: FIRST_HUE)

/** With what another device changed of [former], in use until then, to make [now]; the remote and the other choice stay as they are. */
fun ColorsState.received(former: ChosenColors, now: ChosenColors): ColorsState = copy(
    chosen = ChosenColors(
        if (now.accent != former.accent) now.accent else chosen.accent,
        if (now.background != former.background) now.background else chosen.background,
    ),
)

/** OK chooses what the remote is on; a free hue is chosen as soon as the remote reaches it. */
fun stepColors(state: ColorsState, key: ColorsKey): ColorsState = when (key) {
    ColorsKey.UP -> state.toRow(state.row.ordinal - 1)
    ColorsKey.DOWN -> state.toRow(state.row.ordinal + 1)
    ColorsKey.LEFT -> state.along(-1)
    ColorsKey.RIGHT -> state.along(1)
    ColorsKey.OK -> when (state.row) {
        ColorsRow.ACCENT -> state.withAccent(ACCENTS[state.place])
        ColorsRow.HUE -> state.withAccent(freeAccent(state.hue))
        ColorsRow.BACKGROUND -> state.copy(chosen = state.chosen.copy(background = CadranBackground.entries[state.place]))
        ColorsRow.ORIGINAL -> state.copy(chosen = ChosenColors(), hue = FIRST_HUE)
    }
}

private fun ColorsState.toRow(index: Int): ColorsState {
    val to = ColorsRow.entries[index.coerceIn(ColorsRow.entries.indices)]
    return copy(
        row = to,
        place = when (to) {
            ColorsRow.ACCENT -> placeOf(chosen.accent)
            ColorsRow.BACKGROUND -> chosen.background.ordinal
            ColorsRow.HUE, ColorsRow.ORIGINAL -> 0
        },
    )
}

private fun ColorsState.along(by: Int): ColorsState = when (row) {
    ColorsRow.HUE -> (hue + by * HUE_STEP).mod(360).let { copy(hue = it).withAccent(freeAccent(it)) }
    ColorsRow.ACCENT -> copy(place = (place + by).coerceIn(ACCENTS.indices))
    ColorsRow.BACKGROUND -> copy(place = (place + by).coerceIn(CadranBackground.entries.indices))
    ColorsRow.ORIGINAL -> this
}

private fun ColorsState.withAccent(accent: Color) = copy(chosen = chosen.copy(accent = accent))

/** The first one for a free hue. */
private fun placeOf(accent: Color): Int = ACCENTS.indexOf(accent).coerceAtLeast(0)

private const val HUE_STEP = ProfileAccents.HUE_STEP
private const val FIRST_HUE = ProfileAccents.FIRST_HUE

/** Every one the keys reach. */
private val HUES = (0 until 360 step HUE_STEP).map { (FIRST_HUE + it) % 360 }
