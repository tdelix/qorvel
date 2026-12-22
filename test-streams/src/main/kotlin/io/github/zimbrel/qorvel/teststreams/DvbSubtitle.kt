package io.github.zimbrel.qorvel.teststreams

import java.io.ByteArrayOutputStream

/**
 * DVB subtitles (ETSI EN 300 743) of one plain white box, no bitmap of their own: enough for a decoder to make an image at a known
 * place of the 720x576 picture. Each is the data field of a PES packet.
 */
object DvbSubtitle {
    const val X = 180
    const val Y = 480
    const val WIDTH = 360
    const val HEIGHT = 48
    const val DISPLAY_WIDTH = 720
    const val DISPLAY_HEIGHT = 576

    internal const val PAGE = 1

    /** The box, until the next one. */
    internal fun box(): ByteArray = field(
        segment(PAGE_COMPOSITION, byteArrayOf(TIMEOUT_SECONDS, STATE_ACQUISITION, REGION, 0) + short(X) + short(Y)),
        segment(
            REGION_COMPOSITION,
            byteArrayOf(REGION, FILLED) + short(WIDTH) + short(HEIGHT) + byteArrayOf(DEPTH_2_BITS, CLUT, 0, WHITE_2_BITS),
        ),
        segment(END_OF_DISPLAY_SET, ByteArray(0)),
    )

    /** An empty page: nothing is on the picture any more. */
    internal fun nothing(): ByteArray = field(
        segment(PAGE_COMPOSITION, byteArrayOf(TIMEOUT_SECONDS, STATE_ACQUISITION)),
        segment(END_OF_DISPLAY_SET, ByteArray(0)),
    )

    private fun field(vararg segments: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x20, 0x00)) // data_identifier, subtitle_stream_id
        segments.forEach(::write)
        write(0xFF)
    }.toByteArray()

    private fun segment(type: Int, data: ByteArray) = byteArrayOf(0x0F, type.toByte()) + short(PAGE) + short(data.size) + data

    private fun short(value: Int) = byteArrayOf((value shr 8).toByte(), value.toByte())

    private const val PAGE_COMPOSITION = 0x10
    private const val REGION_COMPOSITION = 0x11
    private const val END_OF_DISPLAY_SET = 0x80
    private const val TIMEOUT_SECONDS: Byte = 30
    private const val REGION: Byte = 1
    private const val CLUT: Byte = 0

    /** page_version_number 0, page_state "acquisition point": the page stands by itself. */
    private const val STATE_ACQUISITION: Byte = 0x04

    /** region_version_number 0, region_fill_flag. */
    private const val FILLED: Byte = 0x08

    /** region_level_of_compatibility 1, region_depth 1. */
    private const val DEPTH_2_BITS: Byte = 0x24

    /** region_2-bit_pixel_code 1, which is white in the default colours. */
    private const val WHITE_2_BITS: Byte = 0x04
}
