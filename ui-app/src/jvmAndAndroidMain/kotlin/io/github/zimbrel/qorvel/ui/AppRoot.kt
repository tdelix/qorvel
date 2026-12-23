package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.settings_section_playback
import io.github.zimbrel.qorvel.tv.sources.KeptSources
import io.github.zimbrel.qorvel.ui.live.ListEditing

/** Where the app is: what shows in the window. */
internal enum class AppPage { HOME, FORM, GAPS, GROUPS, HIDDEN, PLAYBACK }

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
 * can be changed, by [editing], and the settings of [playback] where the app has any. [first] (in `AppRootAt`) is the page the app starts on, for the tests of what comes after a touch.
 */
@Composable
fun AppRoot(data: AppData, modifier: Modifier = Modifier, startOnForm: Boolean = false, offersGroupModes: Boolean = true, editing: ListEditing? = null, playback: PlaybackSettings? = null) =
    AppRootAt(data, modifier, if (startOnForm) AppPage.FORM else AppPage.HOME, offersGroupModes, editing, playback)

@Composable
internal fun AppRootAt(data: AppData, modifier: Modifier, first: AppPage, offersGroupModes: Boolean = true, editing: ListEditing? = null, playback: PlaybackSettings? = null) {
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
    Box(modifier.fillMaxSize()) {
        when (page) {
            AppPage.FORM -> Column(Modifier.fillMaxSize()) {
                BackLine({ page = AppPage.HOME })
                SourceFlowScreen(flow, onSeeChannels = { page = AppPage.HOME }, Modifier.weight(1f))
            }
            AppPage.GAPS -> GuideGapsScreen(gaps, onClose = { page = AppPage.HOME })
            AppPage.GROUPS -> GroupModesScreen(groups, onClose = { page = AppPage.HOME }, offersModes = offersGroupModes)
            AppPage.HIDDEN -> editing?.let { HiddenItems(it.hidden.collectAsState(emptyList()).value, it.edits, onClose = { page = AppPage.HOME }) }
            AppPage.PLAYBACK -> playback?.let { PlaybackScreen(it, onClose = { page = AppPage.HOME }) }
            AppPage.HOME -> when (val now = kept) {
                Kept.Reading -> PreparingScreen()
                Kept.Unreadable -> UpdateFailedScreen(onRetry = { attempt++ })
                is Kept.Read ->
                    if (now.kept.sources.isEmpty()) NoSourceScreen(onAdd = { flow.edit(); page = AppPage.FORM })
                    else SourcesScreen(
                        data.sourceManager, flow, onForm = { page = AppPage.FORM },
                        onGaps = { page = AppPage.GAPS }, onGroups = { page = AppPage.GROUPS },
                        more = listOfNotNull(
                            editing?.let { Res.string.hidden_items_title to { page = AppPage.HIDDEN } },
                            playback?.let { Res.string.settings_section_playback to { page = AppPage.PLAYBACK } },
                        ),
                    )
            }
        }
    }
}

@Composable
private fun BackLine(onBack: () -> Unit) {
    Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.CenterStart) {
        BackLabel()
    }
}
