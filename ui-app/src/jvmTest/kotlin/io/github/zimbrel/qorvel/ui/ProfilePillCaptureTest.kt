package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.ui.live.LaterScreen
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred

/** The profile in use, at the top of the screens or at the head of their menu, and those it leads to. */
class ProfilePillCaptureTest {
    private val language = Locale.getDefault()
    private val lea = ViewerProfile("1", "Léa", null, hasPin = true)
    private val nadia = ViewerProfile("2", "Nadia", null)
    private val tim = ViewerProfile("3", "Tim", null, isChild = true, hasPin = true, ratingCap = 12)
    private val long = ViewerProfile("4", "Les petits-enfants du dimanche après-midi", null)

    @BeforeTest
    fun inFrance() = Locale.setDefault(Locale.FRANCE)

    @AfterTest
    fun restore() = Locale.setDefault(language)

    private fun switch(current: ViewerProfile, vararg all: ViewerProfile) =
        ProfileSwitch(current, all.toList(), { PinSource({ PinAttempt.Wrong(Duration.ZERO) }, { Duration.ZERO }) }, { _, _ -> CompletableDeferred(true) }, {})

    private fun frame(name: String, width: Int, height: Int = 640, fontScale: Float = 1f, current: ViewerProfile = lea) = capture(name, width, height, fontScale) {
        MainFrame(MainEntry.GUIDE, {}, profiles = switch(current, lea, nadia, tim, long)) { LaterScreen(MainEntry.GUIDE) }
    }

    @Test fun upright360() = frame("pill-360", 360)

    @Test fun upright360LargestText() = frame("pill-360-text200", 360, fontScale = 2f)

    @Test fun upright360LongName() = frame("pill-long-360", 360, current = long)

    @Test fun beside600() = frame("pill-600", 600)

    @Test fun beside840() = frame("pill-840", 840, current = long)

    @Test fun sideways740() = frame("pill-740x360", 740, 360)

    @Test fun sideways740LargestText() = frame("pill-740x360-text200", 740, 360, fontScale = 2f, current = long)

    private fun panel(name: String, width: Int = 360, height: Int = 440, fontScale: Float = 1f, hasFailed: Boolean = false, vararg all: ViewerProfile = arrayOf(lea, nadia, tim)) =
        capture(name, width, height, fontScale) {
            Box(Modifier.fillMaxWidth().padding(top = 40.dp), Alignment.TopCenter) { ProfilePanel(switch(lea, *all), hasFailed, {}, {}) }
        }

    /** In each of the languages of the app. */
    @Test
    fun theListInEachLanguage() = listOf("en", "fr", "de", "es", "nl").forEach {
        Locale.setDefault(Locale.forLanguageTag(it))
        panel("profile-list-360-$it")
    }

    @Test fun theListInTheLargestText() = panel("profile-list-360-text200", height = 740, fontScale = 2f, hasFailed = true, all = arrayOf(lea, long, tim))

    @Test fun theListBeside840() = panel("profile-list-840", 840)
}
