package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages

/** Tells the engine which languages the profile in use wants: before its first stream, and as they change, what plays going on in them. */
fun PlaybackEngine<*>.want(tracks: TrackLanguages) = setPreferredLanguages(tracks.audio, tracks.subtitles)
