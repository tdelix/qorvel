package io.github.zimbrel.qorvel.tv.channels

import android.os.Trace

/** The sections of the system trace the bench times, around what the screens make of a list. */
internal object ListSections {
    const val OF = "ChannelLists.of"
    const val RECENT = "ChannelLists.withRecent"

    /** Marks [name] while [block] runs, on one thread: Android 7 has no section that spans several. */
    inline fun <T> traced(name: String, block: () -> T): T {
        Trace.beginSection(name)
        try {
            return block()
        } finally {
            Trace.endSection()
        }
    }
}
