package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef

/**
 * The item to play [stream] now: its address is composed by [reader] on every call (Xtream from the
 * vault's credentials, Stalker by `create_link`) and never kept; [headers] are the channel's
 * VLC options.
 */
suspend fun playbackItem(reader: SourceReader, stream: StreamRef, headers: Map<String, String>, secrets: SourceSecrets): PlaybackItem =
    PlaybackItem(reader.playbackUrl(stream, secrets), playbackHeaders(headers))
