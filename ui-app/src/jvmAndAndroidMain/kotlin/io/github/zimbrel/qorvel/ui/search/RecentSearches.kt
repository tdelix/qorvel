package io.github.zimbrel.qorvel.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.device.SearchHistory
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.search_recent
import io.github.zimbrel.qorvel.resources.search_recent_clear
import io.github.zimbrel.qorvel.resources.search_recent_clear_ask
import io.github.zimbrel.qorvel.resources.search_recent_clear_ask_message
import io.github.zimbrel.qorvel.resources.search_recent_cleared
import io.github.zimbrel.qorvel.resources.search_recent_remove_one
import io.github.zimbrel.qorvel.resources.search_recent_removed
import io.github.zimbrel.qorvel.resources.settings_clear_recent_confirm
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.lineAfter
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.settings.Question
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** What goes on around the last searches: the line the keys go to, the question over them, and what was just done. Of the screen alone, which keeps none of them. */
@Stable
internal class RecentPlace(private val field: FocusRequester) {
    private val lines = HashMap<String, FocusRequester>()

    /** All of them are about to be forgotten, if the viewer confirms it. */
    var asksToClear by mutableStateOf(false)

    /** The search that was just removed; empty for all of them. */
    var gone by mutableStateOf<String?>(null)

    fun requester(line: String): FocusRequester = lines.getOrPut(line) { FocusRequester() }

    /** The keys go to [line], or to the text without any. */
    fun aimAt(line: String?) {
        (line?.let(lines::get) ?: field).requestFocus()
    }
}

/**
 * The last searches of the viewer, the latest first, where there is no text to look for yet. A touch on one has it looked for again by [onAgain], its cross
 * takes it out at once; all of them go once that is confirmed. With a keyboard, Delete takes out the one that has the focus, which goes to its neighbour.
 */
@Composable
internal fun RecentSearches(recent: List<String>, history: SearchHistory, place: RecentPlace, onAgain: (String) -> Unit, modifier: Modifier = Modifier) {
    val aim = LocalKeyAim.current
    val remove = { line: String, byKey: Boolean ->
        // While it is still there: nothing would have the focus once it is not.
        if (byKey || aim.isOn) place.aimAt(lineAfter(recent, recent - line, line))
        history.remove(line)
        place.gone = line
    }
    Box(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        // Not wider: on a large screen, the cross stays by what it takes out.
        Column(Modifier.widthIn(max = WIDTH).fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) {
            val accent = LocalUiAppColors.current.accent
            Heading(
                title = { BasicText(stringResource(Res.string.search_recent), Modifier.semantics { heading() }, style = text(15, accent, FontWeight.ExtraBold)) },
                action = {
                    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { place.asksToClear = true }.padding(horizontal = 12.dp), Alignment.Center) {
                        BasicText(stringResource(Res.string.search_recent_clear), style = text(13, accent, FontWeight.Bold))
                    }
                },
                Modifier.padding(start = 16.dp, end = 4.dp),
            )
            recent.forEach { line -> key(line) { RecentLine(line, place.requester(line), { onAgain(line) }, { byKey -> remove(line, byKey) }) } }
        }
    }
}

/** [title], and [action] at the end of its line; under it where a word of the title would be cut, in large texts. */
@Composable
private fun Heading(title: @Composable () -> Unit, action: @Composable () -> Unit, modifier: Modifier) = Layout(listOf(title, action), modifier.fillMaxWidth()) { (titles, actions), constraints ->
    val loose = constraints.copy(minWidth = 0, minHeight = 0)
    val end = actions.single().measure(loose)
    val beside = loose.maxWidth - end.width - 8.dp.roundToPx()
    val isBeside = titles.single().minIntrinsicWidth(Constraints.Infinity) <= beside
    val start = titles.single().measure(if (isBeside) loose.copy(maxWidth = beside) else loose)
    val height = if (isBeside) maxOf(start.height, end.height) else start.height + end.height
    layout(loose.maxWidth, height) {
        start.placeRelative(0, if (isBeside) (height - start.height) / 2 else 0)
        end.placeRelative(loose.maxWidth - end.width, if (isBeside) (height - end.height) / 2 else start.height)
    }
}

@Composable
private fun RecentLine(line: String, focus: FocusRequester, onAgain: () -> Unit, onRemove: (byKey: Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Row(
        Modifier.weight(1f).heightIn(min = 56.dp).focusRequester(focus).onKeyEvent { event ->
            if (event.key != Key.Delete) return@onKeyEvent false
            if (event.type == KeyEventType.KeyDown) onRemove(true)
            true
        }.clickable(role = Role.Button, onClick = onAgain).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        SignImage(Sign.CLOCK, CadranColors.TextSecondary, 16.sp)
        BasicText(line, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    val remove = stringResource(Res.string.search_recent_remove_one, line)
    Box(Modifier.size(48.dp).clickable(role = Role.Button) { onRemove(false) }.semantics { contentDescription = remove }, Alignment.Center) {
        SignImage(Sign.CLEAR, CadranColors.TextSecondary, 16.sp)
    }
}

/** What is asked over the searches, and what was just done with them, read aloud: the screen shows it by itself. */
@Composable
internal fun AroundRecentSearches(history: SearchHistory, place: RecentPlace) {
    val aim = LocalKeyAim.current
    if (place.asksToClear) Question(
        stringResource(Res.string.search_recent_clear_ask), stringResource(Res.string.search_recent_clear_ask_message), stringResource(Res.string.settings_clear_recent_confirm),
        onCancel = { place.asksToClear = false },
        onConfirm = {
            place.asksToClear = false
            history.clear()
            place.gone = ""
            if (aim.isOn) place.aimAt(null)
        },
    )
    val gone = place.gone ?: return
    LaunchedEffect(gone) {
        delay(ListEdits.TOLD_FOR)
        place.gone = null
    }
    // With its name: of two taken out one after the other, the second would otherwise not be told.
    val told = if (gone.isEmpty()) stringResource(Res.string.search_recent_cleared) else "${stringResource(Res.string.search_recent_removed)}, $gone"
    Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = told })
}

private val WIDTH = 440.dp
