package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp

/** Says that a programme has a reminder. Drawn, as [ReplaySign]. */
@Composable
internal fun ReminderSign(color: Color, size: Dp, modifier: Modifier = Modifier) = ReminderSign({ color }, size, modifier)

/** [color] is read when it draws: one that changes composes nothing. */
@Composable
internal fun ReminderSign(color: () -> Color, size: Dp, modifier: Modifier = Modifier) =
    Spacer(modifier.testTag(REMINDER_SIGN_TAG).size(size).drawBehind { drawBell(color()) })

/** A bell: its handle, its body down to the rim, its clapper. Filled, to be told at this size. */
private fun DrawScope.drawBell(color: Color) {
    val (w, h) = size
    drawCircle(color, w * 0.09f, Offset(w * 0.5f, h * 0.08f))
    drawPath(
        Path().apply {
            moveTo(w * 0.16f, h * 0.72f)
            lineTo(w * 0.22f, h * 0.42f)
            cubicTo(w * 0.24f, h * 0.02f, w * 0.76f, h * 0.02f, w * 0.78f, h * 0.42f)
            lineTo(w * 0.84f, h * 0.72f)
            close()
        },
        color,
    )
    drawRoundRect(color, Offset(w * 0.04f, h * 0.68f), Size(w * 0.92f, h * 0.12f), CornerRadius(h * 0.06f))
    drawArc(color, startAngle = 0f, sweepAngle = 180f, useCenter = true, Offset(w * 0.36f, h * 0.76f), Size(w * 0.28f, h * 0.24f))
}

internal const val REMINDER_SIGN_TAG = "reminder-sign"
