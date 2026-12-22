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
import io.github.zimbrel.qorvel.tv.player.media3.LightRenderersFactory
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine

/**
 * The engine of the live screen, set for the profile in use before it plays anything, and for the level of the device, which
 * [AppGraph.beforePlaying] reads. [playerFactory] builds its one player, which loads as [liveLoadControl] says; a test player in JVM tests.
 */
@OptIn(UnstableApi::class)
internal fun AppGraph.liveEngine(
    context: Context,
    playerFactory: (Context, RenderersFactory, LoadControl) -> ExoPlayer = { forPlayer, renderers, loadControl ->
        ExoPlayer.Builder(forPlayer, renderers).setLoadControl(loadControl).build()
    },
): PlaybackEngine<Surface> = Media3PlaybackEngine(
    context, okHttp, net.defaultUserAgent, streamGate,
    playerFactory = { playerFactory(it, LightRenderersFactory(it) { lastRenderLevel == RenderLevel.LIGHT }, liveLoadControl()) },
).also { engine ->
    trackLanguages().let { engine.setPreferredLanguages(it.audio, it.subtitles) }
}
