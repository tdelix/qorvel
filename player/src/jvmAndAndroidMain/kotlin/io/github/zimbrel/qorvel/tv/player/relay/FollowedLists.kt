package io.github.zimbrel.qorvel.tv.player.relay

import okio.BufferedSource

/**
 * Whether mpv would open by itself what this content names, HLS apart: the other playlists it reads, its own lists of cuts, and the archives, whose
 * files may be any of these. No stream is a text, which a list without a head is told by; those that have one may hide a byte that is none.
 */
internal fun BufferedSource.isFollowedByMpv(): Boolean {
    request(LONGEST_HEAD)
    val head = buffer.snapshot(minOf(LONGEST_HEAD, buffer.size).toInt()).string(Charsets.ISO_8859_1)
    return FOLLOWED.containsMatchIn(head) || isText()
}

/** The first byte of a stream that is none in a text comes at once: only a text is read further. */
private fun BufferedSource.isText(): Boolean {
    var index = 0L
    while (index < LONGEST_LOOKED_AT && request(index + 1)) {
        val byte = buffer[index].toInt()
        if (byte in 0..0x1F && byte.toChar() !in "\t\n\r\u000B\u000C") return false
        index++
    }
    return index > 0
}

/** Behind a byte order mark and blanks; a text of two bytes by letter whatever it says. */
private val FOLLOWED = Regex(
    """^(\xFF\xFE|\xFE\xFF|(\xEF\xBB\xBF)?\s*(\[(playlist|reference|internetshortcut)]|# mpv EDL|PK\x03\x04|Rar!|7z\xBC\xAF))""", RegexOption.IGNORE_CASE,
)
private const val LONGEST_HEAD = 128L

/** As much as mpv looks at to tell a list without a head. */
private const val LONGEST_LOOKED_AT = 8L * 1024
