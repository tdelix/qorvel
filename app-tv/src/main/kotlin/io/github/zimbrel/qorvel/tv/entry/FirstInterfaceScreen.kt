package io.github.zimbrel.qorvel.tv.entry

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.interface_first_later
import io.github.zimbrel.qorvel.resources.interface_first_title
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.ui.settings.about
import io.github.zimbrel.qorvel.ui.settings.title
import org.jetbrains.compose.resources.stringResource

/**
 * Which interface this device has, asked once of its user where nothing else tells. The remote starts on the TV; a finger answers as well. Nothing
 * of the app is open yet: its texts are in the language of the device, its colours are those of the app.
 */
@Composable
internal fun FirstInterfaceScreen(onAnswer: (AppInterface) -> Unit) {
    val title = stringResource(Res.string.interface_first_title)
    val onTv = remember { FocusRequester() }
    val shape = RoundedCornerShape(CadranRadius.Card)
    Box(Modifier.fillMaxSize().safeDrawingPadding().asking(title), Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(24.dp), Alignment.CenterHorizontally) {
            Text(title, Modifier.semantics { heading() }, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineMedium)
            Alike(24.dp, atLeast = 300.dp, atMost = 380.dp) {
                AppInterface.entries.forEach { its ->
                    val onChoose = { onAnswer(its) }
                    Button(
                        onChoose, (if (its == AppInterface.TV) Modifier.focusRequester(onTv) else Modifier).touched(onChoose),
                        colors = cadranButtonColors(), shape = ButtonDefaults.shape(shape), contentPadding = PaddingValues(20.dp),
                        // Under the remote, it would no longer be as high as the other one, nor as far from what is around.
                        scale = ButtonDefaults.scale(focusedScale = 1f),
                        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface), shape = shape)),
                    ) {
                        Column(Modifier.fillMaxWidth().heightIn(min = 72.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                            Text(stringResource(its.title), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(its.about), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
            Text(stringResource(Res.string.interface_first_later), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        }
    }
    LaunchedEffect(Unit) { onTv.requestFocus() }
}

/**
 * What [content] holds, all as wide as the widest asks for within [atLeast] and [atMost], and as high as the highest: side by side where there is
 * room for it, one under another otherwise, [gap] apart.
 */
@Composable
private fun Alike(gap: Dp, atLeast: Dp, atMost: Dp, content: @Composable () -> Unit) = Layout(content) { measurables, constraints ->
    val width = measurables.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) }.coerceIn(atLeast.roundToPx(), atMost.roundToPx()).coerceAtMost(constraints.maxWidth)
    val height = measurables.maxOf { it.minIntrinsicHeight(width) }
    val placeables = measurables.map { it.measure(Constraints.fixed(width, height)) }
    val between = gap.roundToPx()
    val row = width * placeables.size + between * (placeables.size - 1)
    if (row <= constraints.maxWidth) {
        layout(row, height) { placeables.forEachIndexed { index, it -> it.placeRelative(index * (width + between), 0) } }
    } else {
        layout(width, height * placeables.size + between * (placeables.size - 1)) { placeables.forEachIndexed { index, it -> it.placeRelative(0, index * (height + between)) } }
    }
}
