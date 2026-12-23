package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.overlay.Channel

/** What the user answers of the channels of several sources, for every profile; [name] is what the answer is told with once it is written. */
sealed interface SameGesture<out C : Any> : OrganizeGesture<C> {
    val name: String

    /** Asks whether [channel] is the one of the other sources, or to separate it: it writes nothing itself. */
    data class Ask<C : Any>(val channel: C) : SameGesture<C> {
        override val name get() = ""
    }

    data class Take(val channels: List<Channel>, override val name: String) : SameGesture<Nothing>
    data class Refuse(val channels: List<Channel>, override val name: String) : SameGesture<Nothing>

    /** Takes [channel] out of the variant with the identifier [variant]. */
    data class Separate(val variant: String, val channel: Channel, override val name: String) : SameGesture<Nothing>
}
