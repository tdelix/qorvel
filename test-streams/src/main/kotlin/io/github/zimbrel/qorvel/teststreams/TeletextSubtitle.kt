package io.github.zimbrel.qorvel.teststreams

import java.io.ByteArrayOutputStream

/** Teletext subtitles (ETSI EN 300 706, in a TS as EN 300 472 says): the page 888, one line of plain letters. */
internal object TeletextSubtitle {
    /** Magazine 8, which its three bits write 0. */
    private const val MAGAZINE = 0
    private const val PAGE = 0x88

    /** No page has this number: the header of one more ends the page before it. */
    private const val NO_PAGE = 0xFF
    private const val ROW = 22
    private const val COLUMNS = 40
    private const val HEADER_COLUMNS = 32

    /** Of a page shown over the picture, in a box. */
    private const val BOX = "\u000B\u000B"
    private const val END_OF_BOX = "\u000A\u000A"

    /** What each half byte becomes for its errors to be seen, the bit sent first being the lowest. */
    private val HAMMING = intArrayOf(0x15, 0x02, 0x49, 0x5E, 0x64, 0x73, 0x38, 0x2F, 0xD0, 0xC7, 0x8C, 0x9B, 0xA1, 0xB6, 0xFD, 0xEA)

    /** [text], letters and spaces, until the next one. */
    fun track(language: String, text: String) = BroadcastSubtitles(
        // teletext_descriptor: a page of subtitles.
        descriptor = byteArrayOf(0x56, 5) + language.toByteArray(Charsets.US_ASCII) + byteArrayOf((0x02 shl 3 or MAGAZINE).toByte(), PAGE.toByte()),
        shown = field(header(PAGE), row(ROW, (BOX + text + END_OF_BOX).padEnd(COLUMNS)), header(NO_PAGE)),
        nothing = field(header(PAGE), header(NO_PAGE)),
    )

    /** The page starts again, empty: its control bits say erased, subtitle, header not shown and updated. */
    private fun header(page: Int): ByteArray {
        val halves = intArrayOf(page and 0xF, page shr 4, 0, 0x8, 0, 0x8, 0x3, 0)
        return address(0) + ByteArray(halves.size) { hamming(halves[it]) } + letters(" ".repeat(HEADER_COLUMNS))
    }

    private fun row(number: Int, text: String) = address(number) + letters(text)

    private fun address(row: Int) = byteArrayOf(hamming(MAGAZINE or ((row and 1) shl 3)), hamming(row shr 1))

    /** Seven bits and an odd parity. */
    private fun letters(text: String) = ByteArray(text.length) { index ->
        val code = text[index].code
        sent(if (Integer.bitCount(code) % 2 == 0) code or 0x80 else code)
    }

    private fun hamming(half: Int) = sent(HAMMING[half])

    /** As a TS carries it: the bit sent first is the highest. */
    private fun sent(byte: Int): Byte = (Integer.reverse(byte) ushr 24).toByte()

    private fun field(vararg packets: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(0x10) // data_identifier: EBU data
        packets.forEachIndexed { line, packet ->
            // A teletext packet of subtitles, on a line of the first field, after its framing code.
            write(byteArrayOf(0x03, 0x2C, (0xE0 or (FIRST_LINE + line)).toByte(), 0xE4.toByte()))
            write(packet)
        }
    }.toByteArray()

    private const val FIRST_LINE = 7
}
