package io.github.zimbrel.qorvel.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.Subtitles
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcSubtitleView
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcSubtitles
import io.github.zimbrel.qorvel.tv.player.media3.Media3SubtitleView

/**
 * The subtitles of [engine], over its picture: [modifier] gives them its place. Nothing is made as long as no subtitle track plays.
 *
 * @param raisedBy how far up they go, for what covers the bottom of the picture; less where the highest would leave it.
 * @param except those not to show: the ones of the last channel, until the engine is given the next.
 */
@Composable
fun SubtitleLayer(engine: PlaybackEngine<*>, raisedBy: Dp, modifier: Modifier = Modifier, except: Subtitles? = null) {
    val subtitles by engine.subtitles.collectAsState()
    val shown = subtitles?.takeUnless { it === except } ?: return
    val place = modifier.testTag(SUBTITLES_TAG).graphicsLayer { translationY = -raisedBy.toPx().coerceAtMost((shown.top ?: 1f) * size.height) }
    // Each engine draws its own.
    if (shown is LibVlcSubtitles) AndroidView(factory = ::LibVlcSubtitleView, place, update = { it.show(shown) })
    else AndroidView(factory = ::Media3SubtitleView, place, update = { it.show(shown) })
}

internal const val SUBTITLES_TAG = "subtitles"
