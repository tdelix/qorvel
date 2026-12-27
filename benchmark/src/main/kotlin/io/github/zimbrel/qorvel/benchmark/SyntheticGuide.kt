package io.github.zimbrel.qorvel.benchmark

import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPOutputStream

/** Channels of the guided list, and of its guide. */
internal const val GUIDE_CHANNELS = 1_000

/** Days of the guide: the app keeps all of them, from three days before the guide is made to four days after. */
internal const val GUIDE_DAYS = 7

private const val DAYS_BEFORE = 3
private const val DAY_MS = 86_400_000L
private const val MINUTE_MS = 60_000L

/** The lengths of the programmes, in minutes, in turn: some 62 minutes on average, some 26 programmes a day, as a provider's guide runs. */
private val LENGTHS = intArrayOf(30, 60, 60, 90, 45, 30, 120, 60)
private val CATEGORIES = listOf("Sport", "News", "Movies", "Kids", "Music", "Documentary", "Series", "Cooking")

private fun channelId(number: Int) = "bench.guided.$number"

/** The channels of a group of the guided list. */
private const val GROUP_SIZE = 100

/**
 * [GUIDE_CHANNELS] fictive channels in groups of [GROUP_SIZE], each with the identifier of its channel in the guide, all playing
 * [streamAddress], and the guide announced in the header.
 */
internal fun guidedList(guideAddress: String, streamAddress: String): String = buildString {
    appendLine("#EXTM3U url-tvg=\"$guideAddress\"")
    for (number in 1..GUIDE_CHANNELS) {
        appendLine("#EXTINF:-1 tvg-id=\"${channelId(number)}\" group-title=\"Guided ${(number - 1) / GROUP_SIZE + 1}\",Bench Guided $number")
        appendLine(streamAddress)
    }
}

/**
 * The XMLTV guide of [guidedList] as a provider serves it, gzipped: [GUIDE_DAYS] days of programmes with a title, a description and a
 * category, from [DAYS_BEFORE] days before [now] on, with no gap in a channel. The programmes of a channel are told apart by their
 * number: [LocalSource.PROGRAMME_NAME], the channel, the place in its guide.
 */
internal fun gzippedGuide(now: Long): ByteArray {
    val first = now / DAY_MS * DAY_MS - DAYS_BEFORE * DAY_MS
    val end = first + GUIDE_DAYS * DAY_MS
    val bytes = ByteArrayOutputStream(8 shl 20)
    val clock = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    GZIPOutputStream(bytes, 64 shl 10).bufferedWriter(Charsets.UTF_8).use { out ->
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"bench\">\n")
        for (number in 1..GUIDE_CHANNELS) {
            out.append("<channel id=\"${channelId(number)}\"><display-name lang=\"en\">Bench Guided $number</display-name></channel>\n")
        }
        for (number in 1..GUIDE_CHANNELS) {
            var at = first
            var index = 0
            while (at < end) {
                val stop = minOf(at + LENGTHS[(number + index) % LENGTHS.size] * MINUTE_MS, end)
                val category = CATEGORIES[(number + index) % CATEGORIES.size]
                out.append("<programme start=\"${clock.format(at)} +0000\" stop=\"${clock.format(stop)} +0000\" channel=\"${channelId(number)}\">")
                out.append("<title lang=\"en\">${LocalSource.PROGRAMME_NAME}$number.${index + 1}</title>")
                out.append("<desc lang=\"en\">A fictive $category programme, number ${index + 1} of the channel $number: what it is about, told in a few words that run as long as a provider's.</desc>")
                out.append("<category lang=\"en\">$category</category></programme>\n")
                at = stop
                index++
            }
        }
        out.append("</tv>\n")
    }
    return bytes.toByteArray()
}
