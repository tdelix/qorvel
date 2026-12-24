package io.github.zimbrel.qorvel.core.sources

import kotlinx.io.RawSink
import kotlinx.io.Source
import kotlinx.io.asInputStream
import kotlinx.io.asOutputStream
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal actual fun Source.gunzipped(): Source = GZIPInputStream(asInputStream(), BUFFER_BYTES).asSource().buffered()

internal actual fun RawSink.gzipping(): RawSink = FastGzip(buffered().asOutputStream()).asSink()

private class FastGzip(out: OutputStream) : GZIPOutputStream(out, BUFFER_BYTES) {
    init {
        def.setLevel(Deflater.BEST_SPEED)
    }
}

private const val BUFFER_BYTES = 64 * 1024
