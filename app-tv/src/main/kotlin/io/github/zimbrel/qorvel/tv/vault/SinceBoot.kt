package io.github.zimbrel.qorvel.tv.vault

import android.os.SystemClock
import kotlin.time.AbstractLongTimeSource
import kotlin.time.DurationUnit

/** The time that goes by, that when the device sleeps included: the usual one stands still then. */
internal object SinceBoot : AbstractLongTimeSource(DurationUnit.NANOSECONDS) {
    override fun read(): Long = SystemClock.elapsedRealtimeNanos()
}
