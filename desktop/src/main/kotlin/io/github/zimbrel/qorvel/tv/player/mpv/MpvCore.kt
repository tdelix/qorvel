package io.github.zimbrel.qorvel.tv.player.mpv

import io.github.zimbrel.qorvel.tv.player.PictureOutput

/**
 * One mpv player, as the engine sees it: [NativeMpvCore] is the real one. What it is asked may wait for libmpv: never on the thread of the
 * screens. Its calls may come from any one thread at a time.
 */
interface MpvCore {
    /** Hears what mpv says, on a thread of the player. */
    fun interface Listener {
        fun onEvent(event: MpvEvent)
    }

    /** Whether mpv took the command; it does it later. */
    fun command(vararg arguments: String): Boolean

    /** Opens [address] in the place of what plays. Returns the number its events come under, null when mpv does not take it. */
    fun open(address: String): Long? = if (command("loadfile", address, "replace")) get("playlist/0/id")?.toLongOrNull() else null

    fun set(property: String, value: String): Boolean

    /** Null when mpv does not know it, now or ever. */
    fun get(property: String): String?

    /** The pictures go to [output], or nowhere when null. Returns once nothing more is drawn on the one before. */
    fun setOutput(output: PictureOutput?)

    /** How many pictures mpv gave since the start, whether an output showed them or not. */
    val pictures: Long

    /** Ends the player and its threads. Nothing is told afterwards, nor may be asked. */
    fun release()
}

/** What mpv said. The rest of its events are of no use here. */
sealed interface MpvEvent {
    /** The stream [MpvCore.open] gave the number [entry] is being opened: what mpv says next is of it. */
    data class Started(val entry: Long) : MpvEvent

    /** Its tracks are known. */
    data object Loaded : MpvEvent

    /** It plays, or plays again after it moved. */
    data object Playing : MpvEvent

    /** The picture has another size, or there is none any more. */
    data object PictureChanged : MpvEvent

    /** Nothing more of the stream started last is open. [error] is an `mpv_error`, 0 without one. */
    data class Ended(val reason: EndReason, val error: Int = 0) : MpvEvent

    /** A property observed has another [value], null when it has none. */
    data class Changed(val property: String, val value: String?) : MpvEvent
}

enum class EndReason {
    /** Played to its end, or its connection closed as if it were. */
    FINISHED,

    /** Asked to stop, or replaced. */
    STOPPED,
    FAILED,

    /** A list whose addresses take its place. */
    REPLACED_BY_ITS_LIST,
}
