package io.github.zimbrel.qorvel.ui.profiles

import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.groups_title
import io.github.zimbrel.qorvel.resources.guide_gaps_title
import io.github.zimbrel.qorvel.resources.profiles_title
import io.github.zimbrel.qorvel.resources.sources_title
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.profiles.PinWay
import io.github.zimbrel.qorvel.tv.profiles.ProfilesSource
import io.github.zimbrel.qorvel.ui.SettingsMenu
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.capture
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf

/** The profiles, and the questions their PINs ask. */
class ProfilesCaptureTest {
    private val adult = ViewerProfile("1", "Camille", null, hasPin = true)
    private val other = ViewerProfile("2", "Un profil dont le nom est bien plus long que la ligne", null)
    private val child = ViewerProfile("3", "Tim", null, isChild = true, hasPin = true, ratingCap = 12)

    private fun pin(wait: Duration = Duration.ZERO) = PinSource({ PinAttempt.Wrong(Duration.ZERO) }, { wait })
    private val yes = CompletableDeferred(true)
    private val source = ProfilesSource(
        flowOf(listOf(adult, other, child)), { _, _, _ -> yes }, { _, _, _ -> yes }, { _, _ -> yes }, { pin() }, { CompletableDeferred(null) }, { _, _, _ -> yes }, { _, _ -> yes }, { _, _, _ -> yes },
    )

    private fun shown(name: String, width: Int, height: Int = 640, fontScale: Float = 1f, inUse: ViewerProfile = adult) =
        capture(name, width, height, fontScale) { ProfilesScreen(Viewer(inUse), source, ProfileChanges({ _, _ -> yes }, { _, _ -> yes }, {}), {}) }

    @Test fun at360() = shown("profiles-360", 360)

    @Test fun at130PercentText() = shown("profiles-360-text130", 360, 740, fontScale = 1.3f)

    @Test fun sideways() = shown("profiles-740x360", 740, 360)

    @Test fun at840() = shown("profiles-840", 840)

    /** Nothing is said of the adult channels. */
    @Test fun fromAChild() = shown("profiles-child-360", 360, inUse = child)

    @Test fun edit() = capture("profiles-edit-360", 360) { EditPanel(adult, {}, {}, {}, {}, {}) }

    @Test fun cap() = capture("profiles-cap-360", 360) { CapPanel(child, {}) }

    @Test fun ask() = capture("pin-360", 360, 400) { PinPanel(pin(), {}, {}, null, {}) }

    @Test fun waiting() = capture("pin-wait-740x360-text130", 740, 360, 1.3f) { PinPanel(pin(5.minutes), {}, {}, "Tim", {}) }

    @Test fun new() = capture("pin-new-360-text130", 360, 640, 1.3f) { NewPinPanel("Make a PIN for this profile", {}, {}) }

    @Test fun forgotten() = capture("pin-forgotten-360", 360, 400) { ForgottenPinPanel(PinWay.Leaving(listOf(adult)) { pin() }, {}, {}) }

    @Test fun settingsOfAChild() = capture("settings-child-360", 360) {
        SettingsMenu(listOf(Res.string.sources_title to {}, Res.string.guide_gaps_title to {}, Res.string.groups_title to {}, Res.string.profiles_title to {}))
    }
}
