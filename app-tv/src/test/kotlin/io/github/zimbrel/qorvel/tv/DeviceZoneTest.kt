package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import kotlin.time.Instant

/** The times shown follow the zone a test asks for, whatever an earlier one left in the process. */
@RunWith(RobolectricTestRunner::class)
class DeviceZoneTest {

    private val formats = LocaleFormats(Locale.FRENCH, is24Hour = true)

    private fun timeIn(zone: String, then: () -> Unit = {}): String {
        var time = ""
        val body = object : Statement() {
            override fun evaluate() {
                time = formats.time(AT)
                then()
            }
        }
        DeviceZone(zone).apply(body, Description.EMPTY).evaluate()
        return time
    }

    @Test
    fun eachZoneReplacesTheOneBeforeAndGivesItBack() {
        val own = formats.time(AT)
        assertEquals("18:41", timeIn("UTC") {
            assertEquals("20:41", timeIn("Europe/Paris"))
            assertEquals("18:41", formats.time(AT))
        })
        assertEquals("03:41", timeIn("Asia/Tokyo"))
        assertEquals(own, formats.time(AT))
    }

    private companion object {
        val AT = Instant.parse("2026-07-10T18:41:20Z")
    }
}
