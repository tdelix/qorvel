package io.github.zimbrel.qorvel.tv.reminders

import android.view.Gravity
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_watch
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.reminder_due
import io.github.zimbrel.qorvel.resources.reminder_ignore
import io.github.zimbrel.qorvel.resources.reminder_instead_of
import io.github.zimbrel.qorvel.resources.reminder_not_there
import io.github.zimbrel.qorvel.resources.reminder_was_at
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.guide.hours
import io.github.zimbrel.qorvel.tv.remote.LongBackThroughDialog
import io.github.zimbrel.qorvel.tv.remote.TouchedThrough
import io.github.zimbrel.qorvel.tv.live.bannerHeight
import io.github.zimbrel.qorvel.tv.ui.InDeviceDensity
import io.github.zimbrel.qorvel.tv.ui.ReducedByMargin
import io.github.zimbrel.qorvel.tv.ui.inScreenMargin
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.rememberNow
import io.github.zimbrel.qorvel.tv.ui.rememberStepBackPast
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What the screens of the channels and the reminders that show over them tell each other. */
@Stable
internal class RemindedScreens {
    /** The list they show, null without one. */
    var lists by mutableStateOf<ChannelLists?>(null)

    /** The channel whose live plays. */
    var live by mutableStateOf<Channel?>(null)

    /** The channel of a reminder, for them to play it and forget it. */
    var wanted by mutableStateOf<Channel?>(null)

    /** Whether a reminder is told: nothing else is to show over the screens meanwhile. */
    var isTelling by mutableStateOf(false)
        internal set

    /** Those that were told for their time and that nobody answered, not to be told again while the app is open. */
    private var unanswered by mutableStateOf(emptySet<String>())

    /** How long each was told so far. */
    private val told = mutableMapOf<String, Duration>()

    fun isUnanswered(reminder: ShownReminder): Boolean = reminder.id in unanswered

    /** Counts the time [reminder] is told, up to [TOLD_FOR]. Cancelled, it goes on from there the next time. */
    suspend fun countDown(reminder: ShownReminder) {
        while (true) {
            val time = told[reminder.id] ?: Duration.ZERO
            if (time >= TOLD_FOR) break
            delay(STEP)
            told[reminder.id] = time + STEP
        }
        unanswered = unanswered + reminder.id
    }
}

/**
 * Tells over any screen what the reminders of [source] are due for, one at a time, as long as the app is in front. Both answers take the
 * reminder off. Without one the banner goes after [TOLD_FOR], or with the programme if that comes first; the reminder stays until its
 * programme is over, and is not told again while the app is open.
 *
 * A channel is told only if a list of the profile has it, whatever its source: one that is hidden, or locked, is not to be named. That list may come after the first one.
 *
 * @param readLists follows those lists where [screens] show none; null to wait for them.
 */
@Composable
internal fun DueReminders(source: ReminderSource, clock: Clock, screens: RemindedScreens, readLists: (() -> Flow<ChannelLists>)?, onWatch: (Channel) -> Unit) {
    val language = LocalConfiguration.current.locales[0].toLanguageTag()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val due by produceState(emptyList<ShownReminder>(), source, language, lifecycle) {
        lifecycle.inFront().collectLatest { if (it) source.due(language).collect { read -> value = read } else value = emptyList() }
    }
    // Read for a reminder alone: it may be long.
    val isReading = due.isNotEmpty() && screens.lists == null && readLists != null
    val read by produceState<ChannelLists?>(null, isReading) { if (isReading) readLists?.invoke()?.collect { value = it } else value = null }
    val lists = screens.lists ?: read ?: return
    // Until the database says so: its banner would come back meanwhile.
    var answered by remember(source) { mutableStateOf(emptySet<String>()) }
    val told = due.firstOrNull { lists.lineAnywhere(it.channel) != null && it.id !in answered && !screens.isUnanswered(it) } ?: return
    // Another quality may lead the line since the reminder was set.
    val line = lists.lineAnywhere(told.channel) ?: return
    val details = lists.everywhere[line] ?: return
    val answer = {
        answered = answered + told.id
        source.remove(listOf(told))
    }
    key(told.id) {
        val isWatched = line == screens.live?.let(lists::lineAnywhere) && (told.state == ReminderState.KEPT || told.state == ReminderState.MOVED)
        if (isWatched) {
            LaunchedEffect(Unit) { answer() }
        } else {
            // The time away from the app is not of it.
            LaunchedEffect(lifecycle) { lifecycle.inFront().collectLatest { if (it) screens.countDown(told) } }
            DisposableEffect(screens) {
                screens.isTelling = true
                onDispose { screens.isTelling = false }
            }
            Banner(told, details, clock, onWatch = { answer(); onWatch(line) }, onIgnore = { answer() })
        }
    }
}

/** In a window of its own, which has the remote: the screen under it stays as it is, and what plays goes on in full light. */
@Composable
private fun Banner(reminder: ShownReminder, details: EffectiveChannel, clock: Clock, onWatch: () -> Unit, onIgnore: () -> Unit) {
    // A key pressed for the screen under it, just as it comes, is not an answer.
    var isReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(READY_AFTER)
        isReady = true
    }
    InDeviceDensity {
        Dialog({ if (isReady) onIgnore() }, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {
                window?.setDimAmount(0f)
                window?.setGravity(Gravity.TOP)
            }
            TouchedThrough(window)
            LongBackThroughDialog(window, isEnabled = isReady, onClose = onIgnore)
            val stepBack = rememberStepBackPast { if (isReady) onIgnore() }
            ReducedByMargin {
                val shape = RoundedCornerShape(CadranRadius.Card)
                val accent = MaterialTheme.colorScheme.primary
                // Over the picture, above the banner, which it must not cover: what does not fit is read on with Up and Down.
                val scroll = rememberScrollState()
                val step = with(LocalDensity.current) { 36.dp.toPx() }
                val room = (LocalConfiguration.current.screenHeightDp * 0.92f).dp - bannerHeight() - 36.dp
                WithBoundedText {
                    Surface(
                        Modifier.inScreenMargin().padding(top = 24.dp).width(WIDTH).heightIn(max = room).border(1.dp, accent, shape).testTag(REMINDER_TAG)
                            .onPreviewKeyEvent { event ->
                                val isVertical = event.key == Key.DirectionUp || event.key == Key.DirectionDown
                                if (isVertical && scroll.maxValue > 0) {
                                    if (event.type == KeyEventType.KeyDown) scroll.dispatchRawDelta(if (event.key == Key.DirectionDown) step else -step)
                                }
                                isVertical && scroll.maxValue > 0
                            }
                            .onKeyEvent(stepBack::onKey),
                        shape = shape,
                        colors = SurfaceDefaults.colors(containerColor = CadranColors.Banner, contentColor = CadranColors.Text),
                    ) {
                        Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll).semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(3.dp)) {
                                Text(stringResource(Res.string.reminder_due), color = accent, style = cadranText(12.sp), maxLines = 1)
                                Text(reminder.title ?: stringResource(Res.string.list_no_title), style = cadranTitle(24.sp))
                                val hours = LocalFormats.current.hours(ListedProgramme(reminder.start, reminder.stop, reminder.title), rememberNow(clock))
                                Text("$hours$SEPARATOR${details.number} · ${details.name}", color = CadranColors.TextSecondary, style = cadranText(13.sp))
                                reminder.change()?.let { Text(it, color = accent, style = cadranText(13.sp)) }
                            }
                            val first = remember { FocusRequester() }
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Button({ if (isReady) onWatch() }, Modifier.focusRequester(first), colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_watch)) }
                                Button({ if (isReady) onIgnore() }, colors = cadranButtonColors()) { Text(stringResource(Res.string.reminder_ignore)) }
                            }
                            LaunchedEffect(Unit) { first.requestFocus() }
                        }
                    }
                }
            }
        }
    }
}

/** What the guide changed since it was set, null for nothing. */
@Composable
private fun ShownReminder.change(): String? = when (state) {
    ReminderState.KEPT -> null
    ReminderState.MOVED -> stringResource(Res.string.reminder_was_at, LocalFormats.current.time(wantedStart))
    ReminderState.REPLACED -> stringResource(Res.string.reminder_instead_of, wantedTitle.orEmpty())
    ReminderState.GONE -> stringResource(Res.string.reminder_not_there)
}

private val READY_AFTER = 700.milliseconds
private val TOLD_FOR = 1.minutes
private val STEP = 1.seconds
private val WIDTH = 520.dp

internal const val REMINDER_TAG = "reminder"
