package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.live.LiveState

/** The app opens, or opens again, on the screen chosen for it: one for each time, told apart by identity. */
internal class StartRequest

/** What the screens showed: where the list was open, what the guide was opened on, what played. */
internal class KeptPlace(val list: ChannelListState<Channel>?, val guide: GuidePlace?, val playing: LiveState<Channel>?) {

    /**
     * What of it can open again over [channels], those the profile sees now: a channel that is no longer among them, one of the adult
     * channels that were locked again, is not named. The list that opened over [list] opens on [fallback] instead, when it was on such a
     * channel or when it was what a channel that is gone had the screen to itself under.
     */
    fun within(channels: Set<Channel>, fallback: ChannelListState<Channel>): KeptPlace {
        val kept = playing?.takeIf { it.channel in channels }
        val over = guide?.takeIf { it.channel == null || it.channel in channels }
        val open = when {
            list != null -> list.takeIf { it.channel == null || it.channel in channels } ?: fallback
            kept != null -> null
            else -> fallback
        }
        return KeptPlace(open, over, kept)
    }
}

/**
 * Where the screens are, kept for the screens that take their place when the adult channels are locked again, which makes them anew:
 * whoever comes back finds what was on, but for what showed an adult channel.
 */
internal class PlaceKeeper {
    /** Reads what the screens show now. */
    var reader: (() -> KeptPlace)? = null

    private var held: KeptPlace? = null

    /** The screens are about to be made again: they open on what is shown now. */
    fun hold() {
        held = reader?.invoke()
    }

    /** What the screens made anew open on, once. */
    fun take(): KeptPlace? = held.also { held = null }
}
