package io.github.zimbrel.qorvel.tv.live

import android.content.Context
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.RenderersFactory
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.SwitchingEngine
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.LightRenderersFactory
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine

/**
 * The engine of the live screen, set for the profile in use before it plays anything, and for the level of the device, which
 * [AppGraph.beforePlaying] reads. [playerFactory] builds its one Media3 player, which loads as [liveLoadControl] says for
 * the [maxMemory] Android lets the app take; a test player in JVM
 * tests, as [libVlc] builds another engine there. Both engines share the one gate of the app: no stream of one opens beside one of the other.
 */
@OptIn(UnstableApi::class)
internal fun AppGraph.liveEngine(
    context: Context,
    libVlc: () -> PlaybackEngine<Surface> = { LibVlcPlaybackEngine(context, okHttp, net.defaultUserAgent, streamGate) },
    maxMemory: Long = Runtime.getRuntime().maxMemory(),
    playerFactory: (Context, RenderersFactory, LoadControl) -> ExoPlayer = { forPlayer, renderers, loadControl ->
        ExoPlayer.Builder(forPlayer, renderers).setLoadControl(loadControl).build()
    },
): PlaybackEngine<Surface> = SwitchingEngine(
    Media3PlaybackEngine(
        context, okHttp, net.defaultUserAgent, streamGate, keptOpenings, filmOpenings,
        playerFactory = {
            val isLight = { lastRenderLevel == RenderLevel.LIGHT }
            playerFactory(it, LightRenderersFactory(it, isLight = isLight), liveLoadControl(maxMemory, isLight = isLight))
        },
    ),
    isLibVlcSpent = { streamGate.stuckEngines >= MOST_STUCK },
    libVlc = libVlc,
).also { engine ->
    trackLanguages().let { engine.setPreferredLanguages(it.audio, it.subtitles) }
}

/** Each engine of libVLC that is left stuck keeps its threads and its memory until the process ends: past this many, none is built again. */
private const val MOST_STUCK = 2
