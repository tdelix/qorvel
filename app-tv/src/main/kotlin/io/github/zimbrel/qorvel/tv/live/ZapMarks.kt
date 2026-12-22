package io.github.zimbrel.qorvel.tv.live

import android.os.Trace

/**
 * In the system trace, which the bench reads: each moment an empty section, as Android 7 has none that lasts from one message of the
 * looper to another.
 */
internal object TracedZap : ZapMarks {
    override fun asked() = mark("Zap.asked")
    override fun firstImage() = mark("Zap.firstImage")
    override fun playing() = mark("Zap.playing")

    private fun mark(name: String) {
        Trace.beginSection(name)
        Trace.endSection()
    }
}
