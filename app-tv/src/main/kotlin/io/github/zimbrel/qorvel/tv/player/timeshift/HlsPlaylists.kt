package io.github.zimbrel.qorvel.tv.player.timeshift

import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.player.media3.LightRenderersFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A variant of an HLS stream: its media playlist at [uri], its [bandwidth], its picture's [pixels] when it says them. */
data class HlsVariant(val uri: String, val bandwidth: Long, val pixels: Long?, val audioGroup: String?)

/** A segment of a media playlist: [sequence] is its media sequence number. */
data class HlsSegment(val sequence: Long, val uri: String, val duration: Duration)

/** What the recorder needs of an HLS playlist, and no more. */
sealed interface HlsPlaylist {
    /** The variants, and the groups whose sound comes in playlists of its own rather than inside the segments. */
    class Multivariant(val variants: List<HlsVariant>, val separateSounds: Set<String>) : HlsPlaylist

    /** [fragmented]: its segments are fragmented MP4, which start from an initialisation segment ([EXT_X_MAP]). */
    class Media(val segments: List<HlsSegment>, val targetDuration: Duration, val ended: Boolean, val fragmented: Boolean) : HlsPlaylist

    companion object {
        /** Reads [text], a multivariant playlist when it lists variants, a media playlist otherwise. */
        fun parse(text: String): HlsPlaylist {
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            return if (lines.any { it.startsWith(STREAM_INF) }) multivariant(lines) else media(lines)
        }

        private fun multivariant(lines: List<String>): Multivariant {
            val variants = mutableListOf<HlsVariant>()
            val separate = mutableSetOf<String>()
            var pending: Map<String, String>? = null
            for (line in lines) {
                when {
                    line.startsWith(MEDIA) -> attributes(line.removePrefix(MEDIA)).let { media ->
                        val group = media["GROUP-ID"]
                        if (media["TYPE"] == "AUDIO" && media["URI"] != null && group != null) separate += group
                    }
                    line.startsWith(STREAM_INF) -> pending = attributes(line.removePrefix(STREAM_INF))
                    !line.startsWith("#") -> pending?.let { attributes ->
                        val bandwidth = attributes["BANDWIDTH"]?.toLongOrNull() ?: 0L
                        variants += HlsVariant(line, bandwidth, attributes["RESOLUTION"]?.pixels(), attributes["AUDIO"])
                        pending = null
                    }
                }
            }
            return Multivariant(variants, separate)
        }

        private fun media(lines: List<String>): Media {
            val segments = mutableListOf<HlsSegment>()
            var sequence = 0L
            var target = Duration.ZERO
            var duration: Duration? = null
            for (line in lines) {
                when {
                    line.startsWith(MEDIA_SEQUENCE) -> sequence = line.removePrefix(MEDIA_SEQUENCE).toLongOrNull() ?: 0L
                    line.startsWith(TARGET_DURATION) -> target = (line.removePrefix(TARGET_DURATION).toDoubleOrNull() ?: 0.0).seconds
                    line.startsWith(EXTINF) -> duration = line.removePrefix(EXTINF).substringBefore(',').toDoubleOrNull()?.seconds
                    !line.startsWith("#") -> duration?.let {
                        segments += HlsSegment(sequence + segments.size, line, it)
                        duration = null
                    }
                }
            }
            return Media(segments, target, lines.any { it == ENDLIST }, lines.any { it.startsWith(EXT_X_MAP) })
        }

        /** The attributes of a tag, quoted values unquoted: a quoted value may hold commas. */
        private fun attributes(list: String): Map<String, String> =
            ATTRIBUTE.findAll(list).associate { it.groupValues[1] to it.groupValues[2].removeSurrounding("\"") }

        private fun String.pixels(): Long? {
            val (width, height) = split('x').takeIf { it.size == 2 } ?: return null
            return (width.toLongOrNull() ?: return null) * (height.toLongOrNull() ?: return null)
        }

        private const val STREAM_INF = "#EXT-X-STREAM-INF:"
        private const val MEDIA = "#EXT-X-MEDIA:"
        private const val MEDIA_SEQUENCE = "#EXT-X-MEDIA-SEQUENCE:"
        private const val TARGET_DURATION = "#EXT-X-TARGETDURATION:"
        private const val EXTINF = "#EXTINF:"
        private const val ENDLIST = "#EXT-X-ENDLIST"
        private const val EXT_X_MAP = "#EXT-X-MAP"
        private val ATTRIBUTE = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")
    }
}

/**
 * The variant to record, over one connection that cannot switch: the richest of those whose picture fits [maxPixels], a variant
 * that does not say its size taken as fitting; with none that fits, the lightest. No bound: the richest.
 */
fun chooseVariant(variants: List<HlsVariant>, maxPixels: Long?): HlsVariant? {
    val fitting = variants.filter { maxPixels == null || it.pixels == null || it.pixels <= maxPixels }
    return fitting.maxByOrNull { it.bandwidth } ?: variants.minByOrNull { it.bandwidth }
}

/** The largest picture a device at [level] shows well: no software decoding beyond 1080p on a light one. */
fun recordingPixels(level: RenderLevel): Long? = when (level) {
    RenderLevel.LIGHT -> LightRenderersFactory.PIXELS_1080P.toLong()
    RenderLevel.STANDARD, RenderLevel.RICH -> null
}
