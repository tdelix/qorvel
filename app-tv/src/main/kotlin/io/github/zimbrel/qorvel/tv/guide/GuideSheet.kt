package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.guide_forget
import io.github.zimbrel.qorvel.resources.guide_minutes
import io.github.zimbrel.qorvel.resources.guide_playlists
import io.github.zimbrel.qorvel.resources.guide_remind
import io.github.zimbrel.qorvel.resources.guide_sheet_help_scroll
import io.github.zimbrel.qorvel.resources.guide_watch
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.list_watch_again
import io.github.zimbrel.qorvel.resources.menu_remove_recent
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.channels.shownNumber
import io.github.zimbrel.qorvel.tv.logo.ChannelLogo
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.actsAt
import io.github.zimbrel.qorvel.tv.ui.inScreenMargin
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.themeName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import io.github.zimbrel.qorvel.tv.ui.toTheEdges
import org.jetbrains.compose.resources.stringResource

/** What a button of the sheet of a programme does. */
internal enum class SheetAction {
    WATCH, WATCH_AGAIN, REMIND, FORGET,

    /** Opens the menu of what the playlists may do of the channel. */
    PLAYLISTS,

    /** Takes the channel out of those watched last. */
    REMOVE_FROM_RECENT, CLOSE;

    @Composable
    fun label(): String = stringResource(
        when (this) {
            WATCH -> Res.string.guide_watch
            WATCH_AGAIN -> Res.string.list_watch_again
            REMIND -> Res.string.guide_remind
            FORGET -> Res.string.guide_forget
            PLAYLISTS -> Res.string.guide_playlists
            REMOVE_FROM_RECENT -> Res.string.menu_remove_recent
            CLOSE -> Res.string.guide_close
        },
    )

    companion object {
        /**
         * Those of a programme that is [kind], the first one first under the remote. One that [wasToCome] when its sheet was opened keeps
         * the last button it had then: a remote that is on it is not to play anything. [hasPlaylists]: the channel may go to the playlists from there; [isRecent]: it is
         * in the group of those watched last, and may leave it.
         */
        fun of(kind: ProgrammeKind, hasReminder: Boolean, wasToCome: Boolean, hasPlaylists: Boolean = false, isRecent: Boolean = false): List<SheetAction> {
            val more = listOfNotNull(PLAYLISTS.takeIf { hasPlaylists }, REMOVE_FROM_RECENT.takeIf { isRecent })
            return when (kind) {
                ProgrammeKind.ON_AIR -> listOf(WATCH) + more + listOfNotNull(CLOSE.takeIf { wasToCome })
                ProgrammeKind.REPLAYABLE -> listOf(WATCH_AGAIN) + more + listOfNotNull(CLOSE.takeIf { wasToCome })
                ProgrammeKind.TO_COME -> listOf(if (hasReminder) FORGET else REMIND) + more + CLOSE
                ProgrammeKind.OVER -> listOf(CLOSE) + more
            }
        }
    }
}

/**
 * What Up and Down do on an open sheet whose text is longer than the room it has: they scroll it, a line or two for a press, less for each
 * repeat of a key held down, so that it runs on without leaping. Nothing else of the sheet moves.
 */
@Stable
internal class SheetScroll(val state: ScrollState, private val press: Float, private val repeat: Float) {
    /** Down reads on, Up reads back; what is not there to scroll is left as it is. */
    fun by(down: Boolean, isHeld: Boolean) {
        state.dispatchRawDelta((if (isHeld) repeat else press) * if (down) 1f else -1f)
    }

    /** Whether the text goes beyond what the sheet shows. */
    val isScrollable: Boolean get() = state.maxValue > 0
}

@Composable
internal fun rememberSheetScroll(): SheetScroll {
    val state = rememberScrollState()
    val density = LocalDensity.current
    return remember(state, density) { SheetScroll(state, with(density) { 36.dp.toPx() }, with(density) { 12.dp.toPx() }) }
}

/**
 * A [programme] of [channel] and its [actions], the remote on the one at [button], in the middle of the screen, over all the rest, which is veiled;
 * [about] completes it, and [help] says what the keys do. It is as high as its text, in the room the screen leaves it: past that, the title, the
 * hours and the buttons stay and the summary, which is all there, is read on with [scroll]. A title cut short is given whole at the head of it.
 */
@Composable
internal fun GuideSheet(
    channel: Channel,
    details: EffectiveChannel,
    programme: ListedProgramme,
    actions: List<SheetAction>,
    button: Int,
    about: State<ShownProgramme?>,
    context: GuideContext,
    help: String? = null,
    scroll: SheetScroll = rememberSheetScroll(),
) = Box(Modifier.toTheEdges().fillMaxSize().background(VEIL).inScreenMargin(), Alignment.Center) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.padding(vertical = 16.dp).width(500.dp).testTag(GUIDE_SHEET_TAG)
            .background(CadranColors.Banner, shape).border(1.dp, accent, shape).padding(horizontal = 28.dp, vertical = 23.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val logo by context.reads.logoUrl(channel, context.logos)
            val number = details.shownNumber(context.showsNumbers)
            ChannelLogo(logo, details.name, number, context.loader, 32.dp, Modifier.clearAndSetSemantics {}, beforeAsking = context.reads::awaitRest)
            Line(listOfNotNull(number?.toString(), details.name, details.place.country?.let { countryTitle(it) }).joinToString(SEPARATOR), CadranColors.Text)
        }
        val title = programme.title ?: stringResource(Res.string.list_no_title)
        var isTitleCut by remember(title) { mutableStateOf(false) }
        Text(
            title,
            Modifier.padding(top = 9.dp, bottom = 5.dp),
            color = CadranColors.Text,
            style = cadranTitle(32.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { isTitleCut = it.hasVisualOverflow },
        )
        // What the guide says of its kind, as it writes it: what tells the theme of the channel.
        about.value?.categories?.firstOrNull()?.let { Line(it, CadranColors.TextSecondary) }
        val length = stringResource(Res.string.guide_minutes, (programme.stop - programme.start).inWholeMinutes)
        Line(listOfNotNull(LocalFormats.current.hours(programme, context.now), length, themeName(details.place.theme)).joinToString(SEPARATOR), accent)
        val summary = about.value?.summary
        LaunchedEffect(Unit) { scroll.state.scrollTo(0) }
        if (summary != null || isTitleCut) Box(Modifier.weight(1f, fill = false).padding(top = 9.dp)) {
            // The signs have their own room, once there is something to read on.
            Column(Modifier.verticalScroll(scroll.state).padding(end = if (scroll.isScrollable) 16.dp else 0.dp)) {
                // Read once, by the title above.
                if (isTitleCut) Text(title, Modifier.padding(bottom = 6.dp).clearAndSetSemantics {}, color = CadranColors.Text, style = cadranText(13.sp).copy(lineHeight = 1.4.em))
                summary?.let {
                    // Read aloud as it comes: neither the arrows nor the buttons say it.
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = CadranColors.TextSecondary, style = cadranText(13.sp).copy(fontStyle = FontStyle.Italic, lineHeight = 1.4.em))
                }
            }
            if (scroll.state.canScrollBackward) MoreSign(isUp = true, Modifier.align(Alignment.TopEnd))
            if (scroll.state.canScrollForward) MoreSign(isUp = false, Modifier.align(Alignment.BottomEnd))
        }
        // On a second line in the languages where they do not all fit on one.
        FlowRow(Modifier.padding(top = 13.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(8.dp)) {
            actions.forEachIndexed { index, action -> Button(action, isUnderRemote = index == button) }
        }
        val keys = listOfNotNull(help, stringResource(Res.string.guide_sheet_help_scroll).takeIf { scroll.isScrollable }).joinToString(SEPARATOR)
        keys.takeIf { it.isNotEmpty() }?.let { Text(it, Modifier.padding(top = 9.dp), color = CadranColors.TextSecondary, style = helpText(), maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

/** A small arrow at the edge of the summary that says there is more beyond it, up or down. */
@Composable
internal fun MoreSign(isUp: Boolean, modifier: Modifier, behind: Color = CadranColors.Banner, color: Color = CadranColors.TextSecondary) {
    Canvas(modifier.background(behind).padding(2.dp).width(12.dp).height(8.dp)) {
        val path = Path().apply {
            if (isUp) {
                moveTo(0f, size.height); lineTo(size.width / 2, 0f); lineTo(size.width, size.height)
            } else {
                moveTo(0f, 0f); lineTo(size.width / 2, size.height); lineTo(size.width, 0f)
            }
            close()
        }
        drawPath(path, color)
    }
}

@Composable
private fun Line(text: String, color: Color) = Text(text, color = color, style = cadranText(13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)

/** Filled under the remote, as any other of the app. */
@Composable
private fun Button(action: SheetAction, isUnderRemote: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val color = if (isUnderRemote) CadranColors.OnAccent else CadranColors.TextSecondary
    val shape = RoundedCornerShape(6.dp)
    Row(
        Modifier
            .semantics { selected = isUnderRemote }
            .then(if (isUnderRemote) Modifier.actsAt(isHeldToo = false).background(accent, shape) else Modifier)
            .border(1.dp, if (isUnderRemote) accent else CadranColors.HairlineStrong, shape)
            .padding(horizontal = 14.dp, vertical = 5.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        if (action == SheetAction.WATCH_AGAIN) ReplaySign(color, size = 9.dp)
        Line(action.label(), color)
    }
}

private val VEIL = Color(0xB8050A12)

internal const val GUIDE_SHEET_TAG = "guide-sheet"
