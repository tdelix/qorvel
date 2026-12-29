package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.interface_go_back_touch
import io.github.zimbrel.qorvel.resources.interface_go_back_tv
import io.github.zimbrel.qorvel.resources.interface_keep
import io.github.zimbrel.qorvel.resources.interface_keep_left_touch
import io.github.zimbrel.qorvel.resources.interface_keep_left_tv
import io.github.zimbrel.qorvel.resources.interface_keep_seconds
import io.github.zimbrel.qorvel.resources.interface_keep_title
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Whether the interface just opened is kept, or [before] comes back, which it does without an answer in time. It belongs to the application: a screen
 * made anew finds it as it was, and the time goes on with no screen at all.
 *
 * @param elapsed the time since the device started, sleep included; never its hour, which may be changed.
 * @param onEnd told once, whether the interface is kept.
 */
class InterfaceQuestion(val before: AppInterface, private val elapsed: () -> Duration, private val scope: CoroutineScope, private val onEnd: (isKept: Boolean) -> Unit) {
    /** The seconds left, the one under way included. */
    var left by mutableIntStateOf(SECONDS)
        private set

    /** Whether there is no answer yet. */
    var isOpen by mutableStateOf(true)
        private set

    private var count: Job? = null

    /** It is on the screen: the time starts with the first one that shows it. */
    fun shown() {
        if (count != null || !isOpen) return
        val from = elapsed()
        count = scope.launch {
            while (true) {
                val rest = (from - elapsed()).inWholeMilliseconds + SECONDS * 1_000L
                if (rest <= 0) break
                left = ((rest + 999) / 1_000).toInt()
                delay((rest % 1_000).let { if (it == 0L) 1_000 else it }.milliseconds)
            }
            answer(isKept = false)
        }
    }

    fun answer(isKept: Boolean) {
        if (!isOpen) return
        isOpen = false
        onEnd(isKept)
        count?.cancel()
    }

    /** The share of the time that is left. */
    val share: Float get() = left.toFloat() / SECONDS

    companion object {
        const val SECONDS = 15
    }
}

/** What comes back without an answer, and in how long: the [seconds] left, written by [number], in [color]. */
@Composable
fun interfaceBackIn(before: AppInterface, seconds: Int, number: (Number) -> String, color: Color): AnnotatedString {
    val time = pluralStringResource(Res.plurals.interface_keep_seconds, seconds, number(seconds))
    val said = stringResource(if (before == AppInterface.TV) Res.string.interface_keep_left_tv else Res.string.interface_keep_left_touch, time)
    return buildAnnotatedString {
        append(said)
        val at = said.indexOf(time)
        if (at >= 0) addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), at, at + time.length)
    }
}

@Composable
fun goBackTo(before: AppInterface): String = stringResource(if (before == AppInterface.TV) Res.string.interface_go_back_tv else Res.string.interface_go_back_touch)

/** The time left, shortening: the text beside it says it to the voice. */
@Composable
fun TimeLeft(share: Float, color: Color, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(4.dp).background(CadranColors.HairlineStrong, RoundedCornerShape(2.dp))) {
    Box(Modifier.fillMaxWidth(share).fillMaxHeight().background(color, RoundedCornerShape(2.dp)))
}

/** [question] over the screens of the phone and the tablet, which take no touch meanwhile; Back is « go back ». */
@Composable
fun KeepInterface(question: InterfaceQuestion) = Dialog({ question.answer(isKept = false) }, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
    KeepInterfacePanel(question)
    LaunchedEffect(question) {
        withFrameNanos {}
        question.shown()
    }
}

@Composable
internal fun KeepInterfacePanel(question: InterfaceQuestion) = Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.Center) {
    val accent = LocalUiAppColors.current.accent
    val number: (Number) -> String = LocalUiFormats.current::number
    val keep = remember { FocusRequester() }
    val title = stringResource(Res.string.interface_keep_title)
    // Said once as it comes: the seconds would be read again each time they change.
    val first = remember { question.left }
    val said = interfaceBackIn(question.before, first, number, accent).text
    Column(
        Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, RoundedCornerShape(16.dp)).semantics { paneTitle = "$title $said" }
            .verticalScroll(rememberScrollState()).padding(20.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        BasicText(title, style = text(19, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })
        BasicText(interfaceBackIn(question.before, question.left, number, accent), style = text(15, CadranColors.Text))
        TimeLeft(question.share, accent)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SeenUnderTheKeys(Modifier.focusRequester(keep)) { GuideButton(stringResource(Res.string.interface_keep), isMain = true) { question.answer(isKept = true) } }
            SeenUnderTheKeys { GuideButton(goBackTo(question.before), isMain = false) { question.answer(isKept = false) } }
        }
    }
    // Taken by the keys alone: a TV may try this interface too, with its remote.
    LaunchedEffect(Unit) { keep.requestFocus() }
}

/** [button], outlined while the keys are on it. */
@Composable
internal fun SeenUnderTheKeys(modifier: Modifier = Modifier, button: @Composable () -> Unit) {
    var isUnder by remember { mutableStateOf(false) }
    Box(modifier.onFocusChanged { isUnder = it.hasFocus }.border(2.dp, if (isUnder) CadranColors.Text else Color.Transparent, RoundedCornerShape(13.dp)).padding(3.dp)) { button() }
}
