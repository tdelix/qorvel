package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_gaps_change
import io.github.zimbrel.qorvel.resources.guide_gaps_choose
import io.github.zimbrel.qorvel.resources.guide_gaps_chosen
import io.github.zimbrel.qorvel.resources.guide_gaps_done
import io.github.zimbrel.qorvel.resources.guide_gaps_none
import io.github.zimbrel.qorvel.resources.guide_gaps_undone
import io.github.zimbrel.qorvel.resources.settings_no_guide
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.PanelLine
import io.github.zimbrel.qorvel.tv.organize.PanelLines
import io.github.zimbrel.qorvel.tv.organize.TALL_LINE_HEIGHT
import io.github.zimbrel.qorvel.tv.organize.spoken
import org.jetbrains.compose.resources.stringResource

/** Those of the list of the profile: one that is hidden, or locked, is not to be named. */
internal fun GuideGaps.within(channels: Map<Channel, EffectiveChannel>) = GuideGaps(unmatched.filter { it in channels }, chosen.filterKeys { it in channels })

/**
 * The channels without a guide over the settings, then those the user gave one, [gaps] being [within] the [channels] of the list: OK on one
 * chooses its guide among [offers]. From a child's profile that takes the PIN: the guide is the same for everyone.
 */
@Composable
internal fun GuideGapsSetting(
    gaps: GuideGaps,
    channels: Map<Channel, EffectiveChannel>,
    offers: suspend (sourceId: String) -> List<GuideOffer>,
    organizer: ListOrganizer,
    level: RenderLevel,
    heightScale: Float,
    notice: ListNotice,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val write = rememberGestures(organizer, notice, asksEachTime = true)
    var choosing by remember { mutableStateOf<Channel?>(null) }
    val choose = stringResource(Res.string.guide_gaps_choose)
    val change = stringResource(Res.string.guide_gaps_change)
    val chosen = stringResource(Res.string.guide_gaps_chosen, CHOSEN)
    val items = remember(gaps) { gaps.unmatched + gaps.chosen.keys }
    // One at a time: there may be thousands, of which a few show.
    fun line(index: Int): PanelLine? {
        val channel = items.getOrNull(index) ?: return null
        val details = channels[channel]
        val guide = gaps.chosen[channel]
        return PanelLine(
            details?.number?.toString().orEmpty(), details?.name.orEmpty(), guide?.firstOrNull()?.let { chosen.replace(CHOSEN, it) }, if (guide == null) choose else change,
        )
    }
    val none = stringResource(Res.string.guide_gaps_none)
    SettingPanel(
        // Given a guide, or no longer, a channel changes its place: the remote stays in its own, on the next one.
        items, id = { it to (it in gaps.chosen) }, notice, onOk = { choosing = it }, onClose, spoken = { line(it)?.spoken() ?: none },
    ) {
        PanelLines(stringResource(Res.string.settings_no_guide), items.size, { index -> line(index) }, none, it, level, heightScale, asideWidth = 40.dp, modifier.width(440.dp).testTag(GUIDE_GAPS_TAG), TALL_LINE_HEIGHT)
    }
    choosing?.let { channel ->
        val name = channels[channel]?.name.orEmpty()
        GuideDialog(
            name, offers = { offers(channel.sourceId) }, isChosen = channel in gaps.chosen,
            onChoose = { guide ->
                choosing = null
                write(OrganizeGesture.ChooseGuide(channel, guide), Said(if (guide != null) Res.string.guide_gaps_done else Res.string.guide_gaps_undone, listOf(name)))
            },
            onCancel = { choosing = null },
        )
    }
}

/** Stands for the name of the guide, for its text to be read once. */
private const val CHOSEN = "\u0000"

internal const val GUIDE_GAPS_TAG = "guide-gaps"
