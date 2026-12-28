package io.github.zimbrel.qorvel.core.overlay

/** What the devices share beside the organisation of the lists: records of the same form, named by the same rules. */
sealed interface SharedRecord : OverlayRecord {

    /** The source this record is about, with which it goes; `null` when there is none. */
    val sourceId: String? get() = null

    /**
     * A source: [SourceContent], and the set of the guides that serve it, each by [elementOf]. Being of the source, a link goes with it; one to a
     * guide that is gone is left there, and means nothing.
     */
    data class Source(override val sourceId: String) : SharedRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(SOURCE, sourceId)

        companion object {
            /** The element that links guide [guideId] to the source. */
            fun elementOf(guideId: String): String = Guide(guideId).encode()

            fun guideOf(element: String): String? = (OverlayRecord.decode(element) as? Guide)?.guideId
        }
    }

    /** A guide the user keeps: [GuideContent]. */
    data class Guide(val guideId: String) : SharedRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(GUIDE, guideId)
    }

    /** The channels of a source, for whoever does not ask its provider: [SourceIndexContent]. */
    data class SourceIndex(override val sourceId: String) : SharedRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(SOURCE_INDEX, sourceId)
    }

    /** The file of an M3U source that has no address: an [Attachment]. */
    data class SourceFile(override val sourceId: String) : SharedRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(SOURCE_FILE, sourceId)
    }

    /** A profile, [ProfileContent]: of the household, which chooses among them, and not of the profile it describes. */
    data class Profile(val id: String) : SharedRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(PROFILE, id)
    }

    /**
     * What someone said of each source that looks the same as this one and was added after it, [SAID] in a field of its own: by [apartKeyOf] that it is not,
     * by [mergedKeyOf] that it was merged into this one, then deleted. The latter outlives the other one, and tells the devices where what was of it is.
     * Neither takes the place of the other: that someone says too late that they are two does not bring it back.
     */
    data class SourceTwins(override val sourceId: String) : SharedRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(SOURCE_TWINS, sourceId)
    }

    /** As [SourceTwins], for the profiles. */
    data class ProfileTwins(override val profileId: String) : SharedRecord {
        override fun encode() = OverlayPath.encode(PROFILE_TWINS, profileId)
    }

    /** What the profile watched of a channel: [WatchedChannel]. */
    data class History(override val profileId: String, val channel: Channel) : SharedRecord {
        override val sourceId get() = channel.sourceId

        override fun encode() = OverlayPath.encode(HISTORY, profileId, channel.sourceId, channel.key)

        companion object {
            /** What the records of everything [profileId] watched start with, and no other. */
            fun prefixOf(profileId: String): String = OverlayPath.encode(HISTORY, profileId, "")
        }
    }

    /** When the profile last forgot what it watched: no write of its [History] up to that one counts. */
    data class HistoryErasure(override val profileId: String) : SharedRecord {
        override fun encode() = OverlayPath.encode(HISTORY_ERASURE, profileId)
    }

    /** Where the profile stopped: [ResumePoint]. */
    data class Resume(override val profileId: String, val target: ResumeTarget) : SharedRecord {
        override val sourceId get() = target.sourceId

        override fun encode() = OverlayPath.encode(listOf(RESUME, profileId) + target.parts)
    }

    /**
     * The last episode the profile watched of a series: [LastEpisode], in one field, since the date of one device would otherwise go with the episode of
     * another. Cleared, the series is no longer one of those it watches.
     */
    data class SeriesWatched(override val profileId: String, override val sourceId: String, val series: String) : SharedRecord {
        override fun encode() = OverlayPath.encode(SERIES_WATCHED, profileId, sourceId, series)
    }

    /** The episodes of a series that the profile saw to their end: a field for each ([EpisodesSeenContent]). */
    data class EpisodesSeen(override val profileId: String, override val sourceId: String, val series: String) : SharedRecord {
        override fun encode() = OverlayPath.encode(EPISODES_SEEN, profileId, sourceId, series)
    }

    /** The movies of a source that the profile saw to their end: a field for each ([MoviesSeenContent]). */
    data class MoviesSeen(override val profileId: String, override val sourceId: String) : SharedRecord {
        override fun encode() = OverlayPath.encode(MOVIES_SEEN, profileId, sourceId)
    }

    /** A programme the profile is to be told of: [ReminderContent]. [digest] is that of its [ReminderContent.identity], the same on every device. */
    data class Reminder(override val profileId: String, override val sourceId: String, val digest: String) : SharedRecord {
        override fun encode() = OverlayPath.encode(REMINDER, profileId, sourceId, digest)

        companion object {
            /** What every one of them starts with, and no other record. */
            const val PREFIX = "$REMINDER/"

            /** SHA-256, in small hexadecimal digits. */
            internal val DIGEST = Regex("[0-9a-f]{64}")
        }
    }

    /** One setting, of the household when [profileId] is `null`. */
    data class Setting(override val profileId: String?, val key: String) : SharedRecord {
        override fun encode() = OverlayPath.encode(listOfNotNull(SETTING, profileId, key))
    }

    /** What holds on the device [id] of the household alone, by its name in the keyring: a [DeviceField] each. */
    data class Device(val id: String) : SharedRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(DEVICE, id)
    }

    /** Channels that stand for one another, from any source, [id] being random: [VariantContent], and the set of its channels. */
    data class Variant(val id: String) : SharedRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(VARIANT, id)

        companion object {
            /** What every one of them starts with, and no other record. */
            const val PREFIX = "$VARIANT/"
        }
    }

    /** A list the profile made of channels of any source, [id] being random: [PlaylistContent], and the set of its channels. */
    data class Playlist(override val profileId: String, val id: String) : SharedRecord {
        override fun encode() = OverlayPath.encode(PLAYLIST, profileId, id)

        companion object {
            /** What the records of every list of [profileId] start with, and no other. */
            fun prefixOf(profileId: String): String = OverlayPath.encode(PLAYLIST, profileId, "")
        }
    }

    companion object {
        /** The field of a [SourceTwins] or a [ProfileTwins] that tells that the other one, [id], is not the same: they are not proposed again. */
        fun apartKeyOf(id: String): String = OverlayPath.encode(APART, id)

        /** The one that tells that [id] was merged into it. */
        fun mergedKeyOf(id: String): String = OverlayPath.encode(MERGED, id)

        /** Which one the field [key] tells that it was merged, null for any other field. */
        fun mergedOf(key: String): String? = OverlayPath.decode(key).takeIf { it.size == 2 && it[0] == MERGED }?.get(1)

        /** The record of these [parts], or `null` if they are none; whoever asks checks that it encodes back to them. */
        internal fun read(parts: List<String>): SharedRecord? = when (parts.size) {
            2 -> when (parts[0]) {
                SOURCE -> Source(parts[1])
                GUIDE -> Guide(parts[1])
                SOURCE_INDEX -> SourceIndex(parts[1])
                SOURCE_FILE -> SourceFile(parts[1])
                PROFILE -> Profile(parts[1])
                SOURCE_TWINS -> SourceTwins(parts[1])
                PROFILE_TWINS -> ProfileTwins(parts[1])
                HISTORY_ERASURE -> HistoryErasure(parts[1])
                SETTING -> Setting(null, parts[1])
                DEVICE -> Device(parts[1])
                VARIANT -> Variant(parts[1])
                else -> null
            }
            3 -> when (parts[0]) {
                SETTING -> Setting(parts[1], parts[2])
                PLAYLIST -> Playlist(parts[1], parts[2])
                MOVIES_SEEN -> MoviesSeen(parts[1], parts[2])
                else -> null
            }
            else -> when (parts.firstOrNull()) {
                HISTORY -> if (parts.size == 4) History(parts[1], Channel(parts[2], parts[3])) else null
                SERIES_WATCHED -> if (parts.size == 4) SeriesWatched(parts[1], parts[2], parts[3]) else null
                EPISODES_SEEN -> if (parts.size == 4) EpisodesSeen(parts[1], parts[2], parts[3]) else null
                REMINDER -> if (parts.size == 4 && Reminder.DIGEST.matches(parts[3])) Reminder(parts[1], parts[2], parts[3]) else null
                RESUME -> ResumeTarget.read(parts.drop(2))?.let { Resume(parts[1], it) }
                else -> null
            }
        }
    }
}

/** What is played from where it was left. */
sealed interface ResumeTarget {
    /** `null` when it is of no source. */
    val sourceId: String?

    /** What names it, after the profile. */
    val parts: List<String>

    data class Movie(override val sourceId: String, val key: String) : ResumeTarget {
        override val parts get() = listOf(MOVIE, sourceId, key)
    }

    /** The episode [key] of [series]. */
    data class Episode(override val sourceId: String, val series: String, val key: String) : ResumeTarget {
        override val parts get() = listOf(EPISODE, sourceId, series, key)
    }

    /** The programme that [channel] showed at [startMillis], UTC. */
    data class Replay(val channel: Channel, val startMillis: Long) : ResumeTarget {
        override val sourceId get() = channel.sourceId
        override val parts get() = listOf(REPLAY, channel.sourceId, channel.key, "$startMillis")
    }

    /** The recording [id], random. It stays when the source it was made from goes. Nothing plays any yet. */
    data class Recording(val id: String) : ResumeTarget {
        override val sourceId get() = null
        override val parts get() = listOf(RECORDING, id)
    }

    companion object {
        internal fun read(parts: List<String>): ResumeTarget? = when {
            parts.size == 2 && parts[0] == RECORDING -> Recording(parts[1])
            parts.size == 3 && parts[0] == MOVIE -> Movie(parts[1], parts[2])
            parts.size == 4 && parts[0] == EPISODE -> Episode(parts[1], parts[2], parts[3])
            parts.size == 4 && parts[0] == REPLAY -> parts[3].toLongOrNull()?.let { Replay(Channel(parts[1], parts[2]), it) }
            else -> null
        }
    }
}

private const val SOURCE = "source"
/** The value of a field that says all by being there. */
val SAID = OverlayValue.Integer(1)

private const val GUIDE = "epg_source"
private const val SOURCE_INDEX = "source_index"
private const val SOURCE_FILE = "source_file"
private const val PROFILE = "profile"
private const val SOURCE_TWINS = "source_twins"
private const val PROFILE_TWINS = "profile_twins"
private const val APART = "apart"
private const val MERGED = "merged"
private const val HISTORY = "history"
private const val HISTORY_ERASURE = "history_erasure"
private const val RESUME = "resume"
internal const val SETTING = "setting"
internal const val DEVICE = "device"
private const val VARIANT = "variant"
private const val PLAYLIST = "playlist"
internal const val MOVIE = "movie"
private const val REPLAY = "replay"
private const val RECORDING = "recording"
internal const val EPISODE = "episode"
private const val SERIES_WATCHED = "series_watched"
private const val EPISODES_SEEN = "episodes_seen"
private const val MOVIES_SEEN = "movies_seen"
private const val REMINDER = "reminder"
