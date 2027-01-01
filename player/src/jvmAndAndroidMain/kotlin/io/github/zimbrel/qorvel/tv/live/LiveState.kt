package io.github.zimbrel.qorvel.tv.live

/**
 * Where the live screen stands. [C] identifies a channel and is compared by equality: the list changes
 * while one plays (refresh, hidden channels), so an index would zap without a key.
 */
data class LiveState<C : Any>(
    val channel: C,
    val bannerVisible: Boolean,
    /** What the viewer asked for, or the system in his stead ([pause]), not what the engine does: [LivePlayer] passes it on. */
    val paused: Boolean,
    /**
     * The group of the list [channel] was chosen in, which the zap goes round; null when it is not known, and the zap then goes round
     * the one a number would give it. A channel may be in several groups, once in each.
     */
    val group: String? = null,
    /** What plays of the past instead of the live, until another channel or its end. */
    val replay: LiveReplay? = null,
    /**
     * The quality of the line [channel] stands for that plays live, chosen by the viewer; null for the line's own, its best. It holds
     * until another line is opened, or a replay: a quality broken today would come back at each opening.
     */
    val variant: C? = null,
    /** Whether the banner is opened in full, its texts whole; only while it shows. */
    val bannerOpen: Boolean = false,
    /** What [variant] took the place of by itself; null, or for another one, where the viewer chose it. Kept with it, for the live opened again to know what was asked for. */
    val switch: LiveSwitch<C>? = null,
)

/** The live went on by itself with [to], where the viewer had asked for [from]: each is a [LiveState.variant], null for the line's own. */
data class LiveSwitch<C : Any>(val from: C?, val to: C?)

fun <C : Any> openLive(channel: C, group: String? = null): LiveState<C> = LiveState(channel, bannerVisible = true, paused = false, group)

/** Paused under its banner, by the viewer or by the system. */
fun <C : Any> LiveState<C>.pause(): LiveState<C> = copy(paused = true, bannerVisible = true)

/**
 * The state once [channel] was asked for by its number, in [group], or that of its quality [variant]. The channel that plays shows
 * its banner and plays on; from a replay, it is its live that comes back.
 */
fun <C : Any> LiveState<C>.tuneTo(channel: C, group: String?, variant: C? = null): LiveState<C> =
    if (channel == this.channel && replay == null && variant == this.variant) copy(bannerVisible = true, bannerOpen = false, switch = null) else openLive(channel, group).copy(variant = variant)

/** The same line once [variant][LiveState.variant] may not play for it: what the viewer chose before the live went on with it by itself, the line's own otherwise. */
fun <C : Any> LiveState<C>.withoutVariant(): LiveState<C> = copy(variant = switch?.takeIf { it.to == variant }?.from, switch = null)

/** The same line, [variant] of it playing instead, null for its best, under its banner. */
fun <C : Any> LiveState<C>.withQuality(variant: C?): LiveState<C> = copy(variant = variant, bannerVisible = true, bannerOpen = false, switch = null)

/**
 * This state, asked for while [current] plays: the line already playing live keeps the quality chosen for it, rather than close its
 * stream for another one, as long as that one still [isOffered] for the line. One put apart since is no longer what the line plays.
 */
fun <C : Any> LiveState<C>.reopenedFrom(current: LiveState<C>?, isOffered: (C) -> Boolean): LiveState<C> =
    if (current != null && channel == current.channel && replay == null && current.replay == null && current.variant?.let(isOffered) != false) copy(variant = current.variant, switch = current.switch) else this
