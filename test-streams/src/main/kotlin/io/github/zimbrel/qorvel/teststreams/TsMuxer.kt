package io.github.zimbrel.qorvel.teststreams

import java.io.ByteArrayOutputStream

/**
 * Minimal MPEG-2 transport stream writer: one program, an optional H.264 video PID and one AAC PID per
 * audio language (ISO 639 descriptor). The PCR rides on the video, or on the first audio PID when
 * there is no video (an HLS audio rendition). Continuity counters run across the whole stream, so
 * the segments cut from it by [mark] follow on from each other.
 */
internal class TsMuxer(private val audioLanguages: List<String>, private val withVideo: Boolean = true, private val subtitleLanguage: String? = null) {
    private val out = ByteArrayOutputStream()
    private val continuity = IntArray(0x2000)
    private val pcrPid: Int

    init {
        require(withVideo || audioLanguages.isNotEmpty()) { "an empty program" }
        pcrPid = if (withVideo) PID_VIDEO else audioPid(0)
    }

    /** Byte offset where the next packet starts: a segment boundary when called before [tables]. */
    fun mark(): Int = out.size()

    fun bytes(): ByteArray = out.toByteArray()

    fun tables() {
        section(PID_PAT, psi(0x00, 1, byteArrayOf(0x00, 0x01, (0xE0 or (PID_PMT shr 8)).toByte(), PID_PMT.toByte())))
        val program = ByteArrayOutputStream()
        program.write(byteArrayOf((0xE0 or (pcrPid shr 8)).toByte(), pcrPid.toByte(), 0xF0.toByte(), 0x00))
        if (withVideo) program.stream(STREAM_TYPE_H264, PID_VIDEO, ByteArray(0))
        audioLanguages.forEachIndexed { index, language ->
            require(language.length == 3) { "ISO 639-2 code expected" }
            val descriptor = byteArrayOf(0x0A, 4) + language.toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
            program.stream(STREAM_TYPE_AAC_ADTS, audioPid(index), descriptor)
        }
        subtitleLanguage?.let { language ->
            // subtitling_descriptor: normal subtitles, one page, no ancillary one.
            val page = byteArrayOf(0, DvbSubtitle.PAGE.toByte())
            program.stream(STREAM_TYPE_PRIVATE, PID_SUBTITLE, byteArrayOf(0x59, 8) + language.toByteArray(Charsets.US_ASCII) + byteArrayOf(0x10) + page + page)
        }
        section(PID_PMT, psi(0x02, PROGRAM_NUMBER, program.toByteArray()))
    }

    fun video(accessUnit: ByteArray, pts: Long, keyFrame: Boolean) {
        check(withVideo) { "no video PID" }
        pes(PID_VIDEO, STREAM_ID_VIDEO, accessUnit, pts, pcr = pts - PCR_LEAD, randomAccess = keyFrame)
    }

    fun audio(index: Int, frames: ByteArray, pts: Long) {
        val pid = audioPid(index)
        pes(pid, STREAM_ID_AUDIO + index, frames, pts, pcr = if (pid == pcrPid) pts - PCR_LEAD else null, randomAccess = true)
    }

    /** [data] of a [DvbSubtitle], from [pts] on. */
    fun subtitle(data: ByteArray, pts: Long) {
        checkNotNull(subtitleLanguage) { "no subtitle PID" }
        pes(PID_SUBTITLE, STREAM_ID_PRIVATE_1, data, pts, pcr = null, randomAccess = false)
    }

    private fun audioPid(index: Int) = PID_AUDIO + index

    private fun ByteArrayOutputStream.stream(type: Int, pid: Int, descriptors: ByteArray) {
        write(byteArrayOf(type.toByte(), (0xE0 or (pid shr 8)).toByte(), pid.toByte()))
        write(byteArrayOf((0xF0 or (descriptors.size shr 8)).toByte(), descriptors.size.toByte()))
        write(descriptors)
    }

    /** A long-form PSI section: [tableId], [idExtension], version 0, current, single section, CRC. */
    private fun psi(tableId: Int, idExtension: Int, body: ByteArray): ByteArray {
        val length = 5 + body.size + 4
        val section = byteArrayOf(
            tableId.toByte(), (0xB0 or (length shr 8)).toByte(), length.toByte(),
            (idExtension shr 8).toByte(), idExtension.toByte(), 0xC1.toByte(), 0x00, 0x00,
        ) + body
        val crc = crc32Mpeg2(section)
        return section + byteArrayOf((crc shr 24).toByte(), (crc shr 16).toByte(), (crc shr 8).toByte(), crc.toByte())
    }

    private fun section(pid: Int, section: ByteArray) {
        val payload = byteArrayOf(0x00) + section // pointer_field
        check(payload.size <= PAYLOAD_SIZE) { "section spans packets" }
        packet(pid, start = true, adaptation = null, payload = payload + ByteArray(PAYLOAD_SIZE - payload.size) { 0xFF.toByte() })
    }

    private fun pes(pid: Int, streamId: Int, data: ByteArray, pts: Long, pcr: Long?, randomAccess: Boolean) {
        val headerLength = 3 + 5
        val packetLength = headerLength + data.size
        val pes = ByteArrayOutputStream()
        pes.write(byteArrayOf(0, 0, 1, streamId.toByte()))
        // PES_packet_length 0 (unbounded) is allowed for video only.
        val declared = if (packetLength <= 0xFFFF) packetLength else 0
        pes.write(byteArrayOf((declared shr 8).toByte(), declared.toByte(), if (streamId == STREAM_ID_PRIVATE_1) ALIGNED else 0x80.toByte(), 0x80.toByte(), 5))
        pes.write(timestamp(0x2, pts))
        pes.write(data)
        val bytes = pes.toByteArray()

        var offset = 0
        var first = true
        while (offset < bytes.size) {
            val flags = ByteArrayOutputStream()
            if (first && (pcr != null || randomAccess)) {
                flags.write((if (randomAccess) 0x40 else 0) or (if (pcr != null) 0x10 else 0))
                if (pcr != null) flags.write(pcrField(pcr))
            }
            val afBody = flags.toByteArray()
            val room = PAYLOAD_SIZE - (if (afBody.isEmpty()) 0 else 1 + afBody.size)
            val take = minOf(room, bytes.size - offset)
            val adaptation = when {
                take == room && afBody.isEmpty() -> null
                else -> adaptationField(afBody, stuffing = room - take, hadField = afBody.isNotEmpty())
            }
            packet(pid, first, adaptation, bytes.copyOfRange(offset, offset + take))
            offset += take
            first = false
        }
    }

    /** The adaptation field, length byte included, padded with [stuffing] bytes of 0xFF. */
    private fun adaptationField(body: ByteArray, stuffing: Int, hadField: Boolean): ByteArray {
        if (hadField) return byteArrayOf((body.size + stuffing).toByte()) + body + ByteArray(stuffing) { 0xFF.toByte() }
        // No field was planned: the length byte itself takes one byte of the room, the flags a second.
        return when (stuffing) {
            1 -> byteArrayOf(0)
            else -> byteArrayOf((stuffing - 1).toByte(), 0x00) + ByteArray(stuffing - 2) { 0xFF.toByte() }
        }
    }

    private fun packet(pid: Int, start: Boolean, adaptation: ByteArray?, payload: ByteArray) {
        val control = if (adaptation == null) 0x10 else 0x30
        out.write(0x47)
        out.write((if (start) 0x40 else 0) or (pid shr 8))
        out.write(pid and 0xFF)
        out.write(control or continuity[pid])
        continuity[pid] = (continuity[pid] + 1) and 0x0F
        adaptation?.let { out.write(it) }
        out.write(payload)
        check(out.size() % PACKET_SIZE == 0) { "packet of the wrong size" }
    }

    private fun timestamp(prefix: Int, value: Long): ByteArray = byteArrayOf(
        ((prefix shl 4) or (((value shr 30) and 0x07).toInt() shl 1) or 1).toByte(),
        (value shr 22).toByte(),
        ((((value shr 15) and 0x7F).toInt() shl 1) or 1).toByte(),
        (value shr 7).toByte(),
        (((value and 0x7F).toInt() shl 1) or 1).toByte(),
    )

    private fun pcrField(base: Long): ByteArray = byteArrayOf(
        (base shr 25).toByte(),
        (base shr 17).toByte(),
        (base shr 9).toByte(),
        (base shr 1).toByte(),
        (((base and 1).toInt() shl 7) or 0x7E).toByte(), // reserved bits, extension 0
        0x00,
    )

    companion object {
        const val CLOCK_HZ = 90_000L
        const val PACKET_SIZE = 188
        private const val PAYLOAD_SIZE = PACKET_SIZE - 4
        private const val PID_PAT = 0x0000
        private const val PID_PMT = 0x1000
        private const val PID_VIDEO = 0x0100
        private const val PID_AUDIO = 0x0101
        private const val PID_SUBTITLE = 0x0110
        private const val PROGRAM_NUMBER = 1
        private const val STREAM_TYPE_H264 = 0x1B
        private const val STREAM_TYPE_AAC_ADTS = 0x0F
        private const val STREAM_TYPE_PRIVATE = 0x06
        private const val STREAM_ID_PRIVATE_1 = 0xBD

        /** data_alignment_indicator: a subtitle starts with its packet. */
        private const val ALIGNED = 0x84.toByte()
        private const val STREAM_ID_VIDEO = 0xE0
        private const val STREAM_ID_AUDIO = 0xC0
        private const val PCR_LEAD = CLOCK_HZ / 10

        /** CRC-32/MPEG-2: polynomial 0x04C11DB7, initial value all ones, no reflection, no final XOR. */
        fun crc32Mpeg2(data: ByteArray): Int {
            var crc = -1
            data.forEach { byte ->
                crc = crc xor ((byte.toInt() and 0xFF) shl 24)
                repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
            }
            return crc
        }
    }
}
