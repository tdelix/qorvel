package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import io.github.zimbrel.qorvel.resources.guide_remind
import io.github.zimbrel.qorvel.resources.guide_watch
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.list_watch_again
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.channels.shownNumber
import io.github.zimbrel.qorvel.tv.logo.ChannelLogo
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.inScreenMargin
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.themeName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.toTheEdges
import org.jetbrains.compose.resources.stringResource

/** What a button of the sheet of a programme does. */
internal enum class SheetAction {
    WATCH, WATCH_AGAIN, REMIND, FORGET, CLOSE;

    @Composable
    fun label(): String = stringResource(
        when (this) {
            WATCH -> Res.string.guide_watch
            WATCH_AGAIN -> Res.string.list_watch_again
            REMIND -> Res.string.guide_remind
            FORGET -> Res.string.guide_forget
            CLOSE -> Res.string.guide_close
        },
    )

    companion object {
        /**
         * Those of a programme that is [kind], the first one first under the remote. One that [wasToCome] when its sheet was opened keeps
         * the last button it had then: a remote that is on it is not to play anything.
         */
        fun of(kind: ProgrammeKind, hasReminder: Boolean, wasToCome: Boolean): List<SheetAction> = when (kind) {
            ProgrammeKind.ON_AIR -> listOfNotNull(WATCH, CLOSE.takeIf { wasToCome })
            ProgrammeKind.REPLAYABLE -> listOfNotNull(WATCH_AGAIN, CLOSE.takeIf { wasToCome })
            ProgrammeKind.TO_COME -> listOf(if (hasReminder) FORGET else REMIND, CLOSE)
            ProgrammeKind.OVER -> listOf(CLOSE)
        }
    }
}

/** A [programme] of [channel] and its [actions], the remote on the one at [button], in the middle of the screen, over all the rest, which is veiled; [about] completes it, and [help] says what the keys do. */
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
            ChannelLogo(logo, details.name, number, context.loader, 32.dp, Modifier.clearAndSetSemantics {})
            Line(listOfNotNull(number?.toString(), details.name, details.place.country?.let { countryTitle(it) }).joinToString(SEPARATOR), CadranColors.Text)
        }
        Text(
            programme.title ?: stringResource(Res.string.list_no_title),
            Modifier.padding(top = 9.dp, bottom = 5.dp),
            color = CadranColors.Text,
            style = cadranTitle(32.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        // What the guide says of its kind, as it writes it: what tells the theme of the channel.
        about.value?.categories?.firstOrNull()?.let { Line(it, CadranColors.TextSecondary) }
        val length = stringResource(Res.string.guide_minutes, (programme.stop - programme.start).inWholeMinutes)
        Line(listOfNotNull(LocalFormats.current.hours(programme, context.now), length, themeName(details.place.theme)).joinToString(SEPARATOR), accent)
        about.value?.summary?.let {
            Text(
                it,
                Modifier.padding(top = 9.dp),
                color = CadranColors.TextSecondary,
                style = cadranText(13.sp).copy(fontStyle = FontStyle.Italic, lineHeight = 1.4.em),
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.padding(top = 13.dp), Arrangement.spacedBy(10.dp)) {
            actions.forEachIndexed { index, action -> Button(action, isUnderRemote = index == button, isAlone = actions.size == 1) }
        }
        help?.let { Text(it, Modifier.padding(top = 9.dp), color = CadranColors.TextSecondary, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun Line(text: String, color: Color) = Text(text, color = color, style = cadranText(13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun Button(action: SheetAction, isUnderRemote: Boolean, isAlone: Boolean) {
    val accent = if (isUnderRemote) MaterialTheme.colorScheme.primary else CadranColors.TextSecondary
    val shape = RoundedCornerShape(6.dp)
    Row(
        Modifier
            .semantics { selected = isUnderRemote }
            .then(if (isUnderRemote && !isAlone) Modifier.background(CadranColors.SurfaceActive, shape) else Modifier)
            .border(1.dp, if (isUnderRemote) accent else CadranColors.HairlineStrong, shape)
            .padding(horizontal = 14.dp, vertical = 5.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        if (action == SheetAction.WATCH_AGAIN) ReplaySign(accent, size = 9.dp)
        Line(action.label(), accent)
    }
}

private val VEIL = Color(0xB8050A12)

internal const val GUIDE_SHEET_TAG = "guide-sheet"
