package io.github.zimbrel.qorvel.ui.reminders

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_watch
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.reminder_due
import io.github.zimbrel.qorvel.resources.reminder_ignore
import io.github.zimbrel.qorvel.resources.reminder_instead_of
import io.github.zimbrel.qorvel.resources.reminder_not_there
import io.github.zimbrel.qorvel.resources.reminder_was_at
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.guide.title
import io.github.zimbrel.qorvel.ui.lineOf
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.numbered
import io.github.zimbrel.qorvel.ui.providerName
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.stringResource

/** What was told of the reminders since the app was opened, each for [toldFor] at most and answered after [readyAfter]: a touch
 * meant for the screen under it, just as it comes, is not an answer. Held by the screen around them. */
@Stable
class ToldReminders(private val toldFor: Duration = 1.minutes, internal val readyAfter: Duration = 700.milliseconds) {
    /** The id of the one that shows now, null without one. */
    internal var telling by mutableStateOf<String?>(null)

    /** Whether one shows now, read as a state. */
    val isTelling: Boolean get() = telling != null

    /** Those not to be told again: answered, or told for their time without an answer. */
    private var over by mutableStateOf(emptySet<String>())

    /** How long each was told so far. */
    private val told = mutableMapOf<String, Duration>()

    internal fun isOver(reminder: ShownReminder): Boolean = reminder.id in over

    internal fun end(reminder: ShownReminder) {
        over = over + reminder.id
    }

    /** Counts the time [reminder] is told, up to [toldFor]. Cancelled, it goes on from there the next time. */
    internal suspend fun countDown(reminder: ShownReminder) {
        while (true) {
            val time = told[reminder.id] ?: Duration.ZERO
            if (time >= toldFor) return end(reminder)
            val step = minOf(STEP, toldFor - time)
            delay(step)
            told[reminder.id] = time + step
        }
    }
}

/**
 * Tells over any screen what the reminders of [source] are due for, one at a time: to be shown while the app is in front, and only then.
 * Both answers take the reminder off. Without one the banner goes after a minute, or with the programme if that comes first, and is not
 * told again while the app is open. The screen under it stays in use.
 *
 * A channel is told only if the list of the profile has it: one that is hidden, or adult, is not to be named.
 *
 * @param list that list, read for a reminder alone, with what every source shows: one may come after the others.
 * @param live the channel whose live plays, null without one: what it is due for needs no telling.
 */
@Composable
fun DueReminders(source: ReminderSource, held: ToldReminders, list: () -> Flow<EffectiveList?>, live: Channel?, onWatch: (Channel, group: List<Channel>) -> Unit, modifier: Modifier = Modifier) {
    val due by produceState(emptyList<ShownReminder>(), source) { source.due.collect { value = it } }
    val isReading = due.isNotEmpty()
    val read by produceState<EffectiveList?>(null, isReading) { if (isReading) list().collect { value = it } else value = null }
    val shown = read ?: return
    val told = due.firstOrNull { shown.lineOf(it.channel) != null && !held.isOver(it) } ?: return
    val line = shown.lineOf(told.channel) ?: return
    val answer = {
        held.end(told)
        source.remove(listOf(told))
    }
    key(told.id) {
        if (line == shown.lineOf(live) && (told.state == ReminderState.KEPT || told.state == ReminderState.MOVED)) {
            LaunchedEffect(Unit) { answer() }
        } else {
            LaunchedEffect(Unit) { held.countDown(told) }
            DisposableEffect(Unit) {
                held.telling = told.id
                onDispose { held.telling = null }
            }
            Banner(
                told, shown.channels[line], held.readyAfter,
                onWatch = { answer(); onWatch(line, shown.groups.firstOrNull { line in it.channels }?.channels ?: listOf(line)) },
                onIgnore = { answer() }, modifier,
            )
        }
    }
}

@Composable
private fun Banner(reminder: ShownReminder, details: EffectiveChannel?, readyAfter: Duration, onWatch: () -> Unit, onIgnore: () -> Unit, modifier: Modifier) = BoxWithConstraints(modifier.fillMaxSize(), Alignment.TopCenter) {
    var isReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(readyAfter)
        isReady = true
    }
    val accent = LocalUiAppColors.current.accent
    val shape = RoundedCornerShape(14.dp)
    val formats = LocalUiFormats.current
    Column(
        Modifier.padding(10.dp).widthIn(max = 520.dp).fillMaxWidth().heightIn(max = maxHeight * 0.85f).background(CadranColors.Banner, shape).border(1.dp, accent, shape)
            .pointerInput(Unit) { detectTapGestures { } }.padding(16.dp),
    ) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(3.dp)) {
            BasicText(stringResource(Res.string.reminder_due), style = text(13, accent, FontWeight.Bold))
            BasicText(providerName(reminder.title ?: stringResource(Res.string.list_no_title)), style = text(19, CadranColors.Text, FontWeight.ExtraBold), maxLines = 3, overflow = TextOverflow.Ellipsis)
            BasicText("${formats.time(reminder.start)} – ${formats.time(reminder.stop)} · ${details.numberedTitle()}", style = text(14, CadranColors.TextSecondary))
            reminder.change()?.let { BasicText(providerName(it), style = text(14, accent)) }
        }
        FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(8.dp)) {
            GuideButton(stringResource(Res.string.guide_watch), isMain = true) { if (isReady) onWatch() }
            GuideButton(stringResource(Res.string.reminder_ignore), isMain = false) { if (isReady) onIgnore() }
        }
    }
}

/** The channel by its number, whether the list shows it or not, and its name, as on the TV. */
internal fun EffectiveChannel?.numberedTitle(): String = title().numbered(this?.number ?: 0, isShown = true)

/** What the guide changed since it was set, null for nothing. */
@Composable
private fun ShownReminder.change(): String? = when (state) {
    ReminderState.KEPT -> null
    ReminderState.MOVED -> stringResource(Res.string.reminder_was_at, LocalUiFormats.current.time(wantedStart))
    ReminderState.REPLACED -> stringResource(Res.string.reminder_instead_of, wantedTitle.orEmpty())
    ReminderState.GONE -> stringResource(Res.string.reminder_not_there)
}

private val STEP = 1.seconds
