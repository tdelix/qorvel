package io.github.zimbrel.qorvel.tv.live

/** The moments of a zap, from the channel asked for to its picture moving, for whoever times it. */
interface ZapMarks {
    /** A channel is asked for: nothing was done for it yet. */
    fun asked()

    /** The first picture of the stream just opened. */
    fun firstImage()

    /** It plays: once as it starts, then again each time it goes on, after a pause or once more of it is loaded. */
    fun playing()

    companion object {
        val NONE = object : ZapMarks {
            override fun asked() = Unit
            override fun firstImage() = Unit
            override fun playing() = Unit
        }
    }
}
