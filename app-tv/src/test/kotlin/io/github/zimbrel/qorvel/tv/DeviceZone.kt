package io.github.zimbrel.qorvel.tv

import org.junit.rules.ExternalResource
import java.util.TimeZone

/**
 * Puts the device in the time zone [id] during a test. `TimeZone.setDefault` alone is not enough under Robolectric: ICU,
 * which writes the times shown, keeps the default zone of its first use. Android's own `setDefault` makes it forget
 * that zone, the JDK's does not; a zone kept from an earlier test of the process would then win.
 */
class DeviceZone(private val id: String) : ExternalResource() {
    private lateinit var previous: TimeZone

    override fun before() {
        previous = TimeZone.getDefault()
        set(TimeZone.getTimeZone(id))
    }

    override fun after() = set(previous)

    private fun set(zone: TimeZone) {
        TimeZone.setDefault(zone)
        // What Android's setDefault calls, hidden from apps.
        Class.forName("com.android.icu.util.ExtendedTimeZone").getMethod("clearDefaultTimeZone").invoke(null)
    }
}
