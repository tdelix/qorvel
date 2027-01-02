package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.DenseListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_help_sections
import io.github.zimbrel.qorvel.resources.settings_section_appearance_about
import io.github.zimbrel.qorvel.resources.settings_section_application_about
import io.github.zimbrel.qorvel.resources.settings_section_buttons_about
import io.github.zimbrel.qorvel.resources.settings_section_channels_about
import io.github.zimbrel.qorvel.resources.settings_section_organise_about
import io.github.zimbrel.qorvel.resources.settings_section_people_about
import io.github.zimbrel.qorvel.resources.settings_section_playback_about
import io.github.zimbrel.qorvel.resources.settings_title
import io.github.zimbrel.qorvel.tv.entry.touched
import io.github.zimbrel.qorvel.tv.guide.MoreSign
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.ScreenLine
import io.github.zimbrel.qorvel.tv.ui.TitleAboveLines
import io.github.zimbrel.qorvel.tv.ui.WithBandText
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.lineColors
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack
import io.github.zimbrel.qorvel.tv.ui.sentences
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import io.github.zimbrel.qorvel.ui.settings.Setting
import io.github.zimbrel.qorvel.ui.settings.SettingsSection
import io.github.zimbrel.qorvel.ui.settings.text
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Where the remote is asked to go in the panel. */
internal class PanelFocus {
    val sections = SettingsSection.entries.associateWith { FocusRequester() }
    val first = FocusRequester()

    /** The entry the remote is on, or that what took its place goes back to. */
    val covered = FocusRequester()
}

/**
 * The panel of the settings: their [sections], each with what it holds, or the entries of [section] in their place once [isInside], under the small titles
 * of their [SettingsBlock], with what the one under the remote, [on], does. The sections stay under the entries, unseen: the remote is back there at once.
 * It stays on its section until the first entry has it, and [on] is null until then.
 *
 * @param mayFocus whether the remote may be on the entries, or on the sections, read as it is asked for.
 * @param onEnter the entries of [section] are to show; [onBack], one level up.
 */
@Composable
internal fun SettingsPanel(
    level: RenderLevel,
    profile: String,
    sections: List<SettingsSection>,
    section: SettingsSection,
    entries: Map<Setting, Entry>,
    on: Setting?,
    isInside: Boolean,
    focus: PanelFocus,
    mayFocus: (isOnEntries: Boolean) -> Boolean,
    onSection: (SettingsSection) -> Unit,
    onEnter: () -> Unit,
    onEntry: (Setting) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    val stepBack = rememberStepBack(onBack)
    val onwards = if (LocalLayoutDirection.current == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft
    val shape = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.Card)
    Box(
        modifier
            .padding(top = PANEL_TOP, bottom = PANEL_TOP, end = PANEL_END).width(PANEL_WIDTH).fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface, shape).border(1.dp, CadranColors.HairlineStrong, shape)
            // The screen under it is not to be reached by an arrow.
            .focusProperties { onExit = { if (requestedFocusDirection in ARROWS) cancelFocusChange() } }.focusGroup()
            .onKeyEvent(stepBack::onKey),
    ) {
        WithBoundedText {
            Column((if (isInside) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier.touched {}).fillMaxSize().padding(horizontal = PANEL_MARGIN)) {
                TitleAboveLines(stringResource(Res.string.settings_title), Modifier.padding(start = LINE_START).semantics { heading() })
                PanelLines(
                    // The entries are about to have the remote: a fast arrow does not change the section meanwhile.
                    Modifier.weight(1f).onPreviewKeyEvent { mayFocus(true) && (it.key == Key.DirectionUp || it.key == Key.DirectionDown) }
                        .goingRound(section, sections) { focus.sections.getValue(it).requestFocus() }.onKeyEvent { event ->
                        val enters = event.key == onwards && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
                        if (enters) onEnter()
                        enters
                    },
                    gap = 2.dp,
                ) {
                    sections.forEach { its ->
                        PanelLine(
                            level, onEnter,
                            Modifier.focusRequester(focus.sections.getValue(its)).focusProperties { canFocus = mayFocus(false) }.onFocusChanged { if (it.isFocused) onSection(its) },
                            stringResource(its.title), about = stringResource(its.about),
                        )
                    }
                }
                Text(
                    helpWithArrows(Res.string.settings_help_sections), Modifier.padding(start = LINE_START, end = LINE_START, top = 4.dp, bottom = 10.dp),
                    color = CadranColors.TextSecondary, style = helpText(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (isInside) {
                Column(Modifier.fillMaxSize().touched {}.padding(horizontal = PANEL_MARGIN)) {
                    Row(Modifier.padding(start = LINE_START), Arrangement.spacedBy(9.dp), Alignment.Bottom) {
                        BackSign(Modifier.padding(bottom = 17.dp))
                        TitleAboveLines(stringResource(section.title), Modifier.semantics { heading() })
                    }
                    val shown = section.settings.mapNotNull(entries::get)
                    key(section) {
                        PanelLines(Modifier.weight(1f), gap = 8.dp, isAtTop = on == shown.firstOrNull()?.setting) {
                            blocksOf(shown.map { it.setting }).forEach { (block, settings) ->
                                // One that comes before it does not take the remote from its line.
                                key(block) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(
                                            stringResource(block.title), Modifier.padding(start = LINE_START, bottom = 3.dp).semantics { heading() },
                                            color = MaterialTheme.colorScheme.primary, style = cadranText(12.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                        Column(Modifier.background(CadranColors.SurfaceActive, RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax))) {
                                            settings.map(entries::getValue).forEach { entry ->
                                                val title = stringResource(entry.setting.title)
                                                val spoken = sentences(listOf(listOfNotNull(title, entry.value).joinToString(", "), entry.aboutText(), entry.setting.scope.text(profile)))
                                                key(entry.setting) {
                                                    PanelLine(
                                                        level, entry.onOpen,
                                                        Modifier
                                                            .then(if (entry === shown.first()) Modifier.focusRequester(focus.first) else Modifier)
                                                            .then(if (entry.setting == on) Modifier.focusRequester(focus.covered) else Modifier)
                                                            .focusProperties { canFocus = mayFocus(true) }
                                                            .onFocusChanged { if (it.isFocused) onEntry(entry.setting) }
                                                            // What shows under them is read with it.
                                                            .semantics { contentDescription = spoken },
                                                        title, value = entry.value,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    SettingAbout(shown, shown.firstOrNull { it.setting == on }, profile)
                }
            }
        }
    }
}

/** The names of the sections in their band, [section] marked: beside a page, they only say where it is. */
@Composable
internal fun SectionsBeside(level: RenderLevel, sections: List<SettingsSection>, section: SettingsSection) {
    ScreenBand {}
    WithBandText(sections.map { stringResource(it.title) }) {
        Column(
            Modifier.padding(start = ScreenBand.MARGIN, top = LINES_TOP).width(ScreenBand.WIDTH - ScreenBand.MARGIN * 2).focusProperties { canFocus = false }.clearAndSetSemantics {},
            Arrangement.spacedBy(6.dp),
        ) {
            sections.forEach { ScreenLine(level, it == section, onClick = {}, Modifier.focusProperties { canFocus = false }, title = stringResource(it.title), isInBand = true) }
        }
    }
}

/** What scrolls where large texts need more room, with an arrow on the side there is more of. [isAtTop], the remote is on the first line: what is above it shows. */
@Composable
private fun PanelLines(modifier: Modifier, gap: Dp, isAtTop: Boolean = false, content: @Composable () -> Unit) = Box(modifier) {
    val scroll = rememberScrollState()
    LaunchedEffect(isAtTop) {
        if (!isAtTop) return@LaunchedEffect
        // After the scroll that only brings the line itself.
        withFrameNanos {}
        if (scroll.value > 0) scroll.animateScrollTo(0)
    }
    val hasAbove by remember(scroll) { derivedStateOf { scroll.value > 0 } }
    val hasBelow by remember(scroll) { derivedStateOf { scroll.canScrollForward } }
    Column(Modifier.fillMaxWidth().verticalScroll(scroll), Arrangement.spacedBy(gap)) { content() }
    if (hasAbove) MoreSign(isUp = true, Modifier.align(Alignment.TopCenter), behind = MaterialTheme.colorScheme.surface)
    if (hasBelow) MoreSign(isUp = false, Modifier.align(Alignment.BottomCenter), behind = MaterialTheme.colorScheme.surface)
}

/** One line of the panel: its [value] at the end, or under the [title] where both do not go on one line. */
@Composable
private fun PanelLine(level: RenderLevel, onClick: () -> Unit, modifier: Modifier, title: String, about: String? = null, value: String? = null) {
    val titleStyle = cadranTitle(14.5.sp)
    val valueStyle = cadranText(13.sp)
    val isBeside = value != null && isOnOneLine(title, titleStyle, value, valueStyle)
    DenseListItem(
        selected = false,
        onClick = onClick,
        headlineContent = { Text(title, style = titleStyle) },
        supportingContent = (about ?: value.takeIf { !isBeside })?.let { { Text(it, style = if (about != null) cadranText(12.sp) else valueStyle) } },
        trailingContent = value?.takeIf { isBeside }?.let { { Text(it, style = valueStyle, maxLines = 1) } },
        modifier = modifier,
        colors = lineColors(),
        shape = ListItemDefaults.shape(RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax)),
        scale = ListItemDefaults.scale(focusedScale = 1f),
    )
}

@Composable
private fun isOnOneLine(title: String, titleStyle: TextStyle, value: String, valueStyle: TextStyle): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(measurer, density, title, titleStyle, value, valueStyle) {
        fun width(text: String, style: TextStyle) = measurer.measure(text, style, maxLines = 1, softWrap = false, density = density).size.width
        width(title, titleStyle) + width(value, valueStyle) <= with(density) { LINE_ROOM.roundToPx() }
    }
}

/**
 * What [entry], the setting under the remote, does, and whom it is for, at the foot of the panel. It is only seen: what reads the screen says it with the line.
 * The room of the longest of [all] is kept: the lines above do not move as the remote goes from one to the next.
 */
@Composable
private fun SettingAbout(all: List<Entry>, entry: Entry?, profile: String) = Box(
    Modifier.padding(top = 6.dp, bottom = 10.dp).fillMaxWidth()
        .drawBehind { drawRect(CadranColors.Hairline, size = Size(size.width, 1.dp.toPx())) }
        .padding(start = LINE_START, end = LINE_START, top = 7.dp).semantics { hideFromAccessibility() }.testTag(SETTING_ABOUT_TAG),
) {
    all.forEach { its ->
        if (its === entry) {
            Column(Modifier, Arrangement.spacedBy(3.dp)) {
                Text(its.aboutText(), color = CadranColors.TagText, style = aboutStyle())
                Text(its.setting.scope.text(profile), color = CadranColors.TextSecondary, style = cadranText(12.sp))
            }
        } else {
            AboutRoom(its, profile)
        }
    }
}

@Composable
private fun AboutRoom(entry: Entry, profile: String) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val (about, scope) = aboutStyle() to cadranText(12.sp)
    val (said, whose) = entry.aboutText() to entry.setting.scope.text(profile)
    val height = remember(measurer, density, said, whose, about, scope) {
        with(density) {
            val room = Constraints(maxWidth = (PANEL_WIDTH - PANEL_MARGIN * 2 - LINE_START * 2).roundToPx())
            (measurer.measure(said, about, constraints = room, density = density).size.height + measurer.measure(whose, scope, constraints = room, density = density).size.height).toDp() + 3.dp
        }
    }
    Spacer(Modifier.height(height))
}

@Composable
private fun aboutStyle() = cadranText(13.sp).copy(lineHeight = 1.35.em)

/** Where Left leads from the entries. */
@Composable
private fun BackSign(modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    Canvas(modifier.size(7.dp, 12.dp)) {
        val (tip, tail) = if (isLtr) 0f to size.width else size.width to 0f
        val path = Path().apply { moveTo(tail, 0f); lineTo(tip, size.height / 2); lineTo(tail, size.height) }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** From either end of [sections], [on] being the one under the remote, the arrow that leads out goes to the other: not under a key held down, as in the main menu. */
internal fun Modifier.goingRound(on: SettingsSection, sections: List<SettingsSection>, onOther: (SettingsSection) -> Unit): Modifier = onPreviewKeyEvent { event ->
    val other = when {
        event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount > 0 -> null
        event.key == Key.DirectionUp && on == sections.first() -> sections.last()
        event.key == Key.DirectionDown && on == sections.last() -> sections.first()
        else -> null
    }
    other?.let(onOther) != null
}

/** What the section holds, in short, under its name. */
private val SettingsSection.about: StringResource
    get() = when (this) {
        SettingsSection.PLAYBACK -> Res.string.settings_section_playback_about
        SettingsSection.ORGANISE -> Res.string.settings_section_organise_about
        SettingsSection.CHANNELS -> Res.string.settings_section_channels_about
        SettingsSection.APPEARANCE -> Res.string.settings_section_appearance_about
        SettingsSection.BUTTONS -> Res.string.settings_section_buttons_about
        SettingsSection.PEOPLE -> Res.string.settings_section_people_about
        SettingsSection.APPLICATION -> Res.string.settings_section_application_about
    }

private val ARROWS = setOf(FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right)

internal val PANEL_WIDTH = 360.dp
internal val PANEL_TOP = 14.dp
internal val PANEL_END = 16.dp
private val PANEL_MARGIN = 12.dp

/** From the edge of a line to its text, that of a [DenseListItem]. */
private val LINE_START = 12.dp

/** What the texts of a line have, the gap between them taken. */
private val LINE_ROOM = PANEL_WIDTH - PANEL_MARGIN * 2 - LINE_START * 2 - 16.dp

internal const val SETTING_ABOUT_TAG = "setting-about"
