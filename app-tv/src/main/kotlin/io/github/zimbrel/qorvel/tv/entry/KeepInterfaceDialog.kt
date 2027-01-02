package io.github.zimbrel.qorvel.tv.entry

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.interface_keep
import io.github.zimbrel.qorvel.resources.interface_keep_title
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.ui.InterfaceQuestion
import io.github.zimbrel.qorvel.ui.TimeLeft
import io.github.zimbrel.qorvel.ui.goBackTo
import io.github.zimbrel.qorvel.ui.interfaceBackIn
import org.jetbrains.compose.resources.stringResource

/** [question] on the screen of the TV, the remote on « keep »; Back is « go back ». The buttons answer a finger too, on a device that has a touch screen. */
@Composable
internal fun KeepInterfaceDialog(question: InterfaceQuestion) {
    val title = stringResource(Res.string.interface_keep_title)
    val accent = MaterialTheme.colorScheme.primary
    val number: (Number) -> String = LocalFormats.current::number
    // Said once as it comes: the seconds would be read again each time they change.
    val first = remember { question.left }
    val said = interfaceBackIn(question.before, first, number, accent).text
    CadranDialog({ question.answer(isKept = false) }, Modifier.asking(title, said), closesOnLeft = false) {
        val keep = remember { FocusRequester() }
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(interfaceBackIn(question.before, question.left, number, accent), style = MaterialTheme.typography.bodyLarge)
        TimeLeft(question.share, accent)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val onKeep = { question.answer(isKept = true) }
            val onGoBack = { question.answer(isKept = false) }
            Button(onKeep, Modifier.focusRequester(keep).touched(onKeep), colors = cadranButtonColors()) { Text(stringResource(Res.string.interface_keep)) }
            Button(onGoBack, Modifier.touched(onGoBack), colors = cadranButtonColors()) { Text(goBackTo(question.before)) }
        }
        LaunchedEffect(question) {
            keep.requestFocus()
            withFrameNanos {}
            question.shown()
        }
    }
}

/** For a button that a finger is to press too: those of the TV hear the remote and the voice alone. */
internal fun Modifier.touched(onTouch: () -> Unit): Modifier = pointerInput(onTouch) { detectTapGestures { onTouch() } }
