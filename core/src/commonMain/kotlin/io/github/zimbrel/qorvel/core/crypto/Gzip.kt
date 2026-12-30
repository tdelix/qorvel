package io.github.zimbrel.qorvel.core.crypto

import kotlinx.io.RawSink
import kotlinx.io.Sink
import kotlinx.io.Source

/** Writes [content] to [to] in gzip, and returns how many bytes [content] had. */
internal expect fun gzip(content: Source, to: RawSink): Long

/**
 * Writes to [to] the [size] bytes that [content], of [compressedSize] bytes, holds in gzip. Refused as soon as it gives more, at its end when it
 * gave fewer, and when it is not one gzip member with the shortest header and nothing after.
 */
internal expect fun gunzip(content: Source, compressedSize: Int, to: Sink, size: Long)

/** As [gunzip], for whoever does not know what comes out: refused as soon as it is more than [limit] bytes. */
internal expect fun gunzipUpTo(limit: Long, content: Source, compressedSize: Int, to: Sink)
