package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_current
import io.github.zimbrel.qorvel.resources.settings_colors
import io.github.zimbrel.qorvel.resources.settings_colors_accent
import io.github.zimbrel.qorvel.resources.settings_colors_accent_place
import io.github.zimbrel.qorvel.resources.settings_colors_background
import io.github.zimbrel.qorvel.resources.settings_colors_black
import io.github.zimbrel.qorvel.resources.settings_colors_hue
import io.github.zimbrel.qorvel.resources.settings_colors_hue_at
import io.github.zimbrel.qorvel.resources.settings_colors_ink
import io.github.zimbrel.qorvel.resources.settings_colors_night
import io.github.zimbrel.qorvel.resources.settings_colors_original
import io.github.zimbrel.qorvel.resources.settings_colors_preview
import io.github.zimbrel.qorvel.resources.settings_colors_preview_channel
import io.github.zimbrel.qorvel.resources.settings_colors_preview_other
import io.github.zimbrel.qorvel.resources.settings_colors_preview_programme
import io.github.zimbrel.qorvel.resources.settings_colors_slate
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.TitleAboveLines
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.theme.freeAccent
import io.github.zimbrel.qorvel.tv.ui.theme.readableAccent
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The choice of the colours, over the settings, with what they make of a list and of the banner beside it. They apply at once, to every
 * screen: what has the accent here is already drawn in the one in use.
 *
 * @param colors those in use.
 * @param inset where the channel that plays on under it has its picture.
 * @param onChoose stores the colours, and calls back when it could not, or once it did.
 */
@Composable
internal fun BoxScope.ColorsSetting(colors: ChosenColors, level: RenderLevel, inset: LiveInset?, onChoose: (ChosenColors, onFailed: () -> Unit, onDone: () -> Unit) -> Unit, onClose: () -> Unit) {
    val inUse by rememberUpdatedState(colors)
    var state by remember { mutableStateOf(openColors(colors)) }
    // What was chosen here and is still to come back in [colors]: anything else there is from another device.
    val awaited = remember { mutableListOf<ChosenColors>() }
    var former by remember { mutableStateOf(colors) }
    LaunchedEffect(colors) {
        val at = awaited.indexOf(colors)
        if (at >= 0) awaited.subList(0, at + 1).clear() else state = state.received(former, colors)
        former = colors
    }
    val press = { key: ColorsKey ->
        val before = state.chosen
        state = stepColors(state, key)
        val asked = state.chosen
        // Unless others were asked for since: what becomes of those is still to come.
        if (asked != before) {
            awaited += asked
            onChoose(asked, { awaited -= asked; if (state.chosen == asked) state = state.copy(chosen = inUse) }) { if (state.chosen == asked) awaited.clear() }
        }
    }
    BackHandler(onBack = onClose)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val direction = LocalLayoutDirection.current
    Box(
        Modifier
            .fillMaxSize()
            .testTag(COLORS_TAG)
            // All of them: what is under it is not to be reached meanwhile.
            .onKeyEvent { event ->
                val key = colorsKey(event.key, direction) ?: return@onKeyEvent false
                if (event.type == KeyEventType.KeyDown && (key != ColorsKey.OK || event.nativeKeyEvent.repeatCount == 0)) press(key)
                true
            }
            .focusRequester(focus)
            .focusable(),
    )
    val spoken = state.spoken()
    Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = spoken })
    val swatch = if (inset == null) 28.dp else 24.dp
    TitleAboveLines(stringResource(Res.string.settings_colors), Modifier.padding(start = SETTINGS_START).clearAndSetSemantics {})
    Column(
        Modifier.padding(start = SETTINGS_START, top = LINES_TOP).width(settingsWidth(hasInset = inset != null)).clearAndSetSemantics {},
        Arrangement.spacedBy(6.dp),
    ) {
        ChoiceRow(Res.string.settings_colors_accent, state.row == ColorsRow.ACCENT, level) {
            Row(Modifier.width(378.dp), Arrangement.SpaceBetween) {
                ACCENTS.forEachIndexed { index, accent ->
                    Swatch(readableAccent(accent), swatch, CircleShape, isChosen = accent == state.chosen.accent, isUnderRemote = state.row == ColorsRow.ACCENT && state.place == index)
                }
            }
        }
        ChoiceRow(Res.string.settings_colors_hue, state.row == ColorsRow.HUE, level) { Hues(state.hue, state.isFree, isUnderRemote = state.row == ColorsRow.HUE) }
        ChoiceRow(Res.string.settings_colors_background, state.row == ColorsRow.BACKGROUND, level) {
            // On two lines where the longest names need it.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                CadranBackground.entries.forEachIndexed { index, background ->
                    BackgroundChoice(background, isChosen = background == state.chosen.background, isUnderRemote = state.row == ColorsRow.BACKGROUND && state.place == index)
                }
            }
        }
        ChoiceRow(label = null, state.row == ColorsRow.ORIGINAL, level) {
            val color = if (state.row == ColorsRow.ORIGINAL) MaterialTheme.colorScheme.primary else CadranColors.HairlineStrong
            Text(
                stringResource(Res.string.settings_colors_original),
                Modifier.border(1.dp, color, RoundedCornerShape(CadranRadius.RowMax)).padding(horizontal = 11.dp, vertical = 5.dp),
                color = if (state.row == ColorsRow.ORIGINAL) color else CadranColors.Text,
                style = cadranText(11.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Preview(state.chosen, Modifier.align(Alignment.TopEnd).padding(top = inset?.let { it.bottom + 14.dp } ?: 150.dp, end = 30.dp).width(235.dp).clearAndSetSemantics {})
}

/** Right to left, the arrows go to what they point at. */
internal fun colorsKey(key: Key, direction: LayoutDirection): ColorsKey? = when (key) {
    Key.DirectionUp -> ColorsKey.UP
    Key.DirectionDown -> ColorsKey.DOWN
    Key.DirectionLeft -> if (direction == LayoutDirection.Ltr) ColorsKey.LEFT else ColorsKey.RIGHT
    Key.DirectionRight -> if (direction == LayoutDirection.Ltr) ColorsKey.RIGHT else ColorsKey.LEFT
    in OK_KEYS -> ColorsKey.OK
    else -> null
}

/** What to read aloud of what the remote is on. */
@Composable
private fun ColorsState.spoken(): String {
    val (said, isChosen) = when (row) {
        ColorsRow.ACCENT -> stringResource(Res.string.settings_colors_accent_place, place + 1, ACCENTS.size) to (ACCENTS[place] == chosen.accent)
        ColorsRow.HUE -> stringResource(Res.string.settings_colors_hue_at, hue) to (freeAccent(hue) == chosen.accent)
        ColorsRow.BACKGROUND -> CadranBackground.entries[place].let { "${stringResource(Res.string.settings_colors_background)} : ${stringResource(it.title)}" to (it == chosen.background) }
        ColorsRow.ORIGINAL -> stringResource(Res.string.settings_colors_original) to false
    }
    return if (isChosen) "$said, ${stringResource(Res.string.profiles_current)}" else said
}

@Composable
private fun ChoiceRow(label: StringResource?, isUnderRemote: Boolean, level: RenderLevel, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else 8.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (isUnderRemote) Modifier.background(CadranColors.Surface, shape).border(1.dp, CadranColors.HairlineStrong, shape) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        Arrangement.spacedBy(7.dp),
    ) {
        if (label != null) Text(stringResource(label), color = CadranColors.Text, style = cadranText(12.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1)
        content()
    }
}

/** [isChosen] has a white edge; [isUnderRemote], a ring of the accent off it. */
@Composable
private fun Swatch(color: Color, size: Dp, shape: Shape, isChosen: Boolean, isUnderRemote: Boolean, modifier: Modifier = Modifier) = Box(
    modifier
        .size(size)
        .ring(isUnderRemote, shape)
        .padding(3.dp)
        .background(color, shape)
        .then(if (isChosen) Modifier.border(1.5.dp, Color.White, shape) else Modifier),
)

@Composable
private fun Modifier.ring(isUnderRemote: Boolean, shape: Shape): Modifier = if (isUnderRemote) border(1.5.dp, MaterialTheme.colorScheme.primary, shape) else this

/** Every hue there is, and the [hue] the choice is at: that in use where it [isChosen], near the accent otherwise. */
@Composable
private fun Hues(hue: Int, isChosen: Boolean, isUnderRemote: Boolean) = BoxWithConstraints(Modifier.fillMaxWidth().height(THUMB), Alignment.CenterStart) {
    val track = remember { (0..360 step 60).map { readableAccent(freeAccent(it % 360)) } }
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(Modifier.fillMaxWidth().height(8.dp).background(Brush.horizontalGradient(if (isRtl) track.reversed() else track), RoundedCornerShape(4.dp)))
    Swatch(readableAccent(freeAccent(hue)), THUMB, CircleShape, isChosen, isUnderRemote, Modifier.offset(x = (maxWidth - THUMB) * (hue / 360f)))
}

@Composable
private fun BackgroundChoice(background: CadranBackground, isChosen: Boolean, isUnderRemote: Boolean) {
    val shape = RoundedCornerShape(CadranRadius.RowMax)
    Row(
        Modifier
            .ring(isUnderRemote, RoundedCornerShape(CadranRadius.Card))
            .padding(3.dp)
            .border(1.dp, if (isChosen) Color.White else CadranColors.HairlineStrong, shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        Box(Modifier.size(15.dp).background(background.color, RoundedCornerShape(4.dp)).border(1.dp, CadranColors.TagBorder, RoundedCornerShape(4.dp)))
        Text(stringResource(background.title), color = CadranColors.Text, style = cadranText(11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A list and a banner in the colours [chosen], on their background. */
@Composable
private fun Preview(chosen: ChosenColors, modifier: Modifier) {
    val accent = remember(chosen.accent) { chosen.drawnAccent }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.background(chosen.background.color, shape).border(1.dp, CadranColors.HairlineStrong, shape).padding(12.dp)) {
        Text(stringResource(Res.string.settings_colors_preview), Modifier.padding(bottom = 6.dp), color = CadranColors.TextSecondary, style = cadranText(9.sp))
        val programme = stringResource(Res.string.settings_colors_preview_programme)
        PreviewLine("11", stringResource(Res.string.settings_colors_preview_channel), programme, accent)
        PreviewLine("12", stringResource(Res.string.settings_colors_preview_other), programme, null)
        Row(
            Modifier.padding(top = 11.dp).fillMaxWidth().border(1.dp, accent, RoundedCornerShape(topStart = 34.dp, bottomStart = 34.dp, topEnd = 7.dp, bottomEnd = 7.dp)).padding(5.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(48.dp).drawBehind {
                    val stroke = Stroke(size.width * 0.08f, cap = StrokeCap.Round)
                    val inner = Size(size.width - stroke.width * 2, size.height - stroke.width * 2)
                    drawArc(CadranColors.Hairline, 0f, 360f, useCenter = false, Offset(stroke.width, stroke.width), inner, style = stroke)
                    drawArc(accent, -90f, 218f, useCenter = false, Offset(stroke.width, stroke.width), inner, style = stroke)
                },
                Alignment.Center,
            ) { Text("11", color = CadranColors.Text, style = cadranTitle(16.sp)) }
            Column(Modifier.weight(1f)) {
                Text(stringResource(Res.string.settings_colors_preview_channel), color = accent, style = cadranText(8.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(programme, color = CadranColors.Text, style = cadranTitle(13.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Under the remote in [accent], when there is one. */
@Composable
private fun PreviewLine(number: String, channel: String, programme: String, accent: Color?) = Row(
    Modifier
        .fillMaxWidth()
        .heightIn(min = 31.dp)
        .then(if (accent != null) RoundedCornerShape(5.dp).let { Modifier.background(CadranColors.SurfaceActive, it).border(1.dp, accent, it) } else Modifier)
        .padding(horizontal = 7.dp, vertical = 3.dp),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterVertically,
) {
    Text(number, color = accent ?: CadranColors.TextSecondary, style = cadranTitle(11.sp), maxLines = 1)
    Text(channel, color = CadranColors.Text, style = cadranText(11.sp), maxLines = 1)
    Spacer(Modifier.weight(1f))
    Text(programme, color = CadranColors.TextSecondary, style = cadranText(9.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
}

internal val CadranBackground.title: StringResource
    get() = when (this) {
        CadranBackground.NIGHT -> Res.string.settings_colors_night
        CadranBackground.SLATE -> Res.string.settings_colors_slate
        CadranBackground.BLACK -> Res.string.settings_colors_black
        CadranBackground.INK -> Res.string.settings_colors_ink
    }

private val THUMB = 24.dp

internal const val COLORS_TAG = "colours"
