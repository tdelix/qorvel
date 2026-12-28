package io.github.zimbrel.qorvel.desktop

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import kotlinx.coroutines.launch

/** What the mouse is over is a little lighter; what the keys are on has a frame of [color], while they are what the viewer uses. */
internal data class FocusMark(private val color: Color, private val aim: KeyAim) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Mark(interactionSource)

    private inner class Mark(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
        private var focuses by mutableIntStateOf(0)
        private var hovers by mutableIntStateOf(0)
        private var presses by mutableIntStateOf(0)

        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect {
                    when (it) {
                        is FocusInteraction.Focus -> focuses++
                        is FocusInteraction.Unfocus -> focuses--
                        is HoverInteraction.Enter -> hovers++
                        is HoverInteraction.Exit -> hovers--
                        is PressInteraction.Press -> presses++
                        is PressInteraction.Release, is PressInteraction.Cancel -> presses--
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (presses > 0) drawRect(Color.Black, alpha = 0.3f) else if (hovers > 0) drawRect(Color.White, alpha = 0.05f)
            if (focuses <= 0 || !aim.isOn) return
            val width = 2.dp.toPx()
            drawRoundRect(color, Offset(width / 2, width / 2), Size(size.width - width, size.height - width), CornerRadius(6.dp.toPx()), Stroke(width))
        }
    }
}
