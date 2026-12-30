package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.sync.TwinAccess
import io.github.zimbrel.qorvel.core.sync.TwinProfiles
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.twins_about
import io.github.zimbrel.qorvel.resources.twins_access_about
import io.github.zimbrel.qorvel.resources.twins_access_ask
import io.github.zimbrel.qorvel.resources.twins_access_ask_serial
import io.github.zimbrel.qorvel.resources.twins_help
import io.github.zimbrel.qorvel.resources.twins_keep_both
import io.github.zimbrel.qorvel.resources.twins_merge
import io.github.zimbrel.qorvel.resources.twins_none
import io.github.zimbrel.qorvel.resources.twins_pin_of
import io.github.zimbrel.qorvel.resources.twins_profiles_ask
import io.github.zimbrel.qorvel.resources.twins_profiles_what
import io.github.zimbrel.qorvel.resources.twins_source_added
import io.github.zimbrel.qorvel.resources.twins_sources_ask
import io.github.zimbrel.qorvel.resources.twins_sources_ask_same
import io.github.zimbrel.qorvel.resources.twins_sources_hidden
import io.github.zimbrel.qorvel.resources.twins_sources_stops
import io.github.zimbrel.qorvel.resources.twins_sources_what
import io.github.zimbrel.qorvel.resources.twins_title
import io.github.zimbrel.qorvel.tv.guide.MoreSign
import io.github.zimbrel.qorvel.tv.profiles.PinDialog
import io.github.zimbrel.qorvel.tv.sources.OpenedFromSources
import io.github.zimbrel.qorvel.tv.sources.SourcesEntry
import io.github.zimbrel.qorvel.tv.ui.WithRoomToGrow
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/** The line that leads to what the household has twice, from its sources. */
internal fun twinsEntry(twins: HouseholdTwins) = SourcesEntry(Res.string.twins_title, twins.areThere) { TwinsScreen(twins, it) }

/** The sources and the profiles that the household has twice, for the viewer to make one of them or to keep both. Nothing opens it but the line that leads to it. */
@Composable
internal fun TwinsScreen(twins: HouseholdTwins, from: OpenedFromSources, modifier: Modifier = Modifier) {
    val current by rememberUpdatedState(from)
    val scope = rememberCoroutineScope()
    val flow = remember(twins) { TwinsFlow(scope, twins, from.pass, { current.onStop(it) }) { current.onLocked() } }
    LaunchedEffect(flow) { flow.look() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { flow.forget() }
    VaultFrame({ if (!flow.back()) current.onClose() }, modifier) {
        val pair = flow.pair
        when {
            flow.isBusy || !flow.isLookedFor -> Busy()
            pair == null -> Page(flow) { Text(stringResource(Res.string.twins_none), Modifier.said().focusedFirst().focusable(), color = CadranColors.Text, style = cadranText(18.sp)) }
            flow.isChoosing -> WhichOpens(pair, onCancel = { flow.back() }, flow::choose)
            else -> key(flow.ended) { Proposal(flow, pair) }
        }
    }
    flow.asked?.let { asked ->
        val title = asked.twin?.let { twin -> stringResource(Res.string.twins_pin_of, profileDisplayName(twin.name), flow.pair.dateOf(twin)) }
        key(asked) { PinDialog(remember { twins.pin(asked.profileId) }, flow::unlock, flow::giveUpPin, title = title) }
    }
}

@Composable
private fun Page(flow: TwinsFlow, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) = Lines(Modifier.padding(start = LINES_START, top = LINES_TOP).widthIn(max = 640.dp), scroll) {
    // Large texts push it out of sight, and what follows it: the remote goes back up to it then, there being no button on the way.
    Text(stringResource(Res.string.twins_title), Modifier.focusable(scroll.maxValue in 1..<Int.MAX_VALUE), color = CadranColors.Text, style = cadranTitle(30.sp))
    flow.said?.let { said -> stringResource(said.text).let { if (said.isFault) Fault(it) else Text(it, Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp)) } }
    content()
}

@Composable
private fun Proposal(flow: TwinsFlow, pair: TwinPair) = Column(Modifier.fillMaxSize()) {
    val scroll = rememberScrollState()
    WithRoomAround(scroll, Modifier.weight(1f)) {
        Page(flow, scroll) {
            Help(stringResource(Res.string.twins_about), size = 13)
            val areProfiles = pair.twins is TwinProfiles
            val names = listOf(pair.kept, pair.gone).map { if (areProfiles) profileDisplayName(it.name) else it.name }
            Text(
                when {
                    areProfiles -> stringResource(Res.string.twins_profiles_ask, names.first())
                    names.first() == names.last() -> stringResource(Res.string.twins_sources_ask_same, names.first())
                    else -> stringResource(Res.string.twins_sources_ask, names.first(), names.last())
                },
                Modifier.said(), color = CadranColors.Text, style = cadranTitle(22.sp),
            )
            Help(stringResource(if (areProfiles) Res.string.twins_profiles_what else Res.string.twins_sources_what))
            if (!areProfiles) {
                Help(stringResource(Res.string.twins_sources_hidden))
                Help(stringResource(Res.string.twins_sources_stops))
            }
            Buttons {
                // Nothing is lost by it: the remote is there first, and not on what cannot be undone.
                Button(flow::keepBoth, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.twins_keep_both)) }
                Button(flow::merge, colors = cadranButtonColors()) { Text(stringResource(Res.string.twins_merge)) }
            }
        }
    }
    Text(stringResource(Res.string.twins_help), Modifier.padding(start = LINES_START, end = 20.dp, bottom = 6.dp), color = CadranColors.TextSecondary, style = cadranText(12.sp))
}

/** [content], which scrolls by [scroll], between the arrows that say there is more. A button at the bottom keeps [ROOM] from what is under it, even once it has grown. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WithRoomAround(scroll: ScrollState, modifier: Modifier, content: @Composable () -> Unit) = Box(modifier) {
    val room = with(LocalDensity.current) { ROOM.toPx() }
    val hasAbove by remember(scroll, room) { derivedStateOf { scroll.value > room } }
    val hasBelow by remember(scroll, room) { derivedStateOf { scroll.maxValue - scroll.value > room } }
    val usual = LocalBringIntoViewSpec.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(usual, room) { WithRoomToGrow(usual, room) }, content = content)
    val beside = Modifier.padding(start = LINES_START - 24.dp)
    if (hasAbove) MoreSign(isUp = true, beside.padding(top = LINES_TOP + 4.dp), behind = Color.Transparent)
    if (hasBelow) MoreSign(isUp = false, beside.align(Alignment.BottomStart).padding(bottom = 4.dp), behind = Color.Transparent)
}

/** Which of the two opens today, by their names alone: never by what they are opened with. */
@Composable
private fun WhichOpens(pair: TwinPair, onCancel: () -> Unit, onChoose: (TwinAccess) -> Unit) = Lines(Modifier.padding(start = 235.dp, top = 100.dp).widthIn(max = 560.dp)) {
    Text(stringResource(if (pair.isBySerial) Res.string.twins_access_ask_serial else Res.string.twins_access_ask), Modifier.said(), color = CadranColors.Text, style = cadranTitle(26.sp))
    Help(stringResource(Res.string.twins_access_about))
    Button(onCancel, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
    for ((twin, access) in listOf(pair.kept to TwinAccess.OF_KEPT, pair.gone to TwinAccess.OF_GONE)) {
        val name = if (pair.kept.name == pair.gone.name) stringResource(Res.string.twins_source_added, twin.name, pair.dateOf(twin)) else twin.name
        Button({ onChoose(access) }, colors = cadranButtonColors()) { Text(name) }
    }
}

/** The day [twin] was added, with the time when the other one was on the same day. */
@Composable
private fun TwinPair?.dateOf(twin: Twin): String {
    val formats = LocalFormats.current
    val day = formats.date(twin.addedAt)
    val isSameDay = this != null && formats.date(kept.addedAt) == formats.date(gone.addedAt)
    return if (isSameDay) "$day ${formats.time(twin.addedAt)}" else day
}

private val LINES_START = 235.dp
private val LINES_TOP = 60.dp
private val ROOM = 12.dp
