package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.profile.DEFAULT_PROFILE_NAME
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.profiles.ForgottenPin
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.profiles.PinWay
import io.github.zimbrel.qorvel.tv.profiles.ProfilesDialog
import io.github.zimbrel.qorvel.tv.profiles.ProfilesSource
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog

/** The profiles over the screen, with fictive ones. */
class ProfilesScreenshotTest : ScreenshotTest() {

    @Composable
    private fun Profiles(language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr, pin: PinSource = PIN, current: ViewerProfile = PROFILES[1], showsAdults: Boolean = false, all: List<ViewerProfile> = PROFILES, isSaved: Boolean = false) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            AppScreen {
                ProfilesDialog(
                    current,
                    remember { ProfilesSource(flowOf(all), { _, _, _ -> CompletableDeferred(isSaved) }, { _, _, _ -> CompletableDeferred(false) }, { _, _ -> CompletableDeferred(false) }, { pin }, { CompletableDeferred(null) }, { _, _, _ -> CompletableDeferred(false) }, { _, _ -> CompletableDeferred(false) }, { _, _, _ -> CompletableDeferred(false) }) },
                    showsAdults, onUse = { _, _ -> }, onDelete = {}, onAdults = {}, onClose = {},
                )
            }
        }
    }

    private fun press(text: String) {
        compose.onAllNodes(hasText(text)).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun theProfiles() = screenshots("profiles") { Profiles() }

    /** With what is said when nothing could be written. */
    @Test
    fun theProfilesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("profiles-$language", then = {
            press(ADD.getValue(language))
            compose.onAllNodes(hasSetTextAction()).onLast().run {
                performTextReplacement("Zoé")
                performImeAction()
            }
            compose.waitForIdle()
        }) { Profiles(language) }
        // It would darken the next one.
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    /** After too many wrong ones. */
    @Test
    fun thePinInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("pin-$language", then = { press(ADD.getValue(language)) }) { Profiles(language, pin = WAITING, current = PROFILES[3]) }
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    private fun type(vararg pins: String) = pins.forEachIndexed { index, pin ->
        compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[index].run {
            performTextReplacement(pin)
            performImeAction()
        }
        compose.waitForIdle()
    }

    @Test
    fun aWrongPin() = screenshot("pin-wrong", then = {
        press("Ajouter un profil")
        type("0000")
    }) { Profiles(current = PROFILES[3]) }

    @Test
    fun aPinBeingTyped() = screenshot("pin-typed", then = {
        press("Ajouter un profil")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement("123")
    }) { Profiles(current = PROFILES[3]) }

    private fun newChild(language: String = "fr") {
        press(ADD_CHILD.getValue(language))
        compose.onAllNodes(hasSetTextAction()).onLast().run {
            performTextReplacement("Zoé")
            performImeAction()
        }
        compose.waitForIdle()
        type("1234", "4321")
    }

    @Test
    fun thePinOfANewChildInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("pin-new-$language", then = { newChild(language) }) { Profiles(language) }
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    @Test
    fun theFirstPinOfAProfileInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("pin-create-$language", then = { press(ADULTS.getValue(language)) }) { Profiles(language) }
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    @Test
    fun theProfilesWhileTheAdultChannelsShow() = screenshot("profiles-adults") { Profiles(showsAdults = true) }

    @Test
    fun thePinOfANewChildInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("pin-new-large", then = { newChild() }) { Profiles() }
    }

    @Test
    fun thePinOfANewChildFromRightToLeft() = screenshot("pin-new-rtl", then = { newChild() }) { Profiles(direction = LayoutDirection.Rtl) }

    @Test
    fun aNameForANewProfile() = screenshot("profiles-add", then = { press("Ajouter un profil") }) { Profiles() }

    private fun edit(language: String, vararg then: Map<String, String>) {
        // Of the third one, whose name is long.
        compose.onAllNodes(hasContentDescription(EDIT.getValue(language), substring = true))[2].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        then.forEach { press(it.getValue(language)) }
    }

    @Test
    fun whatCanBeDoneWithAProfile() = screenshot("profiles-edit", then = { edit("fr") }) { Profiles() }

    @Test
    fun theLastQuestionInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("profiles-delete-$language", then = { edit(language, DELETE) }) { Profiles(language) }
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    @Test
    fun theLastQuestionInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("profiles-delete-large", then = { edit("fr", DELETE) }) { Profiles() }
    }

    @Test
    fun thePinOfAnotherChild() = screenshot("pin-other", then = {
        compose.onAllNodes(hasContentDescription("Modifier", substring = true))[3].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        press("Supprimer")
    }) { Profiles() }

    /** More than the screen holds, the one in use among the last. */
    @Test
    fun manyProfiles() = screenshot("profiles-many") {
        Profiles(current = MANY[6], all = MANY)
    }

    @Test
    fun manyProfilesInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("profiles-many-large") { Profiles(current = MANY[6], all = MANY) }
    }

    @Test
    fun manyProfilesFromRightToLeft() = screenshot("profiles-many-rtl") {
        Profiles(direction = LayoutDirection.Rtl, current = MANY[6], all = MANY)
    }

    @Test
    fun theAgeLimitInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("profiles-cap-$language", then = {
            edit(language)
            compose.onAllNodes(hasText(CAP.getValue(language), substring = true)).onLast().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }) { Profiles(language) }
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    /** What can be done with one that has a limit. */
    @Test
    fun aProfileWithALimit() = screenshot("profiles-edit-limit", then = { edit("fr") }) {
        Profiles(all = PROFILES.map { if (it.id == "3") it.copy(hasPin = true, ratingCap = 12) else it })
    }

    @Test
    fun theAdviceThatFollowsAChildsProfileInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("profiles-advice-$language", then = {
            newChild(language)
            type("1234", "1234")
        }) { Profiles(language, isSaved = true) }
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    private fun forgotten(language: String = "fr") {
        press(ADD.getValue(language))
        press(FORGOTTEN.getValue(language))
    }

    /** The longest of what it says. */
    @Test
    fun aForgottenPinThatNobodyReplacesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("pin-forgotten-$language", then = { forgotten(language) }) { Profiles(language, pin = pinOf(PinWay.None), current = PROFILES[3]) }
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    @Test
    fun aForgottenPinOfAChildWithTheWaysOut() = screenshot("pin-forgotten-leave", then = { forgotten() }) {
        Profiles(pin = pinOf(PinWay.Leaving(PROFILES.take(2)) { PIN }), current = PROFILES[3])
    }

    @Test
    fun theProfilesInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("profiles-large") { Profiles() }
    }

    @Test
    fun theProfilesFromRightToLeft() = screenshot("profiles-rtl") { Profiles(direction = LayoutDirection.Rtl) }

    private companion object {
        fun pinOf(way: PinWay) = PinSource({ PinAttempt.Wrong(Duration.ZERO) }, { Duration.ZERO }, ForgottenPin({ way }) { _, _ -> })
        val PIN = pinOf(PinWay.None)
        val WAITING = PinSource({ PinAttempt.Waiting(4.minutes) }, { 4.minutes }, PIN.forgotten)
        val MANY = listOf("Parents", "Léa", "Noé", "Zoé", "Grand-mère", "Salon", "Chambre", "Invités").mapIndexed { index, name -> ViewerProfile("$index", name, null) }
        val CAP = mapOf("en" to "Age limit", "fr" to "Limite d’âge", "nl" to "Leeftijdsgrens", "de" to "Altersgrenze", "es" to "Límite de edad")
        val FORGOTTEN = mapOf("en" to "Forgotten?", "fr" to "Code oublié ?", "nl" to "Vergeten?", "de" to "Vergessen?", "es" to "¿Olvidado?")
        val PROFILES = listOf(
            ViewerProfile("1", DEFAULT_PROFILE_NAME, null), ViewerProfile("2", "Léa", null), ViewerProfile("3", "Les petits-enfants du dimanche après-midi", null), ViewerProfile("4", "Noé", null, isChild = true, hasPin = true),
        )
        val ADD_CHILD = mapOf(
            "en" to "Add a child’s profile", "fr" to "Ajouter un profil enfant", "nl" to "Kinderprofiel toevoegen", "de" to "Kinderprofil hinzufügen", "es" to "Añadir un perfil infantil",
        )
        val ADULTS = mapOf(
            "en" to "Show the adult channels", "fr" to "Afficher les chaînes adultes", "nl" to "Zenders voor volwassenen tonen", "de" to "Erwachsenensender anzeigen",
            "es" to "Mostrar los canales para adultos",
        )
        val EDIT = mapOf("en" to "Edit", "fr" to "Modifier", "nl" to "Bewerken", "de" to "Bearbeiten", "es" to "Modificar")
        val DELETE = mapOf("en" to "Delete", "fr" to "Supprimer", "nl" to "Verwijderen", "de" to "Löschen", "es" to "Eliminar")
        val ADD = mapOf(
            "en" to "Add a profile", "fr" to "Ajouter un profil", "nl" to "Profiel toevoegen", "de" to "Profil hinzufügen", "es" to "Añadir un perfil",
        )
    }
}
