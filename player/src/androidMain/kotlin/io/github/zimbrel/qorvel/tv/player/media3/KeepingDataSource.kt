package io.github.zimbrel.qorvel.tv.player.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import io.github.zimbrel.qorvel.tv.player.FileStamp
import io.github.zimbrel.qorvel.tv.player.OpeningInUse
import io.github.zimbrel.qorvel.tv.player.StaleOpeningException
import java.io.InterruptedIOException

/**
 * [upstream], asked only for what [opening] does not hold, from the first byte missing to the end: as many requests as without it, or fewer.
 *
 * @param pause waits for as many milliseconds, unless its thread is interrupted, which is how Media3 cancels a load.
 */
@OptIn(UnstableApi::class)
internal class KeepingDataSource(
    private val upstream: DataSource,
    private val opening: OpeningInUse,
    private val pause: (Long) -> Unit = Thread::sleep,
) : DataSource {
    private var spec: DataSpec? = null
    private var position = 0L
    private var isUsed = false
    private var isAsked = false

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        position = dataSpec.position
        isAsked = false
        isUsed = opening.load()
        // Where a move is due, whether this is it is told between now and the first read.
        val length = if (opening.pieceAt(position) != null || opening.isMoveDue(position)) opening.length() else null
        return if (length != null) length - position else ask(dataSpec)
    }

    private fun ask(whole: DataSpec): Long {
        if (isUsed && opening.isMoveDue(position)) letItMove()
        isAsked = true
        val length = try {
            upstream.open(whole.subrange(position - whole.position))
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            // A part past the end of a file that is shorter now.
            if (e.responseCode == NO_SUCH_PART && isUsed) opening.answered(null)
            throw e
        }
        if (isUsed) opening.answered(upstream.responseHeaders.stamp())
        return length
    }

    /** A request made now would be dropped at once, and the one that matters would wait for its turn after it. */
    private fun letItMove() {
        opening.moved()
        try {
            pause(MOVE_MS)
        } catch (e: InterruptedException) {
            throw InterruptedIOException(e.message)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!isAsked) {
            val held = opening.pieceAt(position)
            if (held != null) {
                val from = (position - held.start).toInt()
                val count = minOf(length, held.bytes.size - from)
                held.bytes.copyInto(buffer, offset, from, from + count)
                position += count
                return count
            }
            if (opening.length() == position) return C.RESULT_END_OF_INPUT
            ask(checkNotNull(spec) { "not open" })
        }
        val count = upstream.read(buffer, offset, length)
        if (count > 0) {
            if (isUsed) opening.received(position, buffer, offset, count)
            position += count
        }
        return count
    }

    override fun getUri(): Uri? = if (isAsked) upstream.uri else spec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = if (isAsked) upstream.responseHeaders else emptyMap()

    override fun close() {
        spec = null
        if (isAsked) upstream.close()
        isAsked = false
    }

    private companion object {
        const val NO_SUCH_PART = 416

        /** Far more than the player takes to move once it knows the film, and no more than that request would have cost. */
        const val MOVE_MS = 300L

        /** Null for an answer that does not tell how long the file is, or gives no part of it. */
        fun Map<String, List<String>>.stamp(): FileStamp? {
            fun header(name: String) = entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()?.trim()
            val length = header("Content-Range")?.substringAfterLast('/', "")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            return FileStamp(length, header("ETag"), header("Last-Modified"))
        }
    }
}

/**
 * The extractors of Media3, which tell [opening] once they know the film, that is when they read nothing more but its pictures and its sound,
 * and once they know its tracks too: the player waits for both before it moves to where the film is to start.
 *
 * @param onKnown told which of them knows the film, when it does.
 */
@OptIn(UnstableApi::class)
internal class KnowingExtractors(
    private val opening: OpeningInUse,
    private val factory: ExtractorsFactory = DefaultExtractorsFactory(),
    private val onKnown: (Extractor) -> Unit = {},
) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = factory.createExtractors().knowing()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> = factory.createExtractors(uri, responseHeaders).knowing()

    private fun Array<Extractor>.knowing(): Array<Extractor> = Array(size) { Knowing(this[it]) }

    @Deprecated("As Media3 has it")
    override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory = apply {
        @Suppress("DEPRECATION")
        factory.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
    }

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory = apply { factory.setSubtitleParserFactory(subtitleParserFactory) }

    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecs: Int): ExtractorsFactory =
        apply { factory.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs) }

    override fun setParseHagcMetadata(parseHagcMetadata: Boolean): ExtractorsFactory = apply { factory.setParseHagcMetadata(parseHagcMetadata) }

    private inner class Knowing(private val extractor: Extractor) : Extractor {
        private var isKnown = false
        private var areTracksTold = false
        private val untold = mutableSetOf<Int>()

        private fun readyIfAllIsTold() {
            if (isKnown && areTracksTold && untold.isEmpty()) opening.readyToMove()
        }

        override fun init(output: ExtractorOutput) = extractor.init(object : ExtractorOutput by output {
            override fun track(id: Int, type: Int): TrackOutput {
                val track = output.track(id, type)
                untold += id
                return Telling(track) {
                    if (untold.remove(id)) readyIfAllIsTold()
                }
            }

            override fun endTracks() {
                output.endTracks()
                areTracksTold = true
                readyIfAllIsTold()
            }

            override fun seekMap(seekMap: SeekMap) {
                opening.known()
                onKnown(extractor.underlyingImplementation)
                output.seekMap(seekMap)
                isKnown = true
                readyIfAllIsTold()
            }
        })

        override fun sniff(input: ExtractorInput): Boolean = extractor.sniff(input)

        override fun getSniffFailureDetails(): List<SniffFailure> = extractor.sniffFailureDetails

        override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int = extractor.read(input, seekPosition)

        /** Media3 calls it for each load that starts where the player moved, once its source is open and before it reads. */
        override fun seek(position: Long, timeUs: Long) {
            opening.moved()
            extractor.seek(position, timeUs)
        }

        override fun release() = extractor.release()

        override fun getUnderlyingImplementation(): Extractor = extractor.underlyingImplementation
    }

    /** [track], which calls [onTold] at each format. All is handed on by name: what an interface of Java does by default is not delegated. */
    private class Telling(private val track: TrackOutput, private val onTold: () -> Unit) : TrackOutput by track {
        override fun format(format: Format) {
            track.format(format)
            onTold()
        }

        override fun durationUs(durationUs: Long) = track.durationUs(durationUs)

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean): Int = track.sampleData(input, length, allowEndOfInput)

        override fun sampleData(data: ParsableByteArray, length: Int) = track.sampleData(data, length)
    }
}
