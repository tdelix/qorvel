package io.github.zimbrel.qorvel.ui.profiles

import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.profiles.PinWay
import io.github.zimbrel.qorvel.tv.profiles.PinWords
import io.github.zimbrel.qorvel.tv.profiles.ProfileCreation
import io.github.zimbrel.qorvel.tv.profiles.ProfilesSource
import io.github.zimbrel.qorvel.tv.vault.PinWordsFlow
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.vault.ForgottenPinWordsPanel
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf

/** The profiles, and the questions their PINs ask. */
class ProfilesCaptureTest {
    private val adult = ViewerProfile("1", "Camille", null, hasPin = true)
    private val other = ViewerProfile("2", "Un profil dont le nom est bien plus long que la ligne", null)
    private val child = ViewerProfile("3", "Tim", null, isChild = true, hasPin = true, ratingCap = 12)

    private fun pin(wait: Duration = Duration.ZERO) = PinSource({ PinAttempt.Wrong(Duration.ZERO) }, { wait })
    private val yes = CompletableDeferred(true)
    private val source = ProfilesSource(
        flowOf(listOf(adult, other, child)), { _, _, _ -> CompletableDeferred(ProfileCreation.MADE) }, { _, _, _ -> yes }, { _, _ -> yes }, { pin() }, { _, _ -> CompletableDeferred(null) }, { _, _, _ -> yes }, { _, _ -> yes }, { _, _, _ -> yes },
    )

    private fun shown(name: String, width: Int, height: Int = 640, fontScale: Float = 1f, inUse: ViewerProfile = adult) =
        capture(name, width, height, fontScale) { ProfilesScreen(Viewer(inUse), source, ProfileChanges({ _, _ -> yes }, { _, _ -> yes }, {}), {}) }

    @Test fun at360() = shown("profiles-360", 360)

    @Test fun at130PercentText() = shown("profiles-360-text130", 360, 740, fontScale = 1.3f)

    @Test fun sideways() = shown("profiles-740x360", 740, 360)

    @Test fun at600() = shown("profiles-600", 600)

    @Test fun at840() = shown("profiles-840", 840)

    /** Nothing is said of the adult channels. */
    @Test fun fromAChild() = shown("profiles-child-360", 360, inUse = child)

    @Test fun edit() = capture("profiles-edit-360", 360) { EditPanel(adult, {}, {}, {}, {}, {}) }

    @Test fun cap() = capture("profiles-cap-360", 360) { CapPanel(child, {}) }

    @Test fun ask() = capture("pin-360", 360, 400) { PinPanel(pin(), {}, {}, null, {}) }

    @Test fun waiting() = capture("pin-wait-740x360-text130", 740, 360, 1.3f) { PinPanel(pin(5.minutes), {}, {}, "Tim", {}) }

    @Test fun new() = capture("pin-new-360-text130", 360, 640, 1.3f) { NewPinPanel("Make a PIN for this profile", {}, {}) }

    @Test fun forgotten() = capture("pin-forgotten-360", 360, 400) { ForgottenPinPanel(PinWay.Leaving(listOf(adult)) { pin() }, {}, {}) }

    private val asked = PinWords.Asked({ _, _ -> }, { _, _ -> false })

    @Test fun forgottenWithAVault() = capture("pin-forgotten-words-360", 360, 480) { ForgottenPinPanel(PinWay.None, {}, {}, words = asked) }

    @Test fun forgottenWithAVaultAndAnotherAdult() = capture("pin-forgotten-words-leave-360-text130", 360, 640, 1.3f) { ForgottenPinPanel(PinWay.Leaving(listOf(adult)) { pin() }, {}, {}, words = asked) }

    @Test fun forgottenOnADeviceThatReadNotAll() = capture("pin-forgotten-words-part-360", 360, 640) { ForgottenPinPanel(PinWay.None, {}, {}, words = PinWords.InPart) }

    private fun words(end: WordsForPinAttempt) = PinWordsFlow(CoroutineScope(Dispatchers.Unconfined), { end }, { (end as? WordsForPinAttempt.Waiting)?.left ?: Duration.ZERO }) {}

    @Test fun wordsToType() = words(WordsForPinAttempt.Wrong(Duration.ZERO)).let { flow -> flow.choose("abandon"); capture("pin-words-360", 360, 760) { ForgottenPinWordsPanel(flow, {}) } }

    @Test fun wrongWords() = words(WordsForPinAttempt.Wrong(Duration.ZERO)).let { flow -> flow.paste(WORDS); capture("pin-words-wrong-840", 840, 1040) { ForgottenPinWordsPanel(flow, {}) } }

    @Test fun wordsThatWait() = words(WordsForPinAttempt.Waiting(4.minutes)).let { flow -> flow.paste(WORDS); capture("pin-words-wait-360", 360, 1000) { ForgottenPinWordsPanel(flow, {}) } }

    @Test fun newPinKept() = capture("pin-forgotten-saved-360", 360, 300) { PinSavedPanel({}) }

    private companion object {
        /** They open nothing. */
        val WORDS = List(24) { if (it % 2 == 0) "abandon" else "zoo" }.joinToString(" ")
    }
}
