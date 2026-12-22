package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_back
import io.github.zimbrel.qorvel.tv.sources.KeptSources
import org.jetbrains.compose.resources.stringResource

/** Where the app is: what shows in the window. */
internal enum class AppPage { HOME, FORM, GAPS, GROUPS }

/** What is known of the sources and the guides: not yet, not readable, or read. */
private sealed interface Kept {
    data object Reading : Kept
    data object Unreadable : Kept
    class Read(val kept: KeptSources) : Kept
}

/**
 * What the phone, the tablet and the desktop app show, whatever their window: the first opening, the sources and what is changed of them,
 * the form that adds one, the channels to match and the groups. One layout for every width: each screen follows its own.
 * [first] (in `AppRootAt`) is the page the app starts on, for the tests of what comes after a touch.
 */
@Composable
fun AppRoot(data: AppData, modifier: Modifier = Modifier, startOnForm: Boolean = false) =
    AppRootAt(data, modifier, if (startOnForm) AppPage.FORM else AppPage.HOME)

@Composable
internal fun AppRootAt(data: AppData, modifier: Modifier, first: AppPage) {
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
    Box(modifier.fillMaxSize()) {
        when (page) {
            AppPage.FORM -> Column(Modifier.fillMaxSize()) {
                BackLine({ page = AppPage.HOME })
                SourceFlowScreen(flow, onSeeChannels = { page = AppPage.HOME }, Modifier.weight(1f))
            }
            AppPage.GAPS -> GuideGapsScreen(gaps, onClose = { page = AppPage.HOME })
            AppPage.GROUPS -> GroupModesScreen(groups, onClose = { page = AppPage.HOME })
            AppPage.HOME -> when (val now = kept) {
                Kept.Reading -> PreparingScreen()
                Kept.Unreadable -> UpdateFailedScreen(onRetry = { attempt++ })
                is Kept.Read ->
                    if (now.kept.sources.isEmpty()) NoSourceScreen(onAdd = { flow.edit(); page = AppPage.FORM })
                    else SourcesScreen(
                        data.sourceManager, flow, onForm = { page = AppPage.FORM },
                        onGaps = { page = AppPage.GAPS }, onGroups = { page = AppPage.GROUPS },
                    )
            }
        }
    }
}

@Composable
private fun BackLine(onBack: () -> Unit) {
    Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.CenterStart) {
        BasicText(
            "‹ " + stringResource(Res.string.app_back),
            style = TextStyle(color = LocalUiAppColors.current.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = LocalUiAppFont.current),
        )
    }
}
