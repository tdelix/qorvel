package io.github.zimbrel.qorvel.tv.player.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.extractor.ChunkIndexProvider
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractorInput
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import io.github.zimbrel.qorvel.tv.player.FilmPlaces
import java.io.EOFException
import java.io.IOException

/** The index of the film is not where it says, or is damaged: nobody can go where it alone leads. */
internal class BadIndexException(cause: Exception? = null) : IOException("no index", cause)

/**
 * The extractors of Media3, but for a Matroska film, whose index is only read once a move needs it, unless [isIndexFirst]: it is most often at
 * the end of the file, and the picture would wait for a request there, then for another one back.
 */
@OptIn(UnstableApi::class)
internal class LateIndexExtractors(private val places: FilmPlaces, private val isIndexFirst: () -> Boolean) : ExtractorsFactory {
    private val factory = DefaultExtractorsFactory()

    // As those of the factory, which does not tell them.
    private var subtitles: SubtitleParser.Factory = DefaultSubtitleParserFactory()
    private var parsesSubtitles = true
    private var parsesHagc = true

    override fun createExtractors(): Array<Extractor> = factory.createExtractors().late()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> = factory.createExtractors(uri, responseHeaders).late()

    private fun Array<Extractor>.late(): Array<Extractor> {
        val flags = (if (parsesSubtitles) 0 else MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA) or
            (if (parsesHagc) 0 else MatroskaExtractor.FLAG_DISABLE_HAGC_METADATA) or
            (if (isIndexFirst()) 0 else MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES)
        return Array(size) { at -> this[at].let { if (it is MatroskaExtractor) LateIndexExtractor(places, subtitles, flags) else it } }
    }

    @Deprecated("As Media3 has it")
    override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory = apply {
        parsesSubtitles = textTrackTranscodingEnabled
        @Suppress("DEPRECATION")
        factory.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
    }

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory = apply {
        subtitles = subtitleParserFactory
        factory.setSubtitleParserFactory(subtitleParserFactory)
    }

    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecs: Int): ExtractorsFactory =
        apply { factory.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs) }

    override fun setParseHagcMetadata(parseHagcMetadata: Boolean): ExtractorsFactory = apply {
        parsesHagc = parseHagcMetadata
        factory.setParseHagcMetadata(parseHagcMetadata)
    }
}

/**
 * Reads a Matroska film with the extractor of Media3, told by [flags] not to go to the index before the pictures. Such a film cannot be moved
 * in, says Media3; this one says it can. A move goes where [places] knows the pictures are, and to the index where it does not: that is read,
 * in the same load, then the place it tells is gone to. One request more than usual, once, after the one before is closed.
 */
@OptIn(UnstableApi::class)
internal class LateIndexExtractor(private val places: FilmPlaces, subtitles: SubtitleParser.Factory, flags: Int) : Extractor {
    private val film = Film(subtitles, flags)
    private val nowhere = PositionHolder()

    /** Where the player goes once the index is read, null while it is not to be. */
    private var wantedUs: Long? = null

    /** How long the file is, as far as is known. */
    private var length = C.LENGTH_UNSET.toLong()

    override fun init(output: ExtractorOutput) = film.init(object : ExtractorOutput by output {
        private var isPictureFollowed = false

        override fun track(id: Int, type: Int): TrackOutput {
            if (film.followed == null || type == C.TRACK_TYPE_VIDEO && !isPictureFollowed) film.followed = id
            if (type == C.TRACK_TYPE_VIDEO) isPictureFollowed = true
            return Followed(id, output.track(id, type))
        }

        override fun seekMap(seekMap: SeekMap) {
            (seekMap as? ChunkIndexProvider)?.chunkIndex?.let { index -> places.indexed(index.timesUs.zip(index.offsets.toTypedArray())) }
            // Told to be past the end of a file cut short: there is none.
            val index = film.indexAhead?.takeIf { length == C.LENGTH_UNSET.toLong() || it < length }
            output.seekMap(if (!seekMap.isSeekable && index != null && seekMap.durationUs != C.TIME_UNSET) Late(seekMap.durationUs, index) else seekMap)
        }
    })

    override fun sniff(input: ExtractorInput): Boolean = film.sniff(input)

    override fun getSniffFailureDetails(): List<SniffFailure> = film.sniffFailureDetails

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        length = input.length
        val wanted = wantedUs ?: return film.read(input, seekPosition)
        val place = try {
            readIndex(input)
            places.before(wanted) ?: throw BadIndexException()
        } catch (e: IOException) {
            // What the network does is no fault of the index.
            if (e !is BadIndexException && e !is ParserException && e !is EOFException) throw e
            throw noGood(e)
        } catch (e: RuntimeException) {
            // How Media3 tells of a size that starts with nothing but zeros.
            throw noGood(e)
        }
        film.seek(place, wanted)
        wantedUs = null
        seekPosition.position = place
        return Extractor.RESULT_SEEK
    }

    private fun noGood(cause: Exception): BadIndexException {
        places.indexIsBad()
        return cause as? BadIndexException ?: BadIndexException(cause)
    }

    /** Up to its end, and nothing after it. Cut short, it goes on from there the next time. */
    private fun readIndex(input: ExtractorInput) {
        if (input.position == film.indexAhead) {
            val id = ByteArray(Int.SIZE_BYTES)
            input.resetPeekPosition()
            input.peekFully(id, 0, id.size)
            input.resetPeekPosition()
            // Media3 would look for the next thing it knows, however far.
            if (!id.isId(CUES)) throw BadIndexException()
        }
        val isRead = film.read(WithinIndex(input), nowhere) == Extractor.RESULT_END_OF_INPUT && input.position == film.indexEnd
        if (!isRead || !places.indexed(film.entries())) throw BadIndexException()
    }

    /** Media3 calls it before it reads from where the player moved. */
    override fun seek(position: Long, timeUs: Long) {
        wantedUs = timeUs.takeIf { position == film.indexAhead && !places.leadsTo(timeUs) }
        film.seek(position, timeUs)
    }

    override fun release() = film.release()

    override fun getUnderlyingImplementation(): Extractor = film

    /** A film that lasts [durationUs], whose index is at [index]. */
    private inner class Late(private val durationUs: Long, private val index: Long) : SeekMap {
        override fun isSeekable() = true

        override fun getDurationUs() = durationUs

        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val place = if (places.leadsTo(timeUs) || places.isIndexBad) places.before(timeUs) else null
            return SeekMap.SeekPoints(SeekPoint(timeUs, place ?: index))
        }
    }

    /**
     * [track], whose pictures tell [places] where they are, when it is the one that leads. Its format says nothing of what the index and the
     * chapters add to it, which come sooner or later: the track the viewer chose would no longer be the same.
     */
    private inner class Followed(private val id: Int, track: TrackOutput) : ForwardingTrackOutput(track) {
        override fun format(format: Format) = super.format(format.buildUpon().setMetadata(null).build())

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            if (id == film.followed) places.loaded(timeUs, film.clusterAt.takeIf { flags and C.BUFFER_FLAG_KEY_FRAME != 0 })
            super.sampleMetadata(timeUs, flags, size, offset, cryptoData)
        }
    }

    /** [input], which ends with the index. */
    private inner class WithinIndex(private val input: ExtractorInput) : ForwardingExtractorInput(input) {
        private fun check(length: Int) {
            val end = film.indexEnd ?: return
            if (length < 0 || input.position + length > end) throw BadIndexException()
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (allowEndOfInput && input.position == film.indexEnd) return false
            check(length)
            return super.readFully(target, offset, length, allowEndOfInput)
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int) {
            check(length)
            super.readFully(target, offset, length)
        }

        override fun skipFully(length: Int) {
            check(length)
            super.skipFully(length)
        }
    }

    /** What Media3 reads, told as it goes: where the index and each cluster are, and what the index holds, which Media3 leaves out once late. */
    private class Film(subtitles: SubtitleParser.Factory, flags: Int) : MatroskaExtractor(subtitles, flags) {
        /** The track whose pictures tell where to start from: the first picture, or the first sound where there is none. */
        var followed: Int? = null

        /** Where what the last cluster holds starts: it is read from there as well as from its head, whose size is not told. */
        var clusterAt: Long? = null
            private set

        /** Where the index that is read ends. */
        var indexEnd: Long? = null
            private set

        private var segmentAt = 0L
        private var indexAt: Long? = null
        private var scaleNs = DEFAULT_SCALE_NS
        private var isIndexTold = false

        private val index = mutableMapOf<Int, MutableList<Pair<Long, Long>>>()
        private var timeUs: Long? = null
        private var track: Int? = null
        private var place: Long? = null

        /** Media3 went through it, and knows what it is worth. */
        private var isIndexRead = false

        /** Where the index is, null when it is not told, or was passed or read already. */
        val indexAhead: Long? get() = indexAt?.takeIf { !isIndexRead && it > (firstClusterAt ?: Long.MAX_VALUE) }
        private var firstClusterAt: Long? = null

        fun entries(): List<Pair<Long, Long>> = index[followed] ?: index.values.firstOrNull().orEmpty()

        override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) {
            when (id) {
                SEGMENT -> segmentAt = contentPosition
                CLUSTER -> {
                    clusterAt = contentPosition
                    if (firstClusterAt == null) firstClusterAt = contentPosition
                }
                CUES -> {
                    // Before its start when its size is not told, which ends the reading of it.
                    indexEnd = contentPosition + contentSize
                    index.clear()
                }
                CUE -> timeUs = null
                CUE_PLACE -> {
                    track = null
                    place = null
                }
            }
            super.startMasterElement(id, contentPosition, contentSize)
        }

        override fun endMasterElement(id: Int) {
            // Before Media3 is told, which says there whether the film can be moved in.
            if (id == CUES) isIndexRead = true
            super.endMasterElement(id)
            if (id != CUE_PLACE) return
            val at = place ?: return
            index.getOrPut(track ?: return) { mutableListOf() } += (timeUs ?: return) to at
        }

        override fun integerElement(id: Int, value: Long) {
            super.integerElement(id, value)
            when (id) {
                SEEK_POSITION -> if (isIndexTold) indexAt = segmentAt + value
                SCALE -> scaleNs = value
                CUE_TIME -> timeUs = Util.scaleLargeTimestamp(value, scaleNs, NS_PER_US)
                CUE_TRACK -> track = value.toInt()
                CUE_CLUSTER -> if (place == null) place = segmentAt + value
            }
        }

        override fun binaryElement(id: Int, contentSize: Int, input: ExtractorInput) {
            if (id == SEEK_ID) {
                val told = ByteArray(contentSize.coerceIn(0, Int.SIZE_BYTES))
                input.resetPeekPosition()
                input.peekFully(told, 0, told.size)
                input.resetPeekPosition()
                isIndexTold = told.isId(CUES)
            }
            super.binaryElement(id, contentSize, input)
        }

        override fun seek(position: Long, timeUs: Long) {
            super.seek(position, timeUs)
            indexEnd = null
            // Read from what a cluster holds, nothing tells which it is: its first picture is known already.
            clusterAt = null
        }
    }

    private companion object {
        const val SEGMENT = 0x18538067
        const val CLUSTER = 0x1F43B675
        const val CUES = 0x1C53BB6B
        const val CUE = 0xBB
        const val CUE_PLACE = 0xB7
        const val CUE_TIME = 0xB3
        const val CUE_TRACK = 0xF7
        const val CUE_CLUSTER = 0xF1
        const val SEEK_ID = 0x53AB
        const val SEEK_POSITION = 0x53AC
        const val SCALE = 0x2AD7B1
        const val DEFAULT_SCALE_NS = 1_000_000L
        const val NS_PER_US = 1_000L

        fun ByteArray.isId(id: Int) = size == Int.SIZE_BYTES && indices.all { this[it] == (id ushr (8 * (size - 1 - it))).toByte() }
    }
}
