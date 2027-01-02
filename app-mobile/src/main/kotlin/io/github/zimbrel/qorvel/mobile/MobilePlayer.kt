package io.github.zimbrel.qorvel.mobile

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.zimbrel.qorvel.tv.player.media3.LightRenderersFactory

/** The player of the channels and the movies: a device that [isLight] has no picture larger than 1080p decoded by software. */
@OptIn(UnstableApi::class)
internal fun player(context: Context, isLight: () -> Boolean): ExoPlayer = ExoPlayer.Builder(context, LightRenderersFactory(context, isLight = isLight)).build()
