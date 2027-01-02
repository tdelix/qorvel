package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_colors_hue
import io.github.zimbrel.qorvel.resources.settings_colors_hue_at
import io.github.zimbrel.qorvel.resources.settings_colors_preview
import io.github.zimbrel.qorvel.resources.settings_colors_preview_channel
import io.github.zimbrel.qorvel.resources.settings_colors_preview_other
import io.github.zimbrel.qorvel.resources.settings_colors_preview_programme
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.HUES
import io.github.zimbrel.qorvel.tv.ui.theme.freeAccent
import io.github.zimbrel.qorvel.tv.ui.theme.readableAccent
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.keys.arrow
import io.github.zimbrel.qorvel.ui.live.text
import kotlin.math.abs
import org.jetbrains.compose.resources.stringResource

/**
 * Every hue there is, for a finger, the mouse, the arrows or the screen reader, [at] the one in use where it [isChosen], near the accent otherwise. The one
 * under the finger is told to [onAim], null once it is given up, and chosen where the finger leaves it.
 */
@Composable
internal fun HueSlider(at: Int, isChosen: Boolean, onAim: (Int?) -> Unit, onChoose: (Int) -> Unit) {
    val aim by rememberUpdatedState(onAim)
    val choose by rememberUpdatedState(onChoose)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var isFocused by remember { mutableStateOf(false) }
    val track = remember(isRtl) { (0..360 step 60).map { readableAccent(freeAccent(it % 360)) }.let { if (isRtl) it.reversed() else it } }
    val name = stringResource(Res.string.settings_colors_hue)
    val said = stringResource(Res.string.settings_colors_hue_at, at)
    Canvas(
        Modifier.fillMaxWidth().height(48.dp)
            .onKeyEvent { event ->
                val by = when (event.arrow) {
                    FocusDirection.Left -> if (isRtl) 1 else -1
                    FocusDirection.Right -> if (isRtl) -1 else 1
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) HUES[(HUES.indexOf(at) + by).mod(HUES.size)].let { onAim(it); onChoose(it) }
                true
            }
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .pointerInput(isRtl) { detectTapGestures { hueAt(it.x, isRtl).let { hue -> aim(hue); choose(hue) } } }
            .pointerInput(isRtl) {
                var under: Int? = null
                fun move(x: Float) = hueAt(x, isRtl).let { under = it; aim(it) }
                detectHorizontalDragGestures(
                    onDragStart = { move(it.x) },
                    // Kept once, where the finger leaves it.
                    onDragEnd = { under?.let(choose) },
                    onDragCancel = { aim(null) },
                ) { change, _ -> move(change.position.x) }
            }
            .semantics {
                contentDescription = name
                stateDescription = said
                progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), HUES.first().toFloat()..HUES.last().toFloat(), HUES.size - 2)
                setProgress { to -> nearestHue(to).let { onAim(it); onChoose(it) }; true }
            },
    ) {
        val knob = KNOB.toPx()
        val middle = size.height / 2
        val line = 10.dp.toPx()
        drawRoundRect(Brush.horizontalGradient(track, knob, size.width - knob), Offset(knob, middle - line / 2), Size(size.width - knob * 2, line), CornerRadius(line / 2))
        val place = (at / 360f).let { if (isRtl) 1 - it else it }
        val center = Offset(knob + (size.width - knob * 2) * place, middle)
        drawCircle(readableAccent(freeAccent(at)), knob, center)
        // As the accents above: the one in use has an edge.
        if (isChosen) drawCircle(CadranColors.Text, knob - 1.5.dp.toPx(), center, style = Stroke(3.dp.toPx()))
        if (isFocused) drawRoundRect(CadranColors.HairlineStrong, size = size, cornerRadius = CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx()))
    }
}

/** The one under a finger at [x], the line being as long as what the knob goes over. */
private fun PointerInputScope.hueAt(x: Float, isRtl: Boolean): Int {
    val place = (x - KNOB.toPx()) / (size.width - KNOB.toPx() * 2)
    return nearestHue((if (isRtl) 1 - place else place) * 360)
}

private fun nearestHue(degrees: Float): Int = HUES.minBy { abs(it - degrees) }

private val KNOB = 13.dp

/** A list and a banner in the colours [chosen], on their background, as on the TV; there to be looked at alone. */
@Composable
internal fun ColorsPreview(chosen: ChosenColors) {
    val accent = remember(chosen.accent) { chosen.drawnAccent }
    val programme = stringResource(Res.string.settings_colors_preview_programme)
    Column(Modifier.widthIn(max = 360.dp).fillMaxWidth().background(chosen.background.color, ROUND).border(1.dp, CadranColors.HairlineStrong, ROUND).padding(12.dp).clearAndSetSemantics {}) {
        BasicText(stringResource(Res.string.settings_colors_preview), Modifier.padding(bottom = 6.dp), style = text(13, CadranColors.TextSecondary))
        PreviewLine("11", stringResource(Res.string.settings_colors_preview_channel), programme, accent)
        PreviewLine("12", stringResource(Res.string.settings_colors_preview_other), programme, null)
        Row(
            Modifier.padding(top = 10.dp).fillMaxWidth().border(1.dp, accent, RoundedCornerShape(topStart = 34.dp, bottomStart = 34.dp, topEnd = 8.dp, bottomEnd = 8.dp)).padding(6.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(52.dp).drawBehind {
                    val stroke = Stroke(size.width * 0.08f, cap = StrokeCap.Round)
                    val inner = Size(size.width - stroke.width * 2, size.height - stroke.width * 2)
                    drawArc(CadranColors.Hairline, 0f, 360f, useCenter = false, Offset(stroke.width, stroke.width), inner, style = stroke)
                    drawArc(accent, -90f, 218f, useCenter = false, Offset(stroke.width, stroke.width), inner, style = stroke)
                },
                Alignment.Center,
            ) { BasicText("11", style = text(16, CadranColors.Text, FontWeight.ExtraBold), maxLines = 1) }
            Column(Modifier.weight(1f)) {
                BasicText(stringResource(Res.string.settings_colors_preview_channel), style = text(12, accent, FontWeight.Bold))
                BasicText(programme, style = text(15, CadranColors.Text, FontWeight.Bold))
            }
        }
    }
}

/** The one that is chosen in [accent], when there is one. */
@Composable
private fun PreviewLine(number: String, channel: String, programme: String, accent: Color?) = Row(
    Modifier.fillMaxWidth().heightIn(min = 34.dp)
        .then(if (accent != null) Modifier.background(CadranColors.SurfaceActive, ROUND).border(1.dp, accent, ROUND) else Modifier).padding(horizontal = 8.dp, vertical = 4.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    BasicText(number, style = text(14, accent ?: CadranColors.TextSecondary, FontWeight.Bold), maxLines = 1)
    BasicText(channel, Modifier.weight(1f), style = text(14, CadranColors.Text))
    BasicText(programme, Modifier.weight(1f), style = text(12, CadranColors.TextSecondary))
}
