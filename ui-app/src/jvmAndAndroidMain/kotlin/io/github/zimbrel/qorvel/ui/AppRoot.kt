package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.groups_title
import io.github.zimbrel.qorvel.resources.guide_gaps_title
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.profiles_title
import io.github.zimbrel.qorvel.resources.settings_section_playback
import io.github.zimbrel.qorvel.resources.settings_title
import io.github.zimbrel.qorvel.resources.sources_title
import io.github.zimbrel.qorvel.tv.sources.KeptSources
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import io.github.zimbrel.qorvel.ui.profiles.ProfileChanges
import io.github.zimbrel.qorvel.ui.profiles.ProfilesScreen
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Where the app is: what shows in the window. */
internal enum class AppPage { HOME, FORM, GAPS, GROUPS, HIDDEN, PLAYBACK, PROFILES }

/** What is known of the sources and the guides: not yet, not readable, or read. */
private sealed interface Kept {
    data object Reading : Kept
    data object Unreadable : Kept
    class Read(val kept: KeptSources) : Kept
}

/**
 * What the phone, the tablet and the desktop app show, whatever their window: the first opening, the sources and what is changed of them,
 * the form that adds one, the channels to match and the groups. One layout for every width: each screen follows its own.
 * [offersGroupModes] is false where the list of the channels does not follow the mode of the groups; the hidden items are there where the list
 * can be changed, by [editing], the settings of [playback] where the app has any, and the profiles where it [offersProfiles]. From a child's
 * profile, the sources and the form ask for its PIN, which counts until the settings or the app are left. [first] (in `AppRootAt`) is the page the app starts on, for the tests of what comes after a touch.
 */
@Composable
fun AppRoot(data: AppData, modifier: Modifier = Modifier, startOnForm: Boolean = false, offersGroupModes: Boolean = true, editing: ListEditing? = null, playback: PlaybackSettings? = null, offersProfiles: Boolean = false) =
    AppRootAt(data, modifier, if (startOnForm) AppPage.FORM else AppPage.HOME, offersGroupModes, editing, playback, offersProfiles)

@Composable
internal fun AppRootAt(data: AppData, modifier: Modifier, first: AppPage, offersGroupModes: Boolean = true, editing: ListEditing? = null, playback: PlaybackSettings? = null, offersProfiles: Boolean = false) {
    var page by remember { mutableStateOf(first) }
    // Bumped to read again what could not be read.
    var attempt by remember { mutableIntStateOf(0) }
    val kept by produceState<Kept>(Kept.Reading, data, attempt) {
        value = Kept.Reading
        data.sourceManager.kept.collect { value = it?.let(Kept::Read) ?: Kept.Unreadable }
    }
    val gaps = remember(data) { GuideGapsSource(data) }
    val groups = remember(data) { GroupModesSource(data) }
    val flow = data.sourceFlow
    BackStep(page != AppPage.HOME) { page = AppPage.HOME }
    val viewer = data.viewers.current.collectAsState().value
    val profile = viewer?.profile
    var pass by remember(profile?.id) { mutableStateOf<PinPass?>(null) }
    // Whether the sources are what the PIN is asked for, over the ways that need none.
    var opensSources by remember { mutableStateOf(false) }
    // Whoever comes back may be the child.
    OnDeparture { pass = null; opensSources = false }
    val child = profile?.takeIf { it.isChild && pass == null }
    val pin = remember(profile?.id) { profile?.let { data.viewers.pin(it.id) } }
    val more = listOfNotNull(
        editing?.let { Res.string.hidden_items_title to { page = AppPage.HIDDEN } },
        playback?.let { Res.string.settings_section_playback to { page = AppPage.PLAYBACK } },
        (Res.string.profiles_title to { page = AppPage.PROFILES }).takeIf { offersProfiles },
    )
    if (child != null && pin != null && (page == AppPage.FORM || opensSources)) {
        PinSheet(pin, onRight = { if (opensSources || page == AppPage.FORM) pass = it; opensSources = false }, onCancel = { opensSources = false; page = AppPage.HOME })
    }
    Box(modifier.fillMaxSize()) {
        when (page) {
            AppPage.FORM -> if (child == null) Column(Modifier.fillMaxSize()) {
                BackLine({ page = AppPage.HOME })
                SourceFlowScreen(flow, onSeeChannels = { page = AppPage.HOME }, Modifier.weight(1f))
            }
            AppPage.GAPS -> GuideGapsScreen(gaps, onClose = { page = AppPage.HOME }, pass = pass, pin = pin)
            AppPage.GROUPS -> GroupModesScreen(groups, onClose = { page = AppPage.HOME }, offersModes = offersGroupModes)
            AppPage.HIDDEN -> editing?.let { HiddenItems(it.hidden.collectAsState(emptyList()).value, it, onClose = { page = AppPage.HOME }) }
            AppPage.PLAYBACK -> playback?.let { PlaybackScreen(it, onClose = { page = AppPage.HOME }) }
            AppPage.PROFILES -> viewer?.let { now ->
                ProfilesScreen(now, data.viewers.source, remember(data) { ProfileChanges(data.viewers) }, onClose = { page = AppPage.HOME })
            }
            AppPage.HOME -> when (val now = kept) {
                Kept.Reading -> PreparingScreen()
                Kept.Unreadable -> UpdateFailedScreen(onRetry = { attempt++ })
                is Kept.Read ->
                    if (now.kept.sources.isEmpty()) NoSourceScreen(onAdd = { flow.edit(); page = AppPage.FORM })
                    else if (child != null) SettingsMenu(
                        listOf(Res.string.sources_title to { opensSources = true }, Res.string.guide_gaps_title to { page = AppPage.GAPS }, Res.string.groups_title to { page = AppPage.GROUPS }) + more,
                    )
                    else SourcesScreen(
                        data.sourceManager, flow, onForm = { page = AppPage.FORM }, pass = pass,
                        onGaps = { page = AppPage.GAPS }, onGroups = { page = AppPage.GROUPS }, more = more,
                    )
            }
        }
    }
}

/** The settings of a child's profile, whose sources are behind its PIN: nothing of them shows, not a name. */
@Composable
internal fun SettingsMenu(entries: List<Pair<StringResource, () -> Unit>>) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(stringResource(Res.string.settings_title), style = text(22, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })
        entries.forEach { (title, open) -> GuideButton(stringResource(title), isMain = false, open) }
    }

@Composable
private fun BackLine(onBack: () -> Unit) {
    Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.CenterStart) {
        BackLabel()
    }
}
