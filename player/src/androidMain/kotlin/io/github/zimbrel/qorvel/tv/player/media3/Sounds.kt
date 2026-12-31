package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import io.github.zimbrel.qorvel.tv.player.SoundFormat
import io.github.zimbrel.qorvel.tv.player.TrackSound

/** What Media3 knows of the sound of this track, null when nothing. */
@OptIn(UnstableApi::class)
internal fun Format.sound(): TrackSound? = TrackSound.of(channelCount.takeIf { it != Format.NO_VALUE && it > 0 && !mayBeParametricStereo() }, soundFormat(sampleMimeType))

/**
 * Whether the one channel of an AAC track may be heard as two: a stereo of 48 or 64 kbit/s is carried as one channel with what tells its sides apart. The
 * type says so in some files. A transport stream has no type for it: the sound is told as plain AAC, at half its real rate.
 */
@OptIn(UnstableApi::class)
private fun Format.mayBeParametricStereo(): Boolean =
    channelCount == 1 && sampleMimeType == MimeTypes.AUDIO_AAC && (codecs == AAC_PARAMETRIC_STEREO || (codecs == AAC_PLAIN && sampleRate in 1..HALF_RATE))

/** The format of a track of type [mimeType]. Media3 has no type for the Atmos of a TrueHD track, and reads it in no Matroska file: it is not told there. */
@OptIn(UnstableApi::class)
internal fun soundFormat(mimeType: String?): SoundFormat? = when (mimeType) {
    MimeTypes.AUDIO_AC3 -> SoundFormat.DOLBY_DIGITAL
    MimeTypes.AUDIO_E_AC3 -> SoundFormat.DOLBY_DIGITAL_PLUS
    MimeTypes.AUDIO_E_AC3_JOC -> SoundFormat.DOLBY_DIGITAL_PLUS_ATMOS
    MimeTypes.AUDIO_TRUEHD -> SoundFormat.DOLBY_TRUEHD
    MimeTypes.AUDIO_AC4 -> SoundFormat.DOLBY_AC4
    MimeTypes.AUDIO_DTS -> SoundFormat.DTS
    MimeTypes.AUDIO_DTS_HD -> SoundFormat.DTS_HD
    MimeTypes.AUDIO_DTS_EXPRESS -> SoundFormat.DTS_EXPRESS
    MimeTypes.AUDIO_DTS_UHD_P2 -> SoundFormat.DTS_X
    MimeTypes.AUDIO_AAC -> SoundFormat.AAC
    MimeTypes.AUDIO_MPEG_L2 -> SoundFormat.MP2
    MimeTypes.AUDIO_MPEG -> SoundFormat.MP3
    MimeTypes.AUDIO_OPUS -> SoundFormat.OPUS
    MimeTypes.AUDIO_VORBIS -> SoundFormat.VORBIS
    MimeTypes.AUDIO_FLAC -> SoundFormat.FLAC
    MimeTypes.AUDIO_ALAC -> SoundFormat.ALAC
    MimeTypes.AUDIO_RAW -> SoundFormat.PCM
    else -> null
}

private const val AAC_PLAIN = "mp4a.40.2"
private const val AAC_PARAMETRIC_STEREO = "mp4a.40.29"
private const val HALF_RATE = 24_000
