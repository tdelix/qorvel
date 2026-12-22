package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.vault.wordsStartingWith
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.vault_check_again
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_check_erase
import io.github.zimbrel.qorvel.resources.vault_check_help
import io.github.zimbrel.qorvel.resources.vault_check_wrong
import io.github.zimbrel.qorvel.resources.vault_new_about
import io.github.zimbrel.qorvel.resources.vault_new_failed
import io.github.zimbrel.qorvel.resources.vault_new_loss
import io.github.zimbrel.qorvel.resources.vault_new_paper
import io.github.zimbrel.qorvel.resources.vault_new_show
import io.github.zimbrel.qorvel.resources.vault_title
import io.github.zimbrel.qorvel.resources.vault_word_next
import io.github.zimbrel.qorvel.resources.vault_word_once
import io.github.zimbrel.qorvel.resources.vault_word_place
import io.github.zimbrel.qorvel.resources.vault_word_previous
import io.github.zimbrel.qorvel.resources.vault_word_written
import io.github.zimbrel.qorvel.tv.startup.drawTicks
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/** The step [flow] is at. The remote is on what goes on from there; Back and Left are the screen's. */
@Composable
internal fun NewVaultPane(flow: NewVaultFlow, onClose: () -> Unit) = when (val step = flow.step) {
    NewVaultStep.Before -> Before(flow::show)
    is NewVaultStep.Word -> Word(step.place, flow)
    is NewVaultStep.Check -> Check(step, flow)
    NewVaultStep.Failed -> Failed(onClose)
    // The screen says that there is one.
    NewVaultStep.Made -> Unit
}

@Composable
private fun Before(onShow: () -> Unit) = Lines(Modifier.padding(start = 235.dp, top = 90.dp).widthIn(max = 520.dp)) {
    Text(stringResource(Res.string.vault_title), color = CadranColors.Text, style = cadranTitle(30.sp))
    Help(stringResource(Res.string.vault_new_about))
    Text(stringResource(Res.string.vault_new_loss), color = CadranColors.Text, style = cadranText(15.sp))
    Help(stringResource(Res.string.vault_new_paper))
    Button(onShow, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_new_show)) }
}

@Composable
private fun Failed(onClose: () -> Unit) = Lines(Modifier.padding(start = 235.dp, top = 150.dp).widthIn(max = 480.dp)) {
    Text(stringResource(Res.string.vault_title), color = CadranColors.Text, style = cadranTitle(30.sp))
    Text(stringResource(Res.string.vault_new_failed), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(15.sp))
    Button(onClose, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_close)) }
}

@Composable
private fun Word(place: Int, flow: NewVaultFlow) = BesideDial(place, isLit = { it <= place }) {
    // Above the buttons for whoever has the screen read: a word is never said unless it is asked for. No other service is given it.
    Column(Modifier.semantics(mergeDescendants = true) { isSensitiveData = true }.focusable()) {
        Text(stringResource(Res.string.vault_word_place, place, flow.count), color = CadranColors.TextSecondary, style = cadranText(18.sp))
        Text(flow.wordAt(place), color = CadranColors.Text, style = cadranTitle(48.sp))
    }
    Help(stringResource(Res.string.vault_word_once))
    Buttons {
        val isLast = place == flow.count
        Button(flow::next, Modifier.focusedFirst(), colors = cadranButtonColors()) {
            Text(stringResource(if (isLast) Res.string.vault_word_written else Res.string.vault_word_next))
        }
        if (place > 1) Button({ flow.back() }, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_word_previous)) }
    }
}

/**
 * The words are typed on the letters of the screen, not on the keyboard of the device: it may be anybody's, learn what is typed and send it.
 */
@Composable
private fun Check(step: NewVaultStep.Check, flow: NewVaultFlow) = BesideDial(step.place, isLit = { it in step.asked.take(step.given.size) }) {
    val letters = remember { FocusRequester() }
    val only = remember { FocusRequester() }
    val found = remember(step.letters) { wordsStartingWith(step.letters) }
    LaunchedEffect(step.asked, step.given.size) { letters.requestFocus() }
    LaunchedEffect(found) { if (found.size == 1) only.requestFocus() }

    Text(stringResource(Res.string.vault_check_ask, step.place), color = CadranColors.TextSecondary, style = cadranText(18.sp))
    Text(
        step.letters.ifEmpty { NOTHING_TYPED }, Modifier.semantics { isSensitiveData = true },
        color = if (step.letters.isEmpty()) CadranColors.TextSecondary else CadranColors.Text, style = cadranTitle(30.sp),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ('a'..'z').chunked(LETTERS_IN_A_ROW).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { letter -> Letter(letter, step.letters, { flow.type(letter) }, if (letter == 'a') Modifier.focusRequester(letters) else Modifier) }
            }
        }
    }
    // Room for them from the start, for what is under them to stay in place.
    Row(Modifier.heightIn(min = 40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        found.take(SUGGESTED).forEachIndexed { index, word ->
            Button({ flow.choose(word) }, (if (index == 0) Modifier.focusRequester(only) else Modifier).semantics { isSensitiveData = true }, contentPadding = TIGHT, colors = cadranButtonColors()) {
                Text(word, maxLines = 1)
            }
        }
    }
    Buttons {
        Button(flow::erase, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_check_erase)) }
        Button(flow::showAgain, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_check_again)) }
    }
    if (step.wasWrong) {
        Text(stringResource(Res.string.vault_check_wrong), Modifier.said(), color = MaterialTheme.colorScheme.error, style = cadranText(13.sp))
    } else {
        Help(stringResource(Res.string.vault_check_help), size = 13)
    }
}

/** It stays in reach of the remote when no word goes on with it: the letters would move under it otherwise. */
@Composable
private fun Letter(letter: Char, before: String, onType: () -> Unit, modifier: Modifier) {
    val leadsOn = remember(before) { wordsStartingWith(before + letter).isNotEmpty() }
    Button(onType, modifier.size(LETTER_WIDTH, LETTER_HEIGHT).alpha(if (leadsOn) 1f else 0.35f), contentPadding = PaddingValues(0.dp), colors = cadranButtonColors()) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text(letter.uppercase(), style = cadranText(15.sp)) }
    }
}

/** [content] next to the dial, which has the number of a word in its middle and one tick for each of the 24. */
@Composable
private fun BesideDial(place: Int, isLit: (place: Int) -> Boolean, content: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.padding(start = 64.dp, top = 70.dp, end = 24.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
        // Told by the texts beside it.
        Box(Modifier.padding(top = 40.dp).size(220.dp).drawBehind { drawTicks { isLit(it + 1) } }.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Text("$place", color = CadranColors.Text, style = cadranTitle(44.sp))
        }
        Lines(Modifier.fillMaxHeight().widthIn(max = 560.dp), content)
    }
}

@Composable
private fun Lines(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(content: @Composable RowScope.() -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Help(text: String, size: Int = 15) = Text(text, color = CadranColors.TextSecondary, style = cadranText(size.sp))

private fun Modifier.said() = semantics { liveRegion = LiveRegionMode.Polite }

/** Has the remote as it comes. */
@Composable
private fun Modifier.focusedFirst(): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    return focusRequester(focus)
}

private const val NOTHING_TYPED = "…"
private const val LETTERS_IN_A_ROW = 9
private const val SUGGESTED = 5
private val LETTER_WIDTH = 46.dp
private val LETTER_HEIGHT = 34.dp
private val TIGHT = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
