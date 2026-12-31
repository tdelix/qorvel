package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.vault.WordsForPin
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt
import io.github.zimbrel.qorvel.core.vault.WordsForPinState
import io.github.zimbrel.qorvel.core.vault.wordsPasted
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_keys
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_part
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_removed
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_unreadable
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_wrong
import io.github.zimbrel.qorvel.resources.pin_wait
import io.github.zimbrel.qorvel.resources.vault_words_not_pasted
import io.github.zimbrel.qorvel.tv.profiles.PinWords
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** The words of the vault as the window of a forgotten PIN has them: [screen] asks for them, and [setPin] writes the PIN that they give. */
suspend fun WordsForPin.asPinWords(setPin: suspend (Pin, WordsPass) -> Boolean, screen: @Composable (onRight: (WordsPass) -> Unit, onClose: () -> Unit) -> Unit): PinWords = when (state()) {
    WordsForPinState.NO_VAULT -> PinWords.NoVault
    WordsForPinState.ASKED -> PinWords.Asked(screen, setPin)
    WordsForPinState.UNREADABLE -> PinWords.Unreadable
    WordsForPinState.KEYS_NOT_KEPT -> PinWords.KeysNotKept
    WordsForPinState.REMOVED -> PinWords.Removed
    WordsForPinState.IN_PART -> PinWords.InPart
}

/**
 * The 24 words typed in place of a forgotten PIN: in memory alone, until [close]. [look] says whether they are those of the vault, and [waitLeft] how long none are taken; [onRight] gets what they
 * give.
 */
@Stable
class PinWordsFlow(
    private val scope: CoroutineScope,
    private val look: suspend (typed: String) -> WordsForPinAttempt,
    val waitLeft: suspend () -> Duration,
    private val onRight: (WordsPass) -> Unit,
) {
    val work = BackupWork(scope)
    val words = TypedWords()

    /** How long none are taken, zero when they are. */
    var wait by mutableStateOf(Duration.ZERO)
        internal set

    /** The last ones that were looked at were not the right ones, whatever of them was wrong. */
    var isWrong by mutableStateOf(false)
        private set

    /** One of them was typed again. */
    var isCorrected by mutableStateOf(false)
        private set
    private var isClosed = false

    fun choose(word: String) {
        if (work.isBusy) return
        work.said = emptyList()
        val isFirstTime = words.given.size < TypedWords.COUNT
        words.choose(word)
        isCorrected = !isFirstTime
        // Once they were refused, others may have to be corrected as well: each time costs a try.
        if (isFirstTime && words.isComplete) attempt()
    }

    /** What is not 24 words is told, and costs no try. */
    fun paste(pasted: String) {
        if (work.isBusy) return
        val all = wordsPasted(pasted)
        if (all == null) {
            work.said = listOf(Said(Res.string.vault_words_not_pasted))
            return
        }
        words.replace(all)
        isCorrected = false
        attempt()
    }

    fun attempt() {
        if (work.isBusy || !words.isComplete) return
        val typed = words.given.joinToString(" ")
        work.start {
            val end = look(typed)
            if (isClosed) return@start emptyList()
            isWrong = end is WordsForPinAttempt.Wrong
            when (end) {
                is WordsForPinAttempt.Right -> {
                    words.clear()
                    onRight(end.pass)
                }
                is WordsForPinAttempt.Wrong -> wait = end.wait
                is WordsForPinAttempt.Waiting -> wait = end.left
                is WordsForPinAttempt.NotAsked -> {
                    // There is nothing to correct in them.
                    words.clear()
                    return@start listOf(Said(end.state.why()))
                }
            }
            emptyList()
        }
    }

    private fun WordsForPinState.why() = when (this) {
        WordsForPinState.REMOVED -> Res.string.pin_forgotten_words_removed
        WordsForPinState.IN_PART -> Res.string.pin_forgotten_words_part
        WordsForPinState.KEYS_NOT_KEPT -> Res.string.pin_forgotten_words_keys
        else -> Res.string.pin_forgotten_words_unreadable
    }

    /** Undoes what was typed last; false when there is nothing to undo, or once all were given. */
    fun back(): Boolean = !work.isBusy && words.back()

    /** Whoever comes back may be somebody else: nothing of them stays, and what is being looked at gives nothing. */
    fun close() {
        isClosed = true
        words.clear()
        work.stop()
        work.leave()
    }

    /** Never the words. */
    override fun toString(): String = "PinWordsFlow(hidden)"
}

/** What keeps the words of [flow] from giving a PIN, null while nothing does. Its wait is followed for as long as this is there. */
@Composable
fun refusalOf(flow: PinWordsFlow): String? {
    LaunchedEffect(flow) { flow.wait = flow.waitLeft() }
    LaunchedEffect(flow, flow.wait > Duration.ZERO) {
        while (flow.wait > Duration.ZERO) {
            // Until what shows changes. The device tells the rest, which may have slept meanwhile.
            delay((flow.wait.inWholeMilliseconds % 1.minutes.inWholeMilliseconds).milliseconds.takeIf { it > Duration.ZERO } ?: 1.minutes)
            flow.wait = flow.waitLeft()
        }
    }
    return when {
        // Rounded up, for it to be told again each minute and no more.
        flow.wait > Duration.ZERO -> stringResource(Res.string.pin_wait, (flow.wait + 1.minutes - 1.milliseconds).inWholeMinutes.toInt())
        flow.isWrong && flow.words.isComplete -> stringResource(Res.string.pin_forgotten_words_wrong)
        else -> null
    }
}
