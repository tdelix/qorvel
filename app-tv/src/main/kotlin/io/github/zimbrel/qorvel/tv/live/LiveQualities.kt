package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_qualities
import io.github.zimbrel.qorvel.resources.live_qualities_watch
import io.github.zimbrel.qorvel.resources.live_quality_playing
import io.github.zimbrel.qorvel.resources.live_quality_unmarked
import io.github.zimbrel.qorvel.tv.organize.PanelLine
import io.github.zimbrel.qorvel.tv.organize.PanelLines
import io.github.zimbrel.qorvel.tv.organize.TALL_LINE_HEIGHT
import io.github.zimbrel.qorvel.tv.organize.spoken
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.ui.Told
import io.github.zimbrel.qorvel.tv.ui.theme.MAX_FONT_SCALE
import org.jetbrains.compose.resources.stringResource

/**
 * What there is to choose [of] the [line] playing, listed over its picture, the remote on the one at [selected]: its qualities in the order
 * they are played, or its [tracks], those of the stream as it was when they were listed.
 */
data class LivePanel<C : Any>(val line: C, val selected: Int, val of: BannerItem = BannerItem.QUALITIES, val tracks: List<PlaybackTrack> = emptyList())

/** The panel after a key, null once closed, and the index of the line chosen by OK. */
data class LivePanelStep<C : Any>(val panel: LivePanel<C>?, val chosen: Int? = null)

/** The panel of the [qualities] of the line of [state], on the one playing; none for a single quality, nor for a replay, which is the line's. */
fun <C : Any> openQualities(state: LiveState<C>, qualities: List<C>): LivePanel<C>? {
    if (qualities.size < 2 || state.replay != null) return null
    return LivePanel(state.channel, qualities.indexOf(state.variant ?: state.channel).coerceAtLeast(0))
}

/**
 * The panel after [action] of [keyCode] among [count] lines, read as navigation: Up and Down from one to the next, without going
 * round, OK chooses and closes, Back closes. Nothing else does anything.
 */
fun <C : Any> LivePanel<C>.step(count: Int, action: RemoteAction, keyCode: Int): LivePanelStep<C> = when {
    action == RemoteAction.GO_BACK -> LivePanelStep(null)
    action != RemoteAction.NAVIGATE -> LivePanelStep(this)
    keyCode == RemoteKeys.DPAD_UP -> LivePanelStep(copy(selected = (selected - 1).coerceAtLeast(0)))
    keyCode == RemoteKeys.DPAD_DOWN -> LivePanelStep(copy(selected = (selected + 1).coerceAtMost(count - 1)))
    keyCode == RemoteKeys.DPAD_CENTER -> LivePanelStep(null, chosen = selected)
    else -> LivePanelStep(this)
}

/** What to call each of [qualities] beside the others: its mark, [unmarked] without one, numbered in their order where several have the same. */
internal fun qualityNames(qualities: List<Variant>, unmarked: String): List<String> {
    val names = qualities.map { it.quality ?: unmarked }
    return names.mapIndexed { index, name ->
        if (names.count { it == name } == 1) name else "$name (${names.take(index + 1).count { it == name }})"
    }
}

/** [panel] over the picture: each quality of [details] with its mark, and the number [numberOf] gives it, if any, the one [playing] said so. */
@Composable
internal fun QualitiesPanelView(panel: LivePanel<Channel>, details: EffectiveChannel, playing: Channel, level: RenderLevel, numberOf: (Variant) -> Int?, modifier: Modifier) {
    val playingText = stringResource(Res.string.live_quality_playing)
    val watch = stringResource(Res.string.live_qualities_watch)
    val names = qualityNames(details.variants, stringResource(Res.string.live_quality_unmarked))
    val numbers = details.variants.map(numberOf)
    val lines = details.variants.mapIndexed { index, quality ->
        PanelLine(
            aside = numbers[index]?.toString().orEmpty(),
            title = names[index],
            detail = playingText.takeIf { quality.channel == playing },
            action = watch,
        )
    }
    val scale = LocalDensity.current.fontScale.coerceIn(1f, MAX_FONT_SCALE)
    val title = stringResource(Res.string.live_qualities)
    PanelLines(
        title, lines.size, lines::getOrNull, none = "", panel.selected, level, scale, asideWidth = if (numbers.any { it != null }) 44.dp else 0.dp,
        modifier.width(420.dp).testTag(QUALITIES_TAG), TALL_LINE_HEIGHT,
    )
    // The focus stays on the picture.
    Told(listOfNotNull(title, lines.getOrNull(panel.selected)?.spoken()).joinToString(", "))
}

internal const val QUALITIES_TAG = "live-qualities"
