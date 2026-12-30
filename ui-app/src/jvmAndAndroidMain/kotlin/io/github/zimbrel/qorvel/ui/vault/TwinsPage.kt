package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.profile.PinPass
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
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.HouseholdTwins
import io.github.zimbrel.qorvel.tv.vault.Twin
import io.github.zimbrel.qorvel.tv.vault.TwinPair
import io.github.zimbrel.qorvel.tv.vault.TwinsFlow
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.settings.SettingsPage
import org.jetbrains.compose.resources.stringResource

/**
 * The sources and the profiles that the household has twice, on a phone, a tablet or a computer, by the rules of the TV: one proposal at a time, nothing
 * merged unasked, and what cannot be told apart is asked. [pass] is that of the child's profile that led here; [onLocked]: it no longer does.
 */
@Composable
internal fun TwinsPage(twins: HouseholdTwins, pass: PinPass?, onLocked: () -> Unit, onClose: () -> Unit) {
    val locked by rememberUpdatedState(onLocked)
    val scope = rememberCoroutineScope()
    // What plays of the sources is stopped by the app, just before.
    val flow = remember(twins) { TwinsFlow(scope, twins, pass, onStop = {}) { locked() } }
    LaunchedEffect(flow) { flow.look() }
    OnDeparture { flow.forget() }
    BackStep(flow.isChoosing) { flow.back() }
    val pair = flow.pair
    // Each proposal starts at its top.
    key(flow.ended, flow.isChoosing) {
        SettingsPage(stringResource(Res.string.twins_title), onClose = { if (!flow.back()) onClose() }) {
            Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(12.dp)) {
                flow.said?.let { WhatIsSaid(listOf(it)) }
                when {
                    flow.isBusy || !flow.isLookedFor -> Busy()
                    pair == null -> if (flow.said?.isFault != true) Told(stringResource(Res.string.twins_none))
                    flow.isChoosing -> WhichOpens(pair, onCancel = { flow.back() }, flow::choose)
                    else -> Proposal(flow, pair)
                }
            }
        }
    }
    flow.asked?.let { asked ->
        val title = asked.twin?.let { twin -> stringResource(Res.string.twins_pin_of, profileDisplayName(twin.name), pair.dateOf(twin)) }
        key(asked) { PinSheet(remember { twins.pin(asked.profileId) }, flow::unlock, flow::giveUpPin, title = title) }
    }
}

@Composable
private fun Proposal(flow: TwinsFlow, pair: TwinPair) {
    val areProfiles = pair.twins is TwinProfiles
    val names = listOf(pair.kept, pair.gone).map { if (areProfiles) profileDisplayName(it.name) else providerName(it.name) }
    Help(stringResource(Res.string.twins_about))
    Asked(
        when {
            areProfiles -> stringResource(Res.string.twins_profiles_ask, names.first())
            names.first() == names.last() -> stringResource(Res.string.twins_sources_ask_same, names.first())
            else -> stringResource(Res.string.twins_sources_ask, names.first(), names.last())
        },
    )
    Told(stringResource(if (areProfiles) Res.string.twins_profiles_what else Res.string.twins_sources_what))
    if (!areProfiles) {
        Told(stringResource(Res.string.twins_sources_hidden))
        Told(stringResource(Res.string.twins_sources_stops))
    }
    Choices {
        // Nothing is lost by it: it is the one that stands out and that the keys meet first, and not what cannot be undone.
        GuideButton(stringResource(Res.string.twins_keep_both), isMain = true, flow::keepBoth)
        GuideButton(stringResource(Res.string.twins_merge), isMain = false, flow::merge)
    }
    Help(stringResource(Res.string.twins_help))
}

/** Which of the two opens today, by their names alone: never by what they are opened with. */
@Composable
private fun WhichOpens(pair: TwinPair, onCancel: () -> Unit, onChoose: (TwinAccess) -> Unit) {
    Asked(stringResource(if (pair.isBySerial) Res.string.twins_access_ask_serial else Res.string.twins_access_ask))
    Help(stringResource(Res.string.twins_access_about))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GuideButton(stringResource(Res.string.ask_cancel), isMain = false, onCancel)
        for ((twin, access) in listOf(pair.kept to TwinAccess.OF_KEPT, pair.gone to TwinAccess.OF_GONE)) {
            val name = providerName(twin.name)
            GuideButton(if (pair.kept.name == pair.gone.name) stringResource(Res.string.twins_source_added, name, pair.dateOf(twin)) else name, isMain = false) { onChoose(access) }
        }
    }
}

@Composable
private fun Asked(what: String) = BasicText(what, Modifier.said(), style = text(19, CadranColors.Text, FontWeight.Bold))

/** The day [twin] was added, with the time when the other one was on the same day. */
@Composable
private fun TwinPair?.dateOf(twin: Twin): String {
    val formats = LocalUiFormats.current
    val day = formats.date(twin.addedAt)
    val isSameDay = this != null && formats.date(kept.addedAt) == formats.date(gone.addedAt)
    return if (isSameDay) "$day ${formats.time(twin.addedAt)}" else day
}
