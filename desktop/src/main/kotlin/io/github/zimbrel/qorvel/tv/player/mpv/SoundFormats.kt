package io.github.zimbrel.qorvel.tv.player.mpv

import io.github.zimbrel.qorvel.tv.player.SoundFormat

/**
 * The format mpv names [codec], as FFmpeg does, and its [profile], which it knows only of a track it has decoded: until then, or with an mpv
 * too old to say it, neither Atmos nor DTS-HD is told.
 */
internal fun soundFormat(codec: String?, profile: String?): SoundFormat? = when (codec) {
    "ac3" -> SoundFormat.DOLBY_DIGITAL
    "eac3" -> if (profile.has(ATMOS)) SoundFormat.DOLBY_DIGITAL_PLUS_ATMOS else SoundFormat.DOLBY_DIGITAL_PLUS
    "truehd" -> if (profile.has(ATMOS)) SoundFormat.DOLBY_TRUEHD_ATMOS else SoundFormat.DOLBY_TRUEHD
    "ac4" -> SoundFormat.DOLBY_AC4
    "dts" -> when {
        profile.has("DTS:X") -> SoundFormat.DTS_X
        profile.has("DTS-HD") -> SoundFormat.DTS_HD
        profile.has("DTS Express") -> SoundFormat.DTS_EXPRESS
        else -> SoundFormat.DTS
    }
    "aac", "aac_latm" -> SoundFormat.AAC
    "mp2" -> SoundFormat.MP2
    "mp3" -> SoundFormat.MP3
    "opus" -> SoundFormat.OPUS
    "vorbis" -> SoundFormat.VORBIS
    "flac" -> SoundFormat.FLAC
    "alac" -> SoundFormat.ALAC
    else -> SoundFormat.PCM.takeIf { codec?.startsWith("pcm_") == true }
}

private fun String?.has(part: String) = this != null && part in this

private const val ATMOS = "Atmos"
