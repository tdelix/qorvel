package io.github.zimbrel.qorvel.tv.sources

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import io.github.zimbrel.qorvel.core.db.Guide
import io.github.zimbrel.qorvel.core.db.GuideLink
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SubscriptionEnd
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.twins_title
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** What is known of the sources and of the guides, and what is asked for with the remote alone. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class SourcesScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private enum class Remote(val key: Key) { UP(Key.DirectionUp), DOWN(Key.DirectionDown), LEFT(Key.DirectionLeft), RIGHT(Key.DirectionRight), OK(Key.DirectionCenter) }

    private val noon = Instant.parse("2027-01-08T12:00:00Z")
    private val panel = KeptSource(sampleSource("panel", "Panneau", SourceType.XTREAM, noon, connections = 2), channels = 1_234, lacksSecrets = false)
    private val portal = KeptSource(sampleSource("portal", "Portail", SourceType.STALKER, noon), channels = 2, lacksSecrets = false)
    private val guide = sampleGuide("guide", noon, announcedBy = "panel")
    private val other = sampleGuide("other", noon)
    private val kept = KeptSources(listOf(panel, portal), listOf(guide, other), listOf(GuideLink("panel", "guide", GuideOrigin.ANNOUNCED)), memoryOnly = false)
    private val forms = mutableListOf<FormRequest>()
    private var closed = 0

    private fun show(manager: FakeSourceManager): FakeSourceManager {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme { SourcesScreen(manager, RenderLevel.STANDARD, onForm = { forms += it }, onClose = { closed++ }) }
        }
        compose.waitForIdle()
        return manager
    }

    private fun show(vararg sources: KeptSource, guides: List<Guide> = emptyList(), memoryOnly: Boolean = false) =
        show(FakeSourceManager(KeptSources(sources.toList(), guides, emptyList(), memoryOnly)))

    private fun inFront(): SemanticsMatcher = if (compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()) isFocused() else isFocused() and hasAnyAncestor(isDialog())

    private fun press(vararg keys: Remote) = keys.forEach { key ->
        compose.onAllNodes(inFront()).onLast().performKeyInput { pressKey(key.key) }
        compose.waitForIdle()
    }

    private fun isOn(text: String) = compose.onAllNodes(inFront() and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun downTo(text: String) {
        repeat(60) { if (!isOn(text)) press(Remote.DOWN) }
        assertTrue(text, isOn(text))
    }

    private fun upTo(text: String) {
        repeat(60) { if (!isOn(text)) press(Remote.UP) }
        assertTrue(text, isOn(text))
    }

    private fun assertShown(vararg texts: String) = texts.forEach { compose.onAllNodes(hasText(it, substring = true)).fetchSemanticsNodes().let { found -> assertTrue(it, found.isNotEmpty()) } }

    private fun assertNone(vararg texts: String) = texts.forEach { compose.onAllNodes(hasText(it, substring = true), useUnmergedTree = true).fetchSemanticsNodes().let { found -> assertTrue(it, found.isEmpty()) } }

    private fun type(text: String) {
        compose.onNode(hasSetTextAction()).performTextInput(text)
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
    }

    /** One more line comes under the others, then goes: the remote stays on its own line, and goes to the first one with the one it was on. */
    @Test
    fun aLineThatComesOrGoesLeavesTheRemoteWhereItIs() {
        val isThere = MutableStateFlow(false)
        val entry = SourcesEntry(Res.string.twins_title, isThere) { from -> Button(from.onClose) { Text("Écran") } }
        val manager = FakeSourceManager(kept)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme { SourcesScreen(manager, RenderLevel.STANDARD, onForm = {}, onClose = { closed++ }, more = entry) }
        }
        compose.waitForIdle()
        downTo("Ajouter une source")
        assertNone("Doublons")
        isThere.value = true
        compose.waitForIdle()
        assertTrue(isOn("Ajouter une source"))
        downTo("Doublons")
        isThere.value = false
        compose.waitForIdle()
        assertTrue(isOn("Panneau"))
        assertEquals(0, closed)
    }

    /** Another device adds one while this screen is looked at. */
    @Test
    fun aSourceThatComesLeavesTheRemoteWhereItIs() {
        val manager = show(FakeSourceManager(KeptSources(listOf(panel), emptyList(), emptyList(), memoryOnly = false)))
        downTo("Ajouter une source")
        manager.kept.value = kept
        compose.waitForIdle()
        assertShown("Portail")
        assertTrue(isOn("Ajouter une source"))
    }

    @Test
    fun aSourceTellsAllThatIsKnownOfItButItsCredentials() {
        show(FakeSourceManager(kept))
        assertTrue(isOn("Panneau"))
        assertShown("Dernière mise à jour", "234 chaînes", "Xtream · panel.example", "2 flux à la fois", "Toutes les 24 heures", "Aucun", "Automatique", "guide.example")
        // The account tells it.
        assertNone("Flux simultanés autorisés", "hidden-path", "8080", "fictive-user", "fictive-pass")
        press(Remote.DOWN)
        assertShown("portal.example", "Flux simultanés autorisés", "2 chaînes")
        assertNone("Format des flux")
        press(Remote.DOWN)
        assertShown("Annoncé par «\u00A0Panneau\u00A0»", "Toutes les 12 heures")
        press(Remote.DOWN)
        assertShown("Ajouté à la main")
        assertNone("fictive-user", "fictive-pass", "xmltv.php")
    }

    /** The end of the subscription is told apart from an account never read, and is told of Xtream sources alone. */
    @Test
    fun anXtreamAccountTellsTheEndOfItsSubscription() {
        fun xtream(id: String, end: SubscriptionEnd) = KeptSource(sampleSource(id, id.uppercase(), SourceType.XTREAM, noon), 1, lacksSecrets = false, subscription = end)
        val ends = Instant.parse("2027-03-01T12:00:00Z")
        show(
            xtream("dated", SubscriptionEnd.Ends(ends)),
            xtream("endless", SubscriptionEnd.Endless),
            xtream("expired", SubscriptionEnd.Expired(Instant.parse("2026-11-02T12:00:00Z"))),
            xtream("refused", SubscriptionEnd.Expired(null)),
            xtream("unread", SubscriptionEnd.Unread),
            KeptSource(sampleSource("list", "Liste", SourceType.M3U, noon), 1, lacksSecrets = false),
            KeptSource(sampleSource("portal", "Portail", SourceType.STALKER, noon), 1, lacksSecrets = false),
        )
        val told = arrayOf("Fin de l’abonnement", "Sans date de fin", "Abonnement expiré", "inconnue")
        assertShown("Fin de l’abonnement : 1 mars 2027")
        assertNone("Sans date de fin", "Abonnement expiré")
        press(Remote.DOWN)
        assertShown("Sans date de fin")
        assertNone("Fin de l’abonnement", "Abonnement expiré")
        press(Remote.DOWN)
        assertShown("Abonnement expiré le 2 nov. 2026")
        assertNone("Fin de l’abonnement", "Sans date de fin")
        press(Remote.DOWN)
        assertShown("Abonnement expiré")
        assertNone("expiré le")
        repeat(3) {
            press(Remote.DOWN)
            assertNone(*told)
        }
    }

    @Test
    fun whatWentWrongShowsWithEach() {
        val failing = KeptSource(sampleSource("a", "Une", SourceType.M3U, noon, failure = RefreshFailure.REFUSED), 3, lacksSecrets = false)
        val shrunk = KeptSource(sampleSource("b", "Deux", SourceType.M3U, noon, shrunkTo = 40), 120, lacksSecrets = false)
        val locked = KeptSource(sampleSource("c", "Trois", SourceType.XTREAM), 0, lacksSecrets = true)
        val lost = sampleGuide("lost", announcedBy = "a", isReadable = false)
        show(failing, shrunk, locked, guides = listOf(lost, sampleGuide("cut", noon, failure = RefreshFailure.TRUNCATED)), memoryOnly = true)
        assertShown("Mise à jour en échec", "Le serveur refuse l’accès. Vérifiez l’abonnement.", "Cet appareil")
        press(Remote.DOWN)
        assertShown("Liste reçue incomplète", "n’avait que 40 chaînes", "120 chaînes")
        press(Remote.DOWN)
        assertShown("Mise à jour à venir")
        press(Remote.RIGHT)
        assertTrue(isOn("Identifiants à ressaisir"))
        press(Remote.OK)
        assertEquals(listOf<FormRequest>(FormRequest.Renew("c")), forms)
        press(Remote.LEFT, Remote.DOWN, Remote.RIGHT)
        assertTrue(isOn("Adresse à ressaisir"))
        assertShown("Mettez d’abord à jour la source qui l’annonce")
        assertNone("Mettre à jour maintenant")
        press(Remote.LEFT, Remote.DOWN)
        assertShown("Le guide reçu est incomplet.")
    }

    private fun colorOf(text: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        val shown = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().first()
        compose.runOnIdle { shown.config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
        return layouts.single().layoutInput.style.color
    }

    /** In the light red of the form, but under the remote, where it could not be read. */
    @Test
    fun whatIsWrongIsInRedAtTheLeft() {
        val failing = KeptSource(sampleSource("a", "Une", SourceType.M3U, noon, failure = RefreshFailure.REFUSED), 3, lacksSecrets = false)
        val locked = KeptSource(sampleSource("b", "Deux", SourceType.XTREAM), 0, lacksSecrets = true)
        val lost = sampleGuide("lost", announcedBy = "a", isReadable = false)
        show(failing, locked, panel, guides = listOf(lost))
        val red = darkColorScheme().error
        assertNotEquals("under the remote", red, colorOf("Mise à jour en échec"))
        assertEquals(red, colorOf("Identifiants à ressaisir"))
        assertEquals(red, colorOf("Adresse à ressaisir"))
        assertNotEquals(red, colorOf("Xtream"))
        press(Remote.RIGHT)
        assertEquals("on the line chosen", red, colorOf("Mise à jour en échec"))
        press(Remote.LEFT, Remote.DOWN)
        assertEquals(red, colorOf("Mise à jour en échec"))
        assertNotEquals("under the remote", red, colorOf("Identifiants à ressaisir"))
    }

    @Test
    fun eachSettingIsAskedFor() {
        val manager = show(FakeSourceManager(kept))
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        assertEquals(listOf("refresh portal"), manager.asked)
        downTo("Mise à jour, app ouverte")
        press(Remote.OK, Remote.UP, Remote.OK)
        downTo("Flux simultanés autorisés")
        press(Remote.OK, Remote.DOWN, Remote.OK)
        downTo("Décalage des programmes")
        press(Remote.OK, Remote.DOWN, Remote.DOWN, Remote.DOWN)
        assertTrue(isOn("+1:30"))
        press(Remote.OK)
        downTo("Renommer")
        press(Remote.OK)
        type(" bis")
        assertEquals(listOf("portal every 12h", "portal connections 2", "portal offset 90", "portal name Portail bis"), manager.asked.drop(1))
        manager.refreshing.value = setOf("portal")
        compose.waitForIdle()
        assertShown("En cours…")

        press(Remote.LEFT, Remote.UP, Remote.RIGHT)
        downTo("Format des flux")
        press(Remote.OK)
        downTo("HLS")
        press(Remote.OK)
        assertEquals("panel format ${XtreamStreamFormat.HLS}", manager.asked.last())
    }

    @Test
    fun deletingAsksFirstAndSaysWhatGoes() {
        val manager = show(FakeSourceManager(kept))
        press(Remote.RIGHT)
        downTo("Supprimer la source")
        press(Remote.OK)
        assertTrue(isOn("Annuler"))
        assertShown("Supprimer «\u00A0Panneau\u00A0»\u00A0?", "Le guide qu’elle annonce part aussi", "tous les profils")
        press(Remote.OK)
        assertEquals(emptyList<String>(), manager.asked)
        press(Remote.OK, Remote.DOWN, Remote.OK)
        assertEquals(listOf("panel delete"), manager.asked)

        // Gone, with the remote on it: it is on another one.
        manager.kept.value = KeptSources(listOf(portal), listOf(other), emptyList(), memoryOnly = false)
        compose.waitForIdle()
        assertTrue(isOn("Portail"))
        press(Remote.DOWN, Remote.RIGHT)
        downTo("Supprimer le guide")
        press(Remote.OK, Remote.DOWN, Remote.OK)
        assertEquals("other delete", manager.asked.last())
    }

    /** The favourites, the hidden items and the corrections follow the number of the channels. */
    @Test
    fun anotherAccountWarnsThatTheChangesMayPointElsewhere() {
        show(FakeSourceManager(kept))
        press(Remote.RIGHT)
        downTo("Adresse et compte")
        press(Remote.OK)
        assertShown("Changer l’adresse ou le compte de «\u00A0Panneau\u00A0»\u00A0?", "Les favoris, les masquages et les corrections suivent le numéro des chaînes", "Rien n’est effacé.")
        assertTrue(isOn("Annuler"))
        press(Remote.DOWN, Remote.OK)
        assertEquals(listOf<FormRequest>(FormRequest.Add), forms)
        press(Remote.DOWN, Remote.OK)
        assertEquals(FormRequest.Move("panel"), forms.last())
    }

    @Test
    fun guidesAreLinkedUnlinkedAndAddedFromTheSource() {
        val manager = FakeSourceManager(kept)
        manager.offers = listOf(manager.offer("new.example"), manager.offer("moved.example", mayReplace = listOf("other")))
        show(manager)
        press(Remote.RIGHT)
        downTo("Guides liés")
        press(Remote.OK)
        assertTrue(isOn("guide.example") && isOn("Lié"))
        press(Remote.OK, Remote.DOWN, Remote.OK, Remote.DOWN)
        assertTrue(isOn("new.example") && isOn("Annoncé par la source"))
        press(Remote.OK, Remote.DOWN, Remote.OK)
        assertEquals(listOf("guide unlink panel", "other link panel", "accept new.example instead of null"), manager.asked)
        // Not added before it is known whether it is one of those there.
        assertShown("«\u00A0moved.example\u00A0» : est-ce un guide que vous avez déjà ?")
        assertTrue(isOn("other.example"))
        press(Remote.OK)
        assertEquals("accept moved.example instead of other", manager.asked.last())
    }

    @Test
    fun aGuideIsAddedAndItsAddressNeverShownAgain() {
        val manager = show(FakeSourceManager(kept))
        repeat(5) { press(Remote.DOWN) }
        assertTrue(isOn("Ajouter un guide"))
        press(Remote.OK)
        type("ftp://guide")
        assertShown("Cette adresse n’est pas valide")
        type("")
        compose.onNode(hasSetTextAction()).assertExists()
        press(Remote.DOWN)
        val typed = compose.onNode(hasSetTextAction()).fetchSemanticsNode().config
        assertTrue("dots", "ftp" !in typed.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty())
        assertEquals(emptyList<String>(), manager.asked)

        compose.onNode(hasSetTextAction()).performTextReplacement("guide.example/other.xml?token=fictive-token")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
        assertEquals(listOf("add http://guide.example/other.xml?token=fictive-token"), manager.asked)
        assertNone("fictive-token")
    }

    /** In the band of the other screens, and beside it where they start. */
    @Test
    fun theyAreInTheBandAndWhatIsKnownOfThemBeside() {
        show(FakeSourceManager(kept))
        val inBand = compose.onNode(isFocused()).getBoundsInRoot()
        assertEquals(ScreenBand.MARGIN, inBand.left)
        assertEquals(ScreenBand.WIDTH - ScreenBand.MARGIN, inBand.right)
        press(Remote.RIGHT)
        val beside = compose.onNode(isFocused()).getBoundsInRoot()
        assertEquals(ScreenBand.WIDTH + ScreenBand.HELP_GAP, beside.left)
        assertEquals("as high as in the band", inBand.top, beside.top)
    }

    /** A host is one word: its line ends after a hyphen, or with a sign. */
    @Test
    fun noWordOfAHostIsBrokenInTheBand() {
        show(guides = listOf(sampleGuide("programmes-de-television-tres-longs"), sampleGuide("programmesdetelevisiontreslongs")))
        val drawn = compose.onAllNodes(hasText("programmes", substring = true) and hasAnyAncestor(hasClickAction()), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
            mutableListOf<TextLayoutResult>().also { results -> compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) } }.single()
            // Not the shift of the programmes, beside.
        }.filter { it.layoutInput.text.text.startsWith("programmes") }
        val texts = drawn.map { it.layoutInput.text.text }
        assertEquals("$texts", 2, drawn.size)
        val hyphens = drawn.single { "-" in it.layoutInput.text.text }
        val text = hyphens.layoutInput.text.text
        assertTrue("$texts", hyphens.lineCount > 1)
        for (line in 0..<hyphens.lineCount - 1) assertTrue("$line of $text", text.substring(0, hyphens.getLineEnd(line)).endsWith("-\u200B"))
        val one = drawn.single { "-" !in it.layoutInput.text.text }
        assertTrue("$texts", one.layoutInput.text.text.endsWith("\u2026"))
        assertEquals(1, one.lineCount)
        assertEquals(1, compose.onAllNodes(hasContentDescription("programmesdetelevisiontreslongs.example")).fetchSemanticsNodes().size)
    }

    /** A failed download is no update. */
    @Test
    fun aGuideThatNeverArrivedHasNoDate() {
        show(guides = listOf(
            sampleGuide("never", at = null, checked = noon, failure = RefreshFailure.SERVER),
            sampleGuide("once", at = noon, checked = noon + 48.hours, failure = RefreshFailure.SERVER),
            sampleGuide("same", at = noon, checked = noon + 48.hours),
        ))
        assertShown("Mise à jour à venir")
        assertNone("Dernière mise à jour")
        press(Remote.DOWN)
        assertShown("ven. 8 janv.")
        press(Remote.DOWN)
        assertShown("dim. 10 janv.")
    }

    @Test
    fun aChangeThatFailsIsSaid() {
        show(FakeSourceManager(kept, SettingEnd.FAILED))
        press(Remote.RIGHT, Remote.OK)
        assertShown("Rien n’a été enregistré.")
        assertEquals(0, closed)
    }

    @Test
    fun withoutTheirListThereIsOnlyTheWayBack() {
        show(FakeSourceManager(null))
        assertShown("Les sources ne peuvent pas être lues pour l’instant.")
        press(Remote.OK)
        assertEquals(0, closed)
    }
}
