package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** How the devices are linked, read with the keys of the remote alone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class LinkGuideScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote = RemoteRobot(compose)
    private var left = 0

    private fun open(origin: String? = null) = remote.open { LinkGuideScreen(origin, onTop = { left++ }) }

    private fun quoted(name: String) = "« $name »"

    @Test
    fun everyStepSaysItsDeviceAndTheNamesOfTheButtons() {
        open()
        remote.shows("1. Sur l’appareil qui a vos sources")
        remote.shows("Dans $PEOPLE, ouvrez ${quoted("Coffre")} et choisissez ${quoted("Créer un coffre")}. Notez les 24 mots")
        remote.shows("Choisissez ${quoted("Connecter un stockage")}. La personne qui a installé le stockage vous donne son adresse et son code de création, créé à l’installation.")
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.shows("Pour chaque TV ou PC, avec un téléphone du coffre")
        remote.shows("1. Sur la nouvelle TV ou le nouveau PC")
        remote.shows("Choisissez ensuite ${quoted("Rejoindre mon coffre")} : un grand QR code s’affiche.")
        remote.shows("2. Sur un téléphone ou une tablette du coffre")
        remote.shows("Dans ${quoted("Coffre")}, touchez ${quoted("Ajouter un appareil")}, puis ${quoted("Scanner le QR code du nouvel appareil")}, et visez le QR code. De loin, écartez deux doigts pour zoomer.")
        remote.shows("3. Sur les deux appareils")
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.shows("1. Sur le nouvel appareil")
        remote.shows("Dans $PEOPLE, ouvrez ${quoted("Coffre")}. Sur une TV sans source, choisissez plutôt ${quoted("J’ai déjà un coffre")}. Choisissez ensuite ${quoted("Rejoindre mon coffre")}")
        remote.shows("S’il affiche un QR code, choisissez ${quoted("Code court ou 24 mots")}")
        remote.shows("puis choisissez ${quoted("Avec le code court d’un autre appareil")}")
        remote.shows("choisissez ${quoted("Ajouter un appareil")}, puis ${quoted("Avec un code court")}")
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.shows("3. Sur le nouvel appareil")
        remote.shows("choisissez ${quoted("Oui, c’est le même")} sur chaque appareil")
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.shows("Pour le site de QorveL")
        remote.shows("Dans ${quoted("Coffre")}, sur un appareil du coffre, choisissez ${quoted("Ajouter un appareil")}, puis ${quoted("Avec un QR code affiché ici")}")
        remote.shows("choisissez ${quoted("Avec un code court")} sur l’appareil, et ${quoted("Saisir le code court")} sur le site")
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.shows("Sur la TV, si une source ou un profil apparaît deux fois")
        remote.shows("Dans $PEOPLE, ouvrez ${quoted("Sources et guides")}. Si ${quoted("Doublons")} y apparaît, ouvrez-le et choisissez ${quoted("Réunir")}.")
        remote.shows("${quoted("Réunir")} et ${quoted("Garder les deux")} sont tous deux définitifs")
        remote.focusIsOn("Fermer")
        remote.ok()
        assertEquals(1, left)
    }

    @Test
    fun backGoesToThePartBeforeThenLeaves() {
        open()
        remote.ok()
        remote.back()
        remote.shows("D’abord, une seule fois")
        assertEquals(0, left)
        remote.back()
        assertEquals(1, left)
    }

    /** What is done once is done by then, and the address is there to be copied. */
    @Test
    fun aLinkedDeviceStartsWithTheOthers() {
        open("https://coffre.example.org")
        remote.shows("Pour chaque TV ou PC, avec un téléphone du coffre")
        remote.ok()
        remote.shows("Pour tout autre appareil, avec un code court")
        remote.shows("coffre.example.org")
        remote.back()
        remote.back()
        assertEquals(1, left)
    }

    /** Whatever does not hold on the screen comes with the remote. */
    @Test
    fun everythingIsReachedInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        open("https://coffre.example.org")
        remote.focusIsOn("Continuer")
        remote.shows("Continuer")
        remote.press(Key.DirectionUp, 4)
        remote.focusIsOn("1. Sur la nouvelle TV ou le nouveau PC")
        remote.shows("1. Sur la nouvelle TV ou le nouveau PC")
        remote.press(Key.DirectionDown, 4)
        remote.focusIsOn("Continuer")
    }

    private companion object {
        const val PEOPLE = "«\u00a0Réglages\u00a0», «\u00a0Profils et sources\u00a0»"
    }
}
