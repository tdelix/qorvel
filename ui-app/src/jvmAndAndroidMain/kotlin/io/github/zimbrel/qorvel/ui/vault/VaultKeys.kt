package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.vault.wordsStartingWith
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_check_erase
import io.github.zimbrel.qorvel.resources.vault_word_place
import io.github.zimbrel.qorvel.resources.vault_words_help
import io.github.zimbrel.qorvel.resources.vault_words_one_by_one
import io.github.zimbrel.qorvel.resources.vault_words_paste
import io.github.zimbrel.qorvel.resources.vault_words_try
import io.github.zimbrel.qorvel.resources.vault_words_wrong
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.BackupWork
import io.github.zimbrel.qorvel.tv.vault.TypedWords
import io.github.zimbrel.qorvel.ui.LocalSecretClipboard
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import io.github.zimbrel.qorvel.ui.settings.ROUND
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The 24 words, one after the other. They are typed on the letters of the screen, not on the keyboard of the device: that one may be anybody's, learn what is
 * typed and send it. The keys of a computer, which learn nothing, type them too, and Enter takes the only word left. Whoever has them in a password manager pastes
 * them all.
 */
@Composable
internal fun WordsTyping(words: TypedWords, work: BackupWork, onChoose: (String) -> Unit, onPaste: (String) -> Unit) {
    val letters = words.letters
    val found = remember(letters) { wordsStartingWith(letters) }
    val paste = rememberPaste(onPaste)
    TypedKeys(
        turn = words.place, onErase = words::erase, onEnter = { found.singleOrNull()?.let(onChoose) },
        onCharacter = { character -> character.lowercaseChar().takeIf { it in 'a'..'z' }?.let(words::type) },
        onPaste = paste,
    ) {
        WhatIsSaid(work)
        paste?.let { PasteButton(isMain = !words.isStarted, it) }
        BasicText(stringResource(Res.string.vault_check_ask, words.place), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
        BasicText(stringResource(Res.string.vault_word_place, words.place, TypedWords.COUNT), style = text(13, CadranColors.TextSecondary))
        GivenWords(words)
        WordSoFar(letters, found, words::type, onChoose, words::erase)
        Help(stringResource(Res.string.vault_words_help))
    }
}

/** Reads the clipboard, once the user asks for it; null where there is none. */
@Composable
private fun rememberPaste(onPaste: (String) -> Unit): (() -> Unit)? {
    val clipboard = LocalSecretClipboard.current ?: return null
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onPaste)
    return remember(clipboard) { { scope.launch { latest(clipboard.read().orEmpty()) } } }
}

@Composable
private fun PasteButton(isMain: Boolean, onPaste: () -> Unit) = GuideButton(stringResource(Res.string.vault_words_paste), isMain, onPaste)

/** The [letters] of a word, those of the list that are [found] by them, and the keys. */
@Composable
internal fun WordSoFar(letters: String, found: List<String>, onType: (Char) -> Unit, onChoose: (String) -> Unit, onErase: () -> Unit) {
    BasicText(letters.ifEmpty { NOTHING_TYPED }, Modifier.secret(), style = text(28, if (letters.isEmpty()) CadranColors.TextSecondary else CadranColors.Text, FontWeight.Bold))
    // Room for them from the start, on two lines where they need them: the letters under them stay in place.
    FlowRow(Modifier.heightIn(min = if (rememberWindowSizeClass().width == WidthClass.COMPACT) 104.dp else 48.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        if (letters.isNotEmpty()) found.take(SUGGESTED).forEach { word -> SecretButton(word) { onChoose(word) } }
    }
    Characters('a'..'z', leadsOn = { wordsStartingWith(letters + it).isNotEmpty() }, onType)
    GuideButton(stringResource(Res.string.vault_check_erase), isMain = false, onErase)
}

/** A mark for each of the 24, lit once it is there: the texts tell it. */
@Composable
private fun GivenWords(words: TypedWords) = Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.spacedBy(3.dp)) {
    for (place in 1..TypedWords.COUNT) {
        val color = if (words.isGiven(place)) LocalUiAppColors.current.accent else if (place == words.place) CadranColors.Text else CadranColors.HairlineStrong
        Box(Modifier.weight(1f).height(4.dp).background(color, ROUND))
    }
}

/** Whether the words that were typed show one at a time alone: a computer cannot be asked to take no picture of its screen, which others may be shown as well. */
internal val LocalHidesWords = staticCompositionLocalOf { false }

/** The 24 words as they were typed, for the one that is not as on the paper to be found; [fault] is what is wrong with them, null when that is not known. */
@Composable
internal fun WordsReview(words: TypedWords, work: BackupWork, onAttempt: () -> Unit, onPaste: (String) -> Unit, fault: String? = stringResource(Res.string.vault_words_wrong)) {
    val paste = rememberPaste(onPaste)
    val hidesWords = LocalHidesWords.current
    var seen by remember(words) { mutableStateOf<Int?>(null) }
    // For the keys that paste alone.
    TypedKeys(turn = Unit, onCharacter = {}, onErase = {}, onEnter = {}, onPaste = paste) {
        WhatIsSaid(work)
        fault?.let { Fault(it) }
        if (hidesWords) Help(stringResource(Res.string.vault_words_one_by_one))
        // By the words themselves, hidden or not: they stay in place as one is seen.
        WordRows(words.given.mapIndexed(::numbered), secretStyle(), betweenRows = 12.dp, around = SECRET_PADDING * 2) { index ->
            val isSeen = !hidesWords || seen == index
            SecretButton(numbered(index, if (isSeen) words.given[index] else HIDDEN_WORD), Modifier.weight(1f)) { if (isSeen) words.correct(index + 1) else seen = index }
        }
        Choices {
            GuideButton(stringResource(Res.string.vault_words_try), isMain = true, onAttempt)
            paste?.let { PasteButton(isMain = false, it) }
        }
    }
}

/** The keys that type the words or a short code: those that lead nowhere are pale, and stay where they are. */
@Composable
internal fun Characters(characters: Iterable<Char>, leadsOn: (Char) -> Boolean, onType: (Char) -> Unit) =
    FlowRow(Modifier.widthIn(max = KEYS_WIDTH), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
        characters.forEach { character ->
            val isPale = !leadsOn(character)
            Box(
                Modifier.size(48.dp).clip(ROUND).background(CadranColors.Surface).border(1.dp, CadranColors.Hairline, ROUND).clickable(role = Role.Button) { onType(character) }.secret(),
                Alignment.Center,
            ) { BasicText(character.uppercase(), if (isPale) Modifier.alpha(0.35f) else Modifier, style = text(17, CadranColors.Text, FontWeight.Bold)) }
        }
    }

@Composable
private fun SecretButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 48.dp).clip(ROUND).border(1.dp, CadranColors.HairlineStrong, ROUND).clickable(role = Role.Button, onClick = onClick).secret().padding(horizontal = SECRET_PADDING),
    Alignment.CenterStart,
) { BasicText(label, style = secretStyle(), maxLines = 1) }

@Composable
private fun secretStyle() = text(15, CadranColors.Text, FontWeight.Bold)

/**
 * [content], over which the keys of a computer type as well: none of the shortcuts of the app is heard meanwhile.
 *
 * @param onPaste what the keys that paste do, null where they do nothing.
 * @param turn what is typed is of another word, or of another code, once it changes: what had the focus may be gone.
 */
@Composable
internal fun TypedKeys(turn: Any, onCharacter: (Char) -> Unit, onErase: () -> Unit, onEnter: () -> Unit, onPaste: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(turn) { focus.requestFocus() }
    Column(
        Modifier.focusRequester(focus).onKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.V && (event.isCtrlPressed || event.isMetaPressed) && onPaste != null) {
                onPaste()
                return@onKeyEvent true
            }
            if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return@onKeyEvent false
            val character = event.utf16CodePoint.toChar()
            when {
                event.key == Key.Backspace -> onErase()
                event.key == Key.Enter || event.key == Key.NumPadEnter -> onEnter()
                character.isLetterOrDigit() -> onCharacter(character)
                else -> return@onKeyEvent false
            }
            true
        }.focusable(),
        Arrangement.spacedBy(12.dp), content = content,
    )
}

private const val NOTHING_TYPED = "…"

/** As long for each: how many letters it has would tell something of it. */
private const val HIDDEN_WORD = "••••"
private const val SUGGESTED = 5

/** On each side of what a button says of a word. */
private val SECRET_PADDING = 14.dp

/** Nine in a row at most, for the way from one to another to stay short. */
private val KEYS_WIDTH = 480.dp
