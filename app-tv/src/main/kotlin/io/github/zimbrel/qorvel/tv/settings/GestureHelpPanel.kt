package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.gesture_help_banner_hidden
import io.github.zimbrel.qorvel.resources.gesture_help_banner_opens
import io.github.zimbrel.qorvel.resources.gesture_help_banner_sheet
import io.github.zimbrel.qorvel.resources.gesture_help_banner_shown
import io.github.zimbrel.qorvel.resources.gesture_help_bar_hidden
import io.github.zimbrel.qorvel.resources.gesture_help_closes
import io.github.zimbrel.qorvel.resources.gesture_help_digits
import io.github.zimbrel.qorvel.resources.gesture_help_double
import io.github.zimbrel.qorvel.resources.gesture_help_fixed
import io.github.zimbrel.qorvel.resources.gesture_help_goes_up
import io.github.zimbrel.qorvel.resources.gesture_help_held
import io.github.zimbrel.qorvel.resources.gesture_help_long
import io.github.zimbrel.qorvel.resources.gesture_help_movie_bar_hidden
import io.github.zimbrel.qorvel.resources.gesture_help_movie_plays
import io.github.zimbrel.qorvel.resources.gesture_help_movies_shown
import io.github.zimbrel.qorvel.resources.gesture_help_open_banner
import io.github.zimbrel.qorvel.resources.gesture_help_path
import io.github.zimbrel.qorvel.resources.gesture_help_playback_bar
import io.github.zimbrel.qorvel.resources.gesture_help_replay_back
import io.github.zimbrel.qorvel.resources.gesture_help_replay_bar
import io.github.zimbrel.qorvel.resources.gesture_help_sheet
import io.github.zimbrel.qorvel.resources.gesture_help_short
import io.github.zimbrel.qorvel.resources.gesture_help_spoken
import io.github.zimbrel.qorvel.resources.gesture_help_title
import io.github.zimbrel.qorvel.resources.gesture_help_to_live
import io.github.zimbrel.qorvel.resources.guide_sheet_help_scroll
import io.github.zimbrel.qorvel.resources.rail_movies
import io.github.zimbrel.qorvel.resources.remote_do_quit
import io.github.zimbrel.qorvel.resources.remote_settings
import io.github.zimbrel.qorvel.tv.channels.windowOf
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What the remote does, in the place of the settings: a tab for a screen, a line for a gesture. Nothing is set here. What a gesture does is
 * said in the words of the table that sets the keys, never in others that could come to differ.
 *
 * @param mapping the one in use.
 * @param hasMovies whether the profile in use is shown the movies.
 * @param heightScale how much larger than designed the texts are.
 */
@Composable
internal fun BoxScope.GestureHelpPanel(mapping: RemoteMapping, hasMovies: Boolean, heightScale: Float, inset: LiveInset?, onClose: () -> Unit) {
    val pages = remember(mapping, hasMovies) { gestureHelp(mapping, hasMovies) }
    // Whoever changes what there is to say starts again from the first tab.
    var tab by remember(pages) { mutableIntStateOf(0) }
    var at by remember(pages) { mutableIntStateOf(0) }
    // The tab is read aloud as the remote comes to it, then its lines alone.
    var isTabNew by remember { mutableStateOf(true) }
    val page = pages[tab]
    BackHandler(onBack = onClose)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val direction = LocalLayoutDirection.current
    fun move(key: TableKey) {
        val toTab = when (key) {
            TableKey.LEFT -> tab - 1
            TableKey.RIGHT -> tab + 1
            else -> tab
        }.coerceIn(pages.indices)
        val toLine = when (key) {
            TableKey.UP -> at - 1
            TableKey.DOWN -> at + 1
            else -> at
        }.coerceIn(page.lines.indices)
        when {
            toTab != tab -> {
                tab = toTab
                at = 0
                isTabNew = true
            }
            toLine != at -> {
                at = toLine
                isTabNew = false
            }
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .testTag(GESTURE_HELP_TAG)
            // All of them: what is under it is not to be reached meanwhile.
            .onPreviewKeyEvent { event ->
                val key = tableKey(event.key, direction) ?: return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) move(key)
                true
            }
            .focusRequester(focus)
            .focusable(),
    )
    val head = page.head()
    val line = page.lines[at].spoken(page.tab.context)
    val spoken = if (isTabNew) (listOf(stringResource(page.tab.title)) + head + line).joinToString(". ") else line
    Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = spoken })

    val formats = LocalFormats.current
    val height = (25 * heightScale).dp
    Column(
        Modifier.padding(start = 24.dp, top = LINES_TOP).width(helpWidth(inset != null)).clearAndSetSemantics {},
        Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(stringResource(Res.string.gesture_help_title), Modifier.weight(1f), color = CadranColors.Text, style = cadranTitle(20.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${formats.number(at + 1)} / ${formats.number(page.lines.size)}", color = CadranColors.TextSecondary, style = cadranText(10.sp), maxLines = 1)
        }
        Row(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
            pages.forEach { Cell(stringResource(it.tab.title), isUnderRemote = false, isMarked = it == page, Modifier.height(height)) }
        }
        HeadLines(head)
        for (index in windowOf(page.lines.size, at, ((ROWS - head.size) / heightScale).toInt())) HelpRow(page.lines[index], page.tab.context, isUnderRemote = index == at, Modifier.height(height))
    }
}

/** The movies go by the name of their entry in the main menu: there are no series yet. */
private val HelpTab.title get() = if (this == HelpTab.MOVIES) Res.string.rail_movies else context.title

internal fun helpWidth(hasInset: Boolean) = if (hasInset) 580.dp else 890.dp

@Composable
internal fun HeadLines(head: List<String>) =
    head.forEach { Text(it, Modifier.padding(horizontal = 7.dp), color = CadranColors.TextSecondary, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }

/** What is said of the whole screen, above its lines. */
@Composable
internal fun HelpPage.head(): List<String> = listOfNotNull(
    if (goesUp) stringResource(if (tab == HelpTab.SETTINGS) Res.string.gesture_help_closes else Res.string.gesture_help_goes_up) else null,
    if (opensBanner) stringResource(Res.string.gesture_help_open_banner) else null,
    if (opensBanner) stringResource(Res.string.gesture_help_banner_sheet) else null,
    if (movesInTheBar) stringResource(if (tab == HelpTab.REPLAY) Res.string.gesture_help_replay_bar else Res.string.gesture_help_playback_bar) else null,
    // On a line of its own, which nothing cuts.
    if (movesInTheBar && givesLiveBack) stringResource(Res.string.gesture_help_replay_back) else null,
    if (opensSheet) stringResource(Res.string.gesture_help_sheet, stringResource(Res.string.guide_sheet_help_scroll)) else null,
) + paths.map { path ->
    val goal = when (path.goal) {
        HelpGoal.SETTINGS -> Res.string.remote_settings
        HelpGoal.QUIT -> Res.string.remote_do_quit
        // Held on the live screen itself, Back quits.
        HelpGoal.LIVE -> Res.string.gesture_help_to_live
    }
    val presses = path.presses.map { if (it.gesture == Gesture.LONG) stringResource(Res.string.gesture_help_held, keyName(it.keyCode)) else keyName(it.keyCode) }
    pluralStringResource(Res.plurals.gesture_help_path, presses.size, presses.size, stringResource(goal), presses.joinToString())
}

@Composable
private fun HelpRow(line: HelpLine, context: RemoteContext, isUnderRemote: Boolean, modifier: Modifier) = Row(
    modifier
        .fillMaxWidth()
        .background(if (isUnderRemote) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(CadranRadius.RowMin))
        .padding(horizontal = 7.dp),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterVertically,
) {
    val color = if (isUnderRemote) CadranColors.OnAccent else CadranColors.Text
    val quiet = if (isUnderRemote) CadranColors.OnAccent else CadranColors.TextSecondary
    val style = cadranText(11.sp)
    Text(line.keyNames(), Modifier.width(100.dp), color = color, style = style.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(line.presses(), Modifier.width(120.dp), color = quiet, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(line.does(context), Modifier.weight(1f), color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (line.isFixed) Text(stringResource(Res.string.gesture_help_fixed), color = quiet, style = cadranText(10.sp), maxLines = 1)
}

/** Several keys are those of the digits, from the first to the last. */
@Composable
private fun HelpLine.keyNames(): String =
    if (keys.size == 1) keyName(keys.single()) else stringResource(Res.string.gesture_help_digits, keyName(keys.first()), keyName(keys.last()))

@Composable
private fun HelpLine.presses(): String = stringResource(
    when (gesture) {
        Gesture.SHORT -> Res.string.gesture_help_short
        Gesture.LONG -> Res.string.gesture_help_long
        Gesture.DOUBLE -> Res.string.gesture_help_double
    },
)

@Composable
private fun HelpLine.does(context: RemoteContext): String {
    val does = stringResource(action.titleOn(context))
    return when (holds) {
        HelpWhen.ON_THE_SCREEN -> does
        HelpWhen.BANNER_HIDDEN -> stringResource(Res.string.gesture_help_banner_hidden, does)
        HelpWhen.BANNER_SHOWN -> stringResource(Res.string.gesture_help_banner_shown, does)
        HelpWhen.BANNER_OPENS -> stringResource(Res.string.gesture_help_banner_opens)
        HelpWhen.MOVIES_SHOWN -> stringResource(Res.string.gesture_help_movies_shown, does)
        HelpWhen.MOVIE_PLAYS -> stringResource(Res.string.gesture_help_movie_plays, does)
        HelpWhen.MOVIE_BAR_HIDDEN -> stringResource(Res.string.gesture_help_movie_bar_hidden, does)
        HelpWhen.BAR_HIDDEN -> stringResource(Res.string.gesture_help_bar_hidden, does)
    }
}

@Composable
private fun HelpLine.spoken(context: RemoteContext): String {
    val said = stringResource(Res.string.gesture_help_spoken, keyNames(), presses(), does(context))
    return if (isFixed) "$said, ${stringResource(Res.string.gesture_help_fixed)}" else said
}

/** What fits under the tabs, what is said above the lines included. */
private const val ROWS = 14

internal const val GESTURE_HELP_TAG = "gesture-help"
