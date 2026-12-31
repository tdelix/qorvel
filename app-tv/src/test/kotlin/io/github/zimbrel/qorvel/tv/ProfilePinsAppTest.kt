package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.profiles.PinWords
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.vault.ForgottenPinWordsDialog
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration

/** The PINs and the age limits of the profiles, with the remote alone, over the whole app. Fictive values only. */
class ProfilePinsAppTest : ProfilesAppTest() {

    private fun profile(id: String): ViewerProfile = runBlocking { graph.profiles().first().first { it.id == id } }

    private fun opens(id: String, digits: String) = runBlocking { graph.pin(id).attempt(Pin.of(digits)!!) is PinAttempt.Right }

    private fun givePin(id: String, digits: String) = runBlocking { checkNotNull(graph.createPin(id, Pin.of(digits)!!).await()) }

    /** From a profile that has the remote. */
    private fun edit(entry: String) {
        press(Remote.RIGHT)
        awaitFocus("Modifier")
        press(Remote.OK)
        awaitFocus("Renommer")
        downTo(entry)
        press(Remote.OK)
    }

    private fun forget() {
        press(Remote.DOWN, Remote.RIGHT, Remote.RIGHT)
        awaitFocus("Code oublié ?")
        press(Remote.OK)
        await("Code PIN oublié")
        awaitFocus("Fermer")
    }

    private fun onAChildOf(code: String?): Pair<String, String> {
        val parent = inUse()
        runBlocking { assertTrue(graph.renameProfile(parent, "Parents").await()) }
        val child = child()
        code?.let { givePin(parent, it) }
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        return parent to child
    }

    @Test
    fun theProfileInUseChangesItsPinThenRemovesIt() {
        graph = app.start()
        showPortal()
        val main = inUse()
        openProfiles("Profil principal")
        edit("Créer un code PIN")
        await("Nouveau code PIN de « Profil principal »")
        pin("2468", 0)
        pin("2468", 1)
        await("Le nouveau code PIN est enregistré.")
        assertTrue(opens(main, "2468"))

        // The former one first.
        press(Remote.LEFT)
        edit("Changer le code PIN")
        awaitPin()
        await("Code PIN de ce profil")
        pin("0000")
        await("Ce n’est pas le bon code.")
        pin("2468")
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PIN_FIELD_TAG)).fetchSemanticsNodes().size == 2 }
        pin(CODE, 0)
        pin(CODE, 1)
        compose.waitUntil(TIMEOUT_MS) { opens(main, CODE) }

        press(Remote.LEFT)
        edit("Retirer le code PIN")
        awaitPin()
        pin(CODE)
        await("Le code PIN est retiré.")
        assertFalse(profile(main).hasPin)
    }

    /** Its former one is not asked for; that of the one who gives it is. */
    @Test
    fun aForgottenPinIsReplacedFromAnAdultsProfileWithItsOwn() {
        graph = app.start()
        showPortal()
        val main = inUse()
        val child = child()
        openProfiles("Profil principal")
        press(Remote.DOWN)
        awaitFocus("Léa")
        edit("Changer le code PIN")
        await("Nouveau code PIN de « Léa »")
        pin("2468", 0)
        pin("2468", 1)
        await("Le nouveau code PIN est enregistré.")
        assertTrue(opens(child, "2468"))

        givePin(main, CODE)
        awaitFocus("Modifier")
        press(Remote.OK, Remote.DOWN, Remote.OK)
        awaitPin()
        await("Code PIN de ce profil")
        pin("2468")
        await("Ce n’est pas le bon code.")
        pin(CODE)
        await("Nouveau code PIN de « Léa »")
        pin("1234", 0)
        // Whoever comes back would be given what the PIN opened.
        leaveAndComeBack()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        assertTrue(opens(child, "2468"))
    }

    /** With the PIN of the adult's one, whose wrong tries are its own; nothing else opens with it. */
    @Test
    fun aChildsProfileWhosePinIsForgottenIsLeftForAnAdults() {
        graph = app.start()
        showPortal()
        create("Sans code")
        val (parent, child) = onAChildOf("2468")
        openProfiles("Léa")
        press(Remote.UP, Remote.UP)
        awaitFocus("Parents")
        press(Remote.OK)
        awaitPin()
        forget()
        await("Passez sur un profil d’adulte avec son propre code. De là, vous pourrez donner un nouveau code à celui-ci.")
        compose.onNode(hasText("Passer sur « Sans code »")).assertDoesNotExist()
        press(Remote.UP)
        awaitFocus("Passer sur « Parents »")
        press(Remote.OK)
        awaitPin()
        await("Code PIN de « Parents »")
        // That of the child's does not open it.
        pin(CODE)
        await("Ce n’est pas le bon code.")
        assertEquals(child, graph.profile.value?.id)
        pin("2468")
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == parent }
        awaitNoDialog()
        awaitCursor("Delta")
    }

    /** Whoever comes back would only have to press OK. */
    @Test
    fun thePinOfAnAdultsTypedToLeaveAChildsGoesWithTheApp() {
        graph = app.start()
        showPortal()
        val (_, child) = onAChildOf("2468")
        openProfiles("Léa")
        press(Remote.UP, Remote.OK)
        awaitPin()
        forget()
        press(Remote.UP, Remote.OK)
        await("Code PIN de « Parents »")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement("2468")
        leaveAndComeBack()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        compose.onNode(hasText("Code PIN oublié")).assertDoesNotExist()
        assertEquals(child, graph.profile.value?.id)
    }

    @Test
    fun tooManyWrongPinsOfTheAdultsMakeItAloneWait() {
        graph = app.start()
        showPortal()
        val (parent, child) = onAChildOf("2468")
        openProfiles("Léa")
        press(Remote.UP, Remote.OK)
        awaitPin()
        forget()
        press(Remote.UP, Remote.OK)
        await("Code PIN de « Parents »")
        repeat(5) {
            compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PIN_FIELD_TAG)).fetchSemanticsNodes().single().config[SemanticsProperties.EditableText].text.isEmpty() }
            pin("0000")
            compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Ce n’est pas le bon code.") or hasText("Trop d’erreurs", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        }
        await("Trop d’erreurs. Nouvel essai dans 1 min.")
        // The right one is not looked at meanwhile.
        pin("2468")
        assertEquals(child, graph.profile.value?.id)
        assertEquals(listOf(true, false), runBlocking { listOf(parent, child).map { graph.pin(it).waitLeft() > Duration.ZERO } })
    }

    /** An adult's without a PIN is no way out: the child would take it alone. */
    @Test
    fun withoutAnAdultsPinOnlyTheDataIsLeftToErase() {
        graph = app.start()
        showPortal()
        onAChildOf(null)
        openProfiles("Léa")
        press(Remote.UP, Remote.OK)
        awaitPin()
        forget()
        compose.onNode(hasText("effacer les données de l’app", substring = true)).assertExists()
        compose.onNode(hasText("Passer sur", substring = true)).assertDoesNotExist()
        press(Remote.OK)
        awaitPin()
    }

    /** The words themselves are those of `WordsForPinTest`: the native library that looks at them is not on the JVM. */
    private fun startWithAVault(words: (setPin: suspend (Pin, WordsPass) -> Boolean) -> PinWords) = app.start(
        offersVault = true,
        vaultOf = { real ->
            object : VaultAccess by real {
                override val pinWords: suspend (String, suspend (Pin, WordsPass) -> Boolean) -> PinWords = { _, setPin -> words(setPin) }
            }
        },
    )

    /** From a child's profile too, who gets nothing without them. */
    @Test
    fun withAVaultItsWordsAreAskedForInsteadAndGoWithTheApp() {
        graph = startWithAVault { setPin ->
            PinWords.Asked({ onRight, onClose -> ForgottenPinWordsDialog({ WordsForPinAttempt.Wrong(Duration.ZERO) }, { Duration.ZERO }, onRight, onClose) }, setPin)
        }
        showPortal()
        val (_, child) = onAChildOf(null)
        openProfiles("Léa")
        press(Remote.UP, Remote.OK)
        awaitPin()
        forget()
        await("Les 24 mots de votre coffre donnent un nouveau code à ce profil, même sans réseau. Ils n’ouvrent rien d’autre.")
        compose.onNode(hasText("effacer les données", substring = true)).assertDoesNotExist()
        press(Remote.UP)
        awaitFocus("Utiliser les 24 mots")
        press(Remote.OK)
        await("Tapez le mot 1")
        leaveAndComeBack()
        compose.onNode(hasText("Tapez le mot 1")).assertDoesNotExist()
        assertEquals(child, graph.profile.value?.id)
        assertTrue(opens(child, CODE))
    }

    @Test
    fun aVaultThatIsNotAllHereSaysSoAndErasesNothing() {
        graph = startWithAVault { PinWords.InPart }
        showPortal()
        onAChildOf(null)
        openProfiles("Léa")
        press(Remote.UP, Remote.OK)
        awaitPin()
        forget()
        compose.onNode(hasText("pas encore tout reçu de votre coffre", substring = true)).assertExists()
        compose.onNode(hasText("effacer les données", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("Utiliser les 24 mots")).assertDoesNotExist()
    }

    /** Where no list is there to open the profiles from. */
    @Test
    fun theLockedSourcesAreLeftForAnAdultsProfileToo() {
        graph = app.start()
        showPortal()
        val (parent, _) = onAChildOf("2468")
        compose.runOnIdle { graph.sourceFlow.edit() }
        awaitPin()
        forget()
        press(Remote.UP, Remote.OK)
        await("Code PIN de « Parents »")
        pin("2468")
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == parent }
        awaitNoDialog()
        // The form was there before the child's profile: the one of an adult opens on it.
        await("Ajouter une source")
        assertTrue(graph.sourceFlow.state.value is SourceState.Editing)
    }

    @Test
    fun anAgeLimitMakesThePinItNeedsFirst() {
        graph = app.start()
        showPortal()
        val second = create("Zoé")
        openProfiles("Profil principal")
        press(Remote.DOWN)
        awaitFocus("Zoé")
        edit("Limite d’âge : Aucune")
        await("Un programme classé au-dessus de la limite demande le code PIN du profil. Sur une chaîne ordinaire, un programme sans classification passe.")
        awaitFocus("Aucune")
        press(Remote.DOWN, Remote.DOWN, Remote.DOWN)
        awaitFocus("12 ans")
        press(Remote.OK)
        await("Nouveau code PIN de « Zoé »")
        pin("2468", 0)
        pin("2468", 1)
        await("Limite d’âge : 12 ans")
        assertEquals(12 to true, profile(second).run { ratingCap to hasPin })

        // The PIN stays as long as the limit does.
        awaitFocus("Modifier")
        press(Remote.OK)
        await("Pour retirer le code PIN, retirez d’abord la limite d’âge.")
        compose.onNode(hasText("Retirer le code PIN")).assertDoesNotExist()
        press(Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitFocus("12 ans")
        press(Remote.UP, Remote.UP, Remote.UP, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { profile(second).ratingCap == null }
    }

    @Test
    fun theLimitOfTheProfileInUseIsChangedWithItsPin() {
        graph = app.start()
        showPortal()
        val main = inUse()
        val pass = givePin(main, CODE)
        runBlocking { assertTrue(graph.capRating(main, 12, pass).await()) }
        awaitCursor("Delta")
        openProfiles("Profil principal")
        edit("Limite d’âge : 12 ans")
        awaitPin()
        pin(CODE)
        awaitFocus("12 ans")
        press(Remote.DOWN, Remote.DOWN)
        awaitFocus("16 ans")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.ratingCap == 16 }
        awaitNoDialog()
        awaitCursor("Delta")
    }

    /** Only advised: the child's profile is there whatever the answer. */
    @Test
    fun aNewChildsProfileIsFollowedByTheAdviceOfAPinForTheAdults() {
        graph = app.start()
        showPortal()
        val (main, second) = inUse() to create("Zoé")
        openProfiles("Profil principal")
        downTo("Ajouter un profil enfant")
        press(Remote.OK)
        type("Léa")
        pin(CODE, 0)
        pin(CODE, 1)
        await("Donner aussi un code à « Zoé » ?")
        awaitFocus("Créer un code PIN")
        press(Remote.OK)
        pin("2468", 0)
        pin("2468", 1)
        await("Donner aussi un code à « Profil principal » ?")
        press(Remote.RIGHT)
        awaitFocus("Plus tard")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().size == 1 }
        assertEquals(listOf(false, true), listOf(main, second).map { profile(it).hasPin })
        assertTrue(runBlocking { graph.profiles().first() }.any { it.name == "Léa" && it.isChild })
    }

    @Test
    fun aChangeOfProfileThatFailsIsTold() {
        graph = app.start()
        showPortal()
        create("Léa")
        openProfiles("Profil principal")
        press(Remote.DOWN)
        awaitFocus("Léa")
        app.failOnceTheProfileIsStored()
        press(Remote.OK)
        await("Le changement de profil a échoué. Réessayez.")
        app.beforeQuery = {}
        awaitFocus("Fermer")
        press(Remote.OK)
        awaitNoDialog()
        awaitCursor("Delta")
        toTheRail()
        await("Profil principal")
    }

    @Test
    fun aDeletionOfTheProfileInUseThatFailsIsTold() {
        graph = app.start()
        showPortal()
        create("Léa")
        openProfiles("Profil principal")
        edit("Supprimer")
        awaitFocus("Annuler")
        app.beforeQuery = { if (Throwable().stackTrace.any { call -> call.methodName == "deleteProfile" || call.methodName.startsWith("delete\$") }) error("busy") }
        press(Remote.RIGHT, Remote.OK)
        await("Le profil n’a pas pu être supprimé. Réessayez.")
        app.beforeQuery = {}
        press(Remote.OK)
        awaitNoDialog()
        awaitCursor("Delta")
    }

    /** They are more than the screen holds. */
    @Test
    fun theRemoteReachesEachOfManyProfilesAndWhatIsUnderThem() {
        graph = app.start()
        showPortal()
        (1..9).forEach { create("Profil $it") }
        // As they are listed: those made within the same millisecond are in no order of their own.
        val names = runBlocking { graph.profiles().first() }.map { it.name }.filter { it.startsWith("Profil ") && it.last().isDigit() }
        use(names.first())
        openProfiles(names.first())
        names.drop(1).forEach {
            press(Remote.DOWN)
            awaitFocus(it)
            compose.onNode(isFocused() and inFront()).assertIsDisplayed()
        }
        press(Remote.RIGHT)
        compose.onNode(isFocused() and hasContentDescription("Modifier, ${names.last()}")).assertIsDisplayed()
        listOf("Ajouter un profil", "Ajouter un profil enfant", "Afficher les chaînes adultes").forEach {
            press(Remote.DOWN)
            awaitFocus(it)
            compose.onNode(isFocused() and hasText(it)).assertIsDisplayed()
        }
        repeat(9) { press(Remote.UP) }
        compose.onNode(isFocused() and inFront()).assertIsDisplayed()
    }
}
