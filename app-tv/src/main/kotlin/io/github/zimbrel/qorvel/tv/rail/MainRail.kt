package io.github.zimbrel.qorvel.tv.rail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.rail_help
import io.github.zimbrel.qorvel.resources.rail_place
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.profiles.ProfileRound
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.ui.FilmSign
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.OpenSign
import io.github.zimbrel.qorvel.tv.ui.SCREEN_SIGN_SIZE
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.SearchSign
import io.github.zimbrel.qorvel.tv.ui.SeriesSign
import io.github.zimbrel.qorvel.tv.ui.SettingsSign
import io.github.zimbrel.qorvel.tv.ui.TvSign
import io.github.zimbrel.qorvel.tv.ui.WithWholeWords
import io.github.zimbrel.qorvel.tv.ui.bandEdge
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import org.jetbrains.compose.resources.stringResource

/**
 * The main menu: the level above each screen, over its start; above the rail itself, there is only the question of leaving the app. The screen
 * under it stays as it is and has none of the keys; the picture of what plays is never covered. It comes and goes at once, whatever the device.
 * A screen that has a [ScreenBand] shows it there, in the place of its first level: then nothing at all is covered.
 *
 * @param on the entry of the screen it was opened from, which is marked, and where the remote starts.
 * @param entries what it leads to, from the top.
 * @param profile the name of the one in use.
 * @param onOpen OK on an entry.
 * @param onScreen the remote goes back to the screen under the rail.
 * @param onQuit the remote goes further up.
 * @param isInBand the screen under it has a [ScreenBand].
 * @param showsHelp false where the screen says what its keys do itself.
 */
@Composable
internal fun MainRail(
    on: RailEntry,
    profile: String,
    level: RenderLevel,
    onOpen: (RailEntry) -> Unit,
    onScreen: () -> Unit,
    onQuit: () -> Unit,
    modifier: Modifier = Modifier,
    entries: List<RailEntry> = RailEntry.entries,
    isInBand: Boolean = false,
    showsHelp: Boolean = true,
) {
    var entry by remember(entries) { mutableStateOf(if (on in entries) on else RailEntry.TV) }
    val focus = remember { RailEntry.entries.associateWith { FocusRequester() } }
    LaunchedEffect(entry) { focus.getValue(entry).requestFocus() }
    val currentOnOpen by rememberUpdatedState(onOpen)
    val currentOnScreen by rememberUpdatedState(onScreen)
    val currentOnQuit by rememberUpdatedState(onQuit)
    // The arrows and OK come to [presses] first: a long OK, a menu elsewhere, opens the entry like any other.
    val detector = rememberGestureDetector { action, _ -> if (action == RemoteAction.GO_BACK) currentOnQuit() }
    RemoteBack(RemoteContext.BROWSE, detector)
    val direction = LocalLayoutDirection.current
    val shown by rememberUpdatedState(entries)
    val presses = remember {
        RailPresses(onMove = { offset, isHeld -> entry = entry.next(offset, isHeld, shown) }) { key ->
            when (key) {
                RailKey.OK -> currentOnOpen(entry)
                RailKey.EDGE -> currentOnQuit()
                RailKey.SCREEN -> currentOnScreen()
                RailKey.UP, RailKey.DOWN -> Unit
            }
        }
    }
    Box(modifier.fillMaxSize().onPreviewKeyEvent { presses.onKey(it, direction) }.remoteKeys(RemoteContext.BROWSE, detector)) {
        WithBoundedText { textScale ->
            // The longest of the names is not cut in large texts: there is more room for it, or its text grows less where the room is kept.
            val width = if (isInBand) ScreenBand.WIDTH else RAIL_WIDTH * textScale
            val lines = if (isInBand) RailLines.IN_BAND else RailLines.OVER
            Box(Modifier.width(width).fillMaxHeight().background(MaterialTheme.colorScheme.background).bandEdge().testTag(RAIL_TAG)) {
                Brand(Modifier.padding(start = lines.brandStart, top = 22.dp))
                RailEntries(on, entry, profile, level, entries, width, lines) { its ->
                    val title = stringResource(its.title)
                    val spoken = stringResource(Res.string.rail_place, listOfNotNull(title, profile.takeIf { its == RailEntry.PROFILE }).joinToString(", "), entries.indexOf(its) + 1, entries.size)
                    Modifier
                        .focusRequester(focus.getValue(its))
                        // What reads the screen may move the focus by itself.
                        .onFocusChanged { if (it.isFocused) entry = its }
                        .semantics(mergeDescendants = true) {
                            contentDescription = spoken
                            selected = its == on
                            onClick { currentOnOpen(its); true }
                        }
                        .focusable()
                }
            }
            if (showsHelp) Text(
                helpWithArrows(Res.string.rail_help),
                Modifier.align(Alignment.BottomStart).padding(start = width + lines.helpGap, end = 20.dp, bottom = 6.dp),
                color = CadranColors.TextSecondary, style = helpText(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The menu in the band of the screen [on] that has no other first level, while the remote is in that screen: [MainRail] takes its place, line on
 * line. It is only seen: what reads the screen passes it.
 */
@Composable
internal fun RestingRail(on: RailEntry, profile: String, level: RenderLevel, entries: List<RailEntry> = RailEntry.entries) = ScreenBand(Modifier.clearAndSetSemantics {}) {
    RailEntries(on, null, profile, level, entries, ScreenBand.WIDTH, RailLines.IN_BAND) { Modifier }
}

/** The [entries] from the top, that of the screen [on] marked, [focused] under the remote; [lineOf] is what a line does. */
@Composable
private fun RailEntries(on: RailEntry, focused: RailEntry?, profile: String, level: RenderLevel, entries: List<RailEntry>, width: Dp, lines: RailLines, lineOf: @Composable (RailEntry) -> Modifier) =
    WithWholeWords((entries - RailEntry.PROFILE).map { stringResource(it.title) }, titleStyle(), width - lines.aroundTitle) { scale ->
        Column(Modifier.padding(start = lines.margin, end = lines.margin, top = LINES_TOP), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            entries.forEach { its ->
                val place = Modifier.heightIn(min = LINE_HEIGHT * scale).fillMaxWidth().then(lineOf(its))
                if (its == RailEntry.PROFILE) ProfilePill(profile, isFocused = its == focused, Modifier.padding(bottom = 6.dp).then(place)) else RailLine(its, isFocused = its == focused, isCurrent = its == on, level, lines, place)
            }
        }
    }

/** An entry: its sign and its name; a bar on the side of the one of the screen under the rail ([isCurrent]). */
@Composable
private fun RailLine(entry: RailEntry, isFocused: Boolean, isCurrent: Boolean, level: RenderLevel, lines: RailLines, modifier: Modifier) {
    val colors = cadranFocusColors()
    val accent = MaterialTheme.colorScheme.primary
    val color = when {
        isFocused -> colors.focusedContent
        isCurrent -> accent
        else -> CadranColors.TagText
    }
    val title = stringResource(entry.title)
    val shape = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMin)
    Row(
        modifier
            .background(if (isFocused) colors.focusedContainer else Color.Transparent, shape)
            .drawBehind {
                if (!isCurrent || isFocused) return@drawBehind
                val bar = Size(3.dp.toPx(), size.height * 0.5f)
                val x = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - bar.width
                drawRoundRect(accent, Offset(x, (size.height - bar.height) / 2), bar, CornerRadius(if (level == RenderLevel.LIGHT) 0f else bar.width / 2))
            }
            .padding(horizontal = lines.padding, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(lines.signGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sign(entry, color)
        Text(title, color = color, style = titleStyle(), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The profile in use, called [name]: its round, its name on one line, and a sign that others are a press away. */
@Composable
private fun ProfilePill(name: String, isFocused: Boolean, modifier: Modifier) {
    val colors = cadranFocusColors()
    val content = if (isFocused) colors.focusedContent else colors.content
    Row(
        modifier
            .drawBehind {
                if (!isFocused) return@drawBehind
                // Around it, not over its edge.
                val beyond = PILL_OUTLINE.toPx()
                drawRoundRect(colors.content, Offset(-beyond, -beyond), Size(size.width + beyond * 2, size.height + beyond * 2), CornerRadius(size.height / 2 + beyond))
            }
            .background(if (isFocused) colors.focusedContainer else colors.container, CircleShape)
            .border(1.dp, if (isFocused) colors.focusedContainer else CadranColors.HairlineStrong, CircleShape)
            .padding(start = 8.dp, end = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileRound(name, 28.dp, isLit = true, isUnderRemote = isFocused)
        Text(name, Modifier.weight(1f), color = content, style = titleStyle(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        OpenSign(content)
    }
}

@Composable
private fun titleStyle() = cadranText(14.sp).copy(fontWeight = FontWeight.Bold)

/** Where a line is in the menu, and what is in the line. */
private enum class RailLines(val margin: Dp, val padding: Dp, val signGap: Dp, val brandStart: Dp, val helpGap: Dp) {
    OVER(margin = 12.dp, padding = 12.dp, signGap = 12.dp, brandStart = 32.dp, helpGap = 15.dp),
    IN_BAND(ScreenBand.MARGIN, ScreenBand.LINE_PADDING, ScreenBand.SIGN_GAP, ScreenBand.BRAND_START, ScreenBand.HELP_GAP);

    val aroundTitle: Dp get() = margin * 2 + padding * 2 + SCREEN_SIGN_SIZE + signGap
}

@Composable
private fun Sign(entry: RailEntry, color: Color) = when (entry) {
    RailEntry.TV -> TvSign(color)
    RailEntry.MOVIES -> FilmSign(color)
    RailEntry.SERIES -> SeriesSign(color)
    RailEntry.SEARCH -> SearchSign(color)
    RailEntry.PROFILE -> Unit
    RailEntry.SETTINGS -> SettingsSign(color)
}

/** That of the column of the groups, which it covers over the guide and comes before over the list; multiplied by the text scale. */
internal val RAIL_WIDTH = 180.dp
private val LINE_HEIGHT = 42.dp
private val PILL_OUTLINE = 2.dp

internal const val RAIL_TAG = "main-rail"
