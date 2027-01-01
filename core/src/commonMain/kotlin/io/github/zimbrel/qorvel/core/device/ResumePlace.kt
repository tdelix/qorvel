package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What was open when the app was left, over the picture or alone. */
@Serializable
enum class ResumeScreen {
    /** The list of the channels, on its line; what plays is in the window. */
    LIST,

    /** The guide, on its line; what plays is in the window. */
    GUIDE,

    /** What plays has the whole screen. */
    PICTURE,
}

/** A channel, and the key of the group it was chosen in. Nothing else of it: not its name, nor its address. */
@Serializable
data class ResumeLine(val source: String, val key: String, val group: String? = null) {
    val channel: Channel get() = Channel(source, key)
}

/** A programme of the past that played, seen up to [positionMs] of it. */
@Serializable
data class ResumeReplay(val startMs: Long, val endMs: Long, val positionMs: Long = 0)

/**
 * Where the viewer of the profile [profile] was: the [screen] that was open, on the line [line] of the list or the guide, and what
 * [playing] under it, or on its own, with its [replay] when it was a programme of the past.
 */
@Serializable
data class ResumePlace(
    val profile: String,
    val screen: ResumeScreen,
    val line: ResumeLine? = null,
    val playing: ResumeLine? = null,
    val replay: ResumeReplay? = null,
)

/** What opens first on a [ResumePlace] once it met the channels of the profile. */
data class ResumedPlaying(val channel: Channel, val group: String?, val replay: ReplaySlot?, val position: Duration)

/**
 * The place kept in `device_setting`, a single one for the device, never synchronised. Every call blocks on the database. What cannot be
 * read is no place, and a place of another profile is never given.
 */
class ResumeStore(private val settings: DeviceSettingStore) {

    private fun read(): ResumePlace? = settings.get(SETTING_KEY)?.takeIf { it.isNotEmpty() }?.let { stored ->
        try {
            JSON.decodeFromString(ResumePlace.serializer(), stored)
        } catch (_: kotlinx.serialization.SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun load(profileId: String): ResumePlace? = read()?.takeIf { it.profile == profileId }

    /** Keeps [place]; the position of a replay already kept stays, a position is told by [savePosition]. */
    fun save(place: ResumePlace) {
        val kept = read()
        val replay = place.replay?.let { now ->
            val before = kept?.takeIf { it.profile == place.profile && it.playing == place.playing }?.replay?.takeIf { it.startMs == now.startMs && it.endMs == now.endMs }
            if (before != null) now.copy(positionMs = before.positionMs) else now
        }
        write(place.copy(replay = replay))
    }

    /** How far the replay of the place kept was seen; nothing when it keeps none. */
    fun savePosition(position: Duration) {
        val kept = read() ?: return
        val replay = kept.replay ?: return
        write(kept.copy(replay = replay.copy(positionMs = position.inWholeMilliseconds.coerceAtLeast(0))))
    }

    /** Writes nothing where nothing is kept. */
    fun clear() {
        if (!settings.get(SETTING_KEY).isNullOrEmpty()) settings.put(SETTING_KEY, "")
    }

    /** Forgets the place of the profile [profileId], if it is the one kept. */
    fun clearOfProfile(profileId: String) {
        if (read()?.profile == profileId) clear()
    }

    /** Forgets the place if it is on a channel of the source [sourceId]. */
    fun clearOfSource(sourceId: String) {
        val kept = read() ?: return
        if (kept.line?.source == sourceId || kept.playing?.source == sourceId) clear()
    }

    private fun write(place: ResumePlace) = settings.put(SETTING_KEY, JSON.encodeToString(ResumePlace.serializer(), place))

    companion object {
        const val SETTING_KEY = "resume_place"
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}

/**
 * What opens on this place. [shown] are the channels of the profile now; [canReplay] tells whether a programme of a channel can still be
 * replayed. A channel that is no longer among [shown], hidden, locked or gone, is not named: the list opens, and nothing plays of it. A
 * replay that is over, or that the provider no longer keeps, or of a channel without one, leaves the live of its channel. Null, which is to wait, when the list of one of its channels is
 * still to come, or about to be made again, as [isAwaited] tells.
 */
fun ResumePlace.target(shown: Set<Channel>, canReplay: (Channel, ReplaySlot) -> Boolean, isAwaited: (Channel) -> Boolean = { false }): StartTarget? {
    if (listOfNotNull(line?.channel, playing?.channel).any(isAwaited)) return null
    val on = line?.channel
    if (screen != ResumeScreen.PICTURE && (on == null || on !in shown)) return StartTarget.List
    val channel = playing?.channel?.takeIf { it in shown }
    if (screen == ResumeScreen.PICTURE && channel == null) return StartTarget.List
    val resumed = channel?.let { playing ->
        val slot = replay?.takeIf { it.endMs > it.startMs }?.let { ReplaySlot(Instant.fromEpochMilliseconds(it.startMs), Instant.fromEpochMilliseconds(it.endMs)) }
        val position = replay?.positionMs?.milliseconds ?: Duration.ZERO
        val keeps = slot != null && canReplay(playing, slot) && slot.end - slot.start - position > END_MARGIN
        ResumedPlaying(playing, this.playing?.group, slot.takeIf { keeps }, if (keeps) position else Duration.ZERO)
    }
    return StartTarget.Resume(screen, on?.takeIf { it in shown }, line?.group, resumed)
}

/** A replay seen up to this close to its end is over. */
private val END_MARGIN = 2.minutes

/**
 * When the position of a replay is written: when it starts, when it is paused, and every [EVERY] while it plays if it moved by more than
 * [MOVED]. [elapsed] is the time since the device started, never its hour.
 */
class PositionWrites(private val elapsed: () -> Duration) {
    private var lastAt: Duration? = null
    private var lastPosition = Duration.ZERO

    /** The replay starts, or is paused: always written. */
    fun onEvent(position: Duration): Boolean = written(position)

    /** The replay plays: written once [EVERY] passed since the last write and the position moved by more than [MOVED]. */
    fun onTick(position: Duration): Boolean {
        val at = lastAt
        if (at != null && (elapsed() - at < EVERY || (position - lastPosition).absoluteValue() <= MOVED)) return false
        return written(position)
    }

    private fun written(position: Duration): Boolean {
        lastAt = elapsed()
        lastPosition = position
        return true
    }

    private fun Duration.absoluteValue() = if (this < Duration.ZERO) -this else this

    companion object {
        val EVERY = 30.seconds
        val MOVED = 10.seconds
    }
}
