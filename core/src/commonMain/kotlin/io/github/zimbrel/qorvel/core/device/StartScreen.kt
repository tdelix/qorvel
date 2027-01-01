package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.overlay.Channel

/** What the app opens on, at its launch. */
enum class StartScreen(val id: String) {
    LIST("list"),
    GUIDE("guide"),
    LAST_CHANNEL("last_channel"),
    WHERE_I_WAS("where_i_was"),
    ;

    companion object {
        /** What it opens on until another choice is made, and when what is stored is not one of them. */
        val DEFAULT = LAST_CHANNEL

        fun of(id: String?): StartScreen = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/**
 * What the app opens on, kept in `device_setting` (this device only, never synchronised); [StartScreen.DEFAULT] until a choice is made,
 * and for a value that is not one of them. Every call blocks on the database.
 */
class StartScreenStore(private val settings: DeviceSettingStore) {
    fun load(): StartScreen = StartScreen.of(settings.get(SETTING_KEY))

    /** What was chosen; null until something is, and for a value that is not one of them. */
    fun choice(): StartScreen? = settings.get(SETTING_KEY).let { kept -> StartScreen.entries.firstOrNull { it.id == kept } }

    /** Nothing is chosen any more. */
    fun forget() = settings.remove(SETTING_KEY)

    fun save(choice: StartScreen) = settings.put(SETTING_KEY, choice.id)

    companion object {
        const val SETTING_KEY = "start_screen"
    }
}

/** What opens first, once the choice met the channels of the profile. */
sealed interface StartTarget {
    /** The list of the channels, nothing playing. */
    data object List : StartTarget

    /** The guide, on the line of [channel] when there is one. */
    data class Guide(val channel: Channel?) : StartTarget

    /** [channel] on the whole screen. */
    data class Live(val channel: Channel) : StartTarget

    /** What was open: the [screen], on the line [line] of its group [lineGroup] where it is the list or the guide, with what [playing]. */
    data class Resume(val screen: ResumeScreen, val line: Channel?, val lineGroup: String?, val playing: ResumedPlaying?) : StartTarget

    /** The source whose list opens with it, by the line it is on: null for what opens in the one that is chosen. */
    val sourceId: String?
        get() = when (this) {
            List, is Guide -> null
            is Live -> channel.sourceId
            is Resume -> (line ?: playing?.channel)?.sourceId
        }
}

/**
 * Where the app opens for this choice. [latest] are the channels the profile watched, the last one first; [shown] those its list shows now,
 * which leave out what it hides, what is locked and what is gone. A channel left of [latest] is the next one watched that is still shown, and
 * the list opens when none is. [canLeaveLive] is false when no key of the remote leads out of the picture: it never opens on one then. Null, which is to wait, when the one of [latest] that
 * would open is in a list that is still to come, or about to be made again, as [isAwaited] tells: it may show what was just hidden.
 */
fun StartScreen.target(latest: List<Channel>, shown: Set<Channel>, canLeaveLive: Boolean = true, isAwaited: (Channel) -> Boolean = { false }): StartTarget? {
    val last = latest.firstOrNull { it in shown || isAwaited(it) }
    if (last != null && isAwaited(last) && this != StartScreen.LIST) return null
    return when (this) {
        StartScreen.LIST -> StartTarget.List
        StartScreen.GUIDE -> StartTarget.Guide(last)
        // Without a place kept, the last channel is what the viewer was on.
        StartScreen.LAST_CHANNEL, StartScreen.WHERE_I_WAS -> if (last != null && canLeaveLive) StartTarget.Live(last) else StartTarget.List
    }
}
