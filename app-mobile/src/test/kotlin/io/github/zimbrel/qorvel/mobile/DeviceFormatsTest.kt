package io.github.zimbrel.qorvel.mobile

import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import java.util.TimeZone
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The hours follow the clock of Android, 12 or 24 hours, then the language when none is chosen, as on the TV. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [24, 34])
class DeviceFormatsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val zone = TimeZone.getDefault()
    private val inFront = MutableStateFlow(true)
    private var read = ""

    @Before
    fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @After
    fun restore() = TimeZone.setDefault(zone)

    private fun choose(clock: String?) =
        Settings.System.putString(ApplicationProvider.getApplicationContext<Context>().contentResolver, Settings.System.TIME_12_24, clock)

    private fun show(): String {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            DeviceFormats(inFront) { read = LocalUiFormats.current.time(Instant.parse("2026-12-23T20:10:00Z")) }
        }
        compose.waitForIdle()
        return read.replace(' ', ' ')
    }

    @Config(qualifiers = "fr")
    @Test
    fun withoutAChoiceTheLanguageDecides() {
        choose(null)
        assertEquals("20:10", show())
    }

    @Config(qualifiers = "fr")
    @Test
    fun twelveHoursChosenInFrench() {
        choose("12")
        assertEquals("8:10 PM", show())
    }

    @Config(qualifiers = "en-rUS")
    @Test
    fun twentyFourHoursChosenInEnglish() {
        choose("24")
        assertEquals("20:10", show())
    }

    /** Chosen in the settings of the device, the app behind them. */
    @Config(qualifiers = "en-rUS")
    @Test
    fun anotherChoiceShowsOnceTheAppIsBack() {
        choose("12")
        assertEquals("8:10 PM", show())
        inFront.value = false
        compose.waitForIdle()
        choose("24")
        inFront.value = true
        compose.waitForIdle()
        assertEquals("20:10", read)
    }
}
