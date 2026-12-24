package io.github.zimbrel.qorvel.teststreams

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Where the index of a Matroska file is, its beginning saying so. */
enum class MkvIndex { AT_THE_END, AT_THE_START, NONE }

/**
 * A Matroska file, the container most movies come in: one H.264 track and an AAC track per language, a cluster a second, its length at the beginning
 * and its index at the end, as an encoder leaves them, unless told otherwise.
 */
internal object MkvMovie {
    private const val VIDEO = 1
    private const val FIRST_AUDIO = 2
    private const val NAL_SPS = 7
    private const val NAL_PPS = 8
    private const val NAL_AUD = 9
    private const val ADTS_HEADER = 7
    private const val MS = 1_000

    /** AAC-LC, 48 kHz, mono: what [AacSilence] says in each header. */
    private val AUDIO_CONFIG = byteArrayOf(0x11, 0x88.toByte())

    fun write(colour: Yuv, seconds: Int, index: MkvIndex = MkvIndex.AT_THE_END): ByteArray {
        val header = element(
            0x1A45DFA3, number(0x4286, 1), number(0x42F7, 1), number(0x42F2, 4), number(0x42F3, 8),
            element(0x4282, "matroska".toByteArray()), number(0x4287, 4), number(0x4285, 2),
        )
        val info = element(0x1549A966, number(0x2AD7B1, 1_000_000), decimal(0x4489, seconds * MS.toDouble()), element(0x4D80, "test".toByteArray()), element(0x5741, "test".toByteArray()))
        val tracks = tracks(colour)
        val clusters = (0 until seconds).map { cluster(it, colour) }
        // Every number has the same width: the places can be told before they are written.
        fun cues(clustersAt: List<Long>) =
            element(0x1C53BB6B, *Array(seconds) { element(0xBB, number(0xB3, it * MS.toLong()), element(0xB7, number(0xF7, VIDEO.toLong()), number(0xF1, clustersAt[it]))) })
        val isTold = index != MkvIndex.NONE
        val infoAt = seekHead(0, 0, 0L.takeIf { isTold }).size.toLong()
        val tracksAt = infoAt + info.size
        val cuesSize = if (index == MkvIndex.AT_THE_START) cues(List(seconds) { 0 }).size else 0
        val clustersAt = clusters.runningFold(tracksAt + tracks.size + cuesSize) { at, cluster -> at + cluster.size }
        val cuesAt = if (index == MkvIndex.AT_THE_START) tracksAt + tracks.size else clustersAt.last()
        val head = seekHead(infoAt, tracksAt, cuesAt.takeIf { isTold })
        val content = when (index) {
            MkvIndex.AT_THE_START -> listOf(head, info, tracks, cues(clustersAt)) + clusters
            MkvIndex.AT_THE_END -> listOf(head, info, tracks) + clusters + listOf(cues(clustersAt))
            MkvIndex.NONE -> listOf(head, info, tracks) + clusters
        }
        return header + element(0x18538067, *content.toTypedArray())
    }

    private fun seekHead(info: Long, tracks: Long, cues: Long?) = element(
        0x114D9B74,
        *listOf(0x1549A966L to info, 0x1654AE6BL to tracks, 0x1C53BB6BL to cues).mapNotNull { (id, at) -> at?.let { id to it } }.map { (id, at) -> element(0x4DBB, element(0x53AB, idBytes(id)), number(0x53AC, at)) }.toTypedArray(),
    )

    private fun tracks(colour: Yuv): ByteArray {
        val first = nals(H264TestVideo.accessUnit(0, 0, colour))
        val sps = first.first { it.type == NAL_SPS }
        val pps = first.first { it.type == NAL_PPS }
        val config = byteArrayOf(1, sps[1], sps[2], sps[3], 0xFF.toByte(), 0xE1.toByte()) + short(sps.size) + sps + 1 + short(pps.size) + pps
        return element(
            0x1654AE6B,
            element(
                0xAE, number(0xD7, VIDEO.toLong()), number(0x73C5, VIDEO.toLong()), number(0x83, 1), element(0x86, "V_MPEG4/ISO/AVC".toByteArray()), element(0x63A2, config),
                element(0xE0, number(0xB0, H264TestVideo.WIDTH.toLong()), number(0xBA, H264TestVideo.HEIGHT.toLong())),
            ),
            *TestStreams.AUDIO_LANGUAGES.mapIndexed { index, language ->
                val number = FIRST_AUDIO + index.toLong()
                element(
                    0xAE, number(0xD7, number), number(0x73C5, number), number(0x83, 2), element(0x22B59C, language.toByteArray()), element(0x86, "A_AAC".toByteArray()),
                    element(0x63A2, AUDIO_CONFIG), element(0xE1, decimal(0xB5, AacSilence.SAMPLE_RATE.toDouble()), number(0x9F, 1)),
                )
            }.toTypedArray(),
        )
    }

    private fun cluster(second: Int, colour: Yuv): ByteArray {
        val pictures = (0 until H264TestVideo.FRAME_RATE).map { index ->
            val sample = nals(H264TestVideo.accessUnit(index, second % 2, colour)).filter { it.type !in listOf(NAL_AUD, NAL_SPS, NAL_PPS) }
                .fold(ByteArray(0)) { whole, nal -> whole + ByteBuffer.allocate(4).putInt(nal.size).array() + nal }
            index * MS / H264TestVideo.FRAME_RATE to block(VIDEO, index * MS / H264TestVideo.FRAME_RATE, isKey = index == 0, sample)
        }
        val silence = AacSilence.frame.copyOfRange(ADTS_HEADER, AacSilence.frame.size)
        val startOf = { frame: Int -> (frame.toLong() * AacSilence.SAMPLES_PER_FRAME * MS / AacSilence.SAMPLE_RATE).toInt() }
        val sounds = generateSequence(0) { it + 1 }.map(startOf).dropWhile { it < second * MS }.takeWhile { it < (second + 1) * MS }
            .flatMap { start -> (start - second * MS).let { at -> TestStreams.AUDIO_LANGUAGES.indices.map { at to block(FIRST_AUDIO + it, at, isKey = true, silence) } } }.toList()
        return element(0x1F43B675, number(0xE7, second * MS.toLong()), *(pictures + sounds).sortedBy { it.first }.map { it.second }.toTypedArray())
    }

    private fun block(track: Int, atMs: Int, isKey: Boolean, sample: ByteArray) =
        element(0xA3, byteArrayOf((0x80 or track).toByte()) + short(atMs) + (if (isKey) 0x80 else 0).toByte() + sample)

    private val ByteArray.type get() = this[0].toInt() and 0x1F

    /** The units of an Annex B access unit, each led there by four bytes. */
    private fun nals(unit: ByteArray): List<ByteArray> {
        val starts = (0..unit.size - 4).filter { unit[it].toInt() == 0 && unit[it + 1].toInt() == 0 && unit[it + 2].toInt() == 0 && unit[it + 3].toInt() == 1 }
        return starts.mapIndexed { index, start -> unit.copyOfRange(start + 4, starts.getOrElse(index + 1) { unit.size }) }
    }

    private fun short(value: Int) = byteArrayOf((value shr 8).toByte(), value.toByte())

    private fun number(id: Long, value: Long) = element(id, ByteBuffer.allocate(8).putLong(value).array())

    private fun decimal(id: Long, value: Double) = element(id, ByteBuffer.allocate(8).putDouble(value).array())

    private fun idBytes(id: Long) = ByteBuffer.allocate(8).putLong(id).array().dropWhile { it.toInt() == 0 }.toByteArray()

    /** Its size on eight bytes, the first one saying so. */
    private fun element(id: Long, vararg content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(idBytes(id))
        out.write(ByteBuffer.allocate(8).putLong((1L shl 56) or content.sumOf { it.size }.toLong()).array())
        content.forEach(out::write)
        return out.toByteArray()
    }
}
