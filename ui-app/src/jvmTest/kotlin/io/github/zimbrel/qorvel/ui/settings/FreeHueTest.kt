package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.settings_colors_hue
import io.github.zimbrel.qorvel.resources.settings_colors_hue_at
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.freeAccent
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import org.junit.Rule
import org.junit.rules.TestRule

/** Any hue for the accent, as on the TV: under a finger, with the arrows and for a screen reader. */
@OptIn(ExperimentalComposeUiApi::class)
class FreeHueTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private var colors by mutableStateOf(ChosenColors())
    private val kept = mutableListOf<ChosenColors>()
    private var isKept = true
    private var direction = LayoutDirection.Ltr
    private val scene by lazy {
        ImageComposeScene(400, 1200, density = Density(1f), coroutineContext = loop) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) { UiAppTheme { ColorsPage(colors, "Kim", ::change, {}) } }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun change(to: (ChosenColors) -> ChosenColors): Deferred<Boolean> {
        if (isKept) colors = to(colors).also { kept += it }
        return CompletableDeferred(isKept)
    }

    private fun Hands.slider() = nodes().single { it.says() == said(Res.string.settings_colors_hue) && SemanticsActions.SetProgress in it.config }

    private fun Hands.isAt() = slider().config[SemanticsProperties.StateDescription]

    private fun Hands.finger(type: PointerEventType, x: Float) {
        val bounds = slider().boundsInRoot
        scene.sendPointerEvent(type, Offset(bounds.left + bounds.width * x, bounds.center.y), type = PointerType.Touch)
        frames(2)
    }

    @Test
    fun aHueIsChosenWhereTheFingerLeavesTheLineAndOnlyOnce() = hands.run {
        until(Res.string.settings_colors_hue)
        finger(PointerEventType.Press, 0.1f)
        finger(PointerEventType.Move, 0.2f)
        finger(PointerEventType.Move, 0.5f)
        assertEquals(said(Res.string.settings_colors_hue_at, 175), isAt(), "under the finger already")
        assertEquals(emptyList(), kept)
        finger(PointerEventType.Move, 0.75f)
        finger(PointerEventType.Release, 0.75f)
        assertEquals(listOf(ChosenColors(freeAccent(280))), kept.toList())
        assertEquals(said(Res.string.settings_colors_hue_at, 280), isAt())
    }

    @Test
    fun aTouchChoosesTheNearestOne() = hands.run {
        until(Res.string.settings_colors_hue)
        finger(PointerEventType.Press, 0.25f)
        finger(PointerEventType.Release, 0.25f)
        frames(30)
        assertEquals(listOf(ChosenColors(freeAccent(85))), kept.toList())
    }

    @Test
    fun rightToLeftTheLineGoesTheOtherWay() = hands.run {
        direction = LayoutDirection.Rtl
        until(Res.string.settings_colors_hue)
        finger(PointerEventType.Press, 0.75f)
        finger(PointerEventType.Release, 0.75f)
        frames(30)
        assertEquals(listOf(ChosenColors(freeAccent(85))), kept.toList())
    }

    /** From the one the TV starts from, and all the way round. */
    @Test
    fun theArrowsGoFromOneToTheNextAndRound() = hands.run {
        until(Res.string.settings_colors_hue)
        checkNotNull(slider().config[SemanticsActions.RequestFocus].action)()
        frames()
        press(Key.DirectionRight)
        assertEquals(freeAccent(55), colors.accent)
        repeat(4) { press(Key.DirectionLeft) }
        assertEquals(freeAccent(355), colors.accent)
        press(Key.DirectionRight)
        assertEquals(freeAccent(10), colors.accent)
    }

    /** Of an accent offered above, the nearest hue, from which the arrows go on. */
    @Test
    fun itStandsAtTheAccentInUse() = hands.run {
        colors = ChosenColors(ACCENTS[5])
        until(Res.string.settings_colors_hue)
        assertEquals(said(Res.string.settings_colors_hue_at, 235), isAt())
        checkNotNull(slider().config[SemanticsActions.RequestFocus].action)()
        frames()
        press(Key.DirectionRight)
        assertEquals(freeAccent(250), colors.accent)
    }

    @Test
    fun aScreenReaderMovesItAndHearsWhereItIs() = hands.run {
        until(Res.string.settings_colors_hue)
        checkNotNull(slider().config[SemanticsActions.SetProgress].action)(203f)
        frames()
        assertEquals(freeAccent(205), colors.accent)
        assertEquals(said(Res.string.settings_colors_hue_at, 205), isAt())
    }

    /** What could not be kept is not shown as if it were. */
    @Test
    fun aHueThatCannotBeKeptIsGivenUp() = hands.run {
        isKept = false
        until(Res.string.settings_colors_hue)
        checkNotNull(slider().config[SemanticsActions.SetProgress].action)(203f)
        until(Res.string.profiles_failed)
        assertEquals(said(Res.string.settings_colors_hue_at, 40), isAt())
    }
}
