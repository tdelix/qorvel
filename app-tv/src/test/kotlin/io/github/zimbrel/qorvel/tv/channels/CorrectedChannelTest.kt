package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The name and the logo the user gives a channel, with the remote alone. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
internal class CorrectedChannelTest : OrganizedListTest() {

    private val rename = OrganizeGesture.RenameChannel(channel(11))
    private val changeLogo = OrganizeGesture.ChangeLogo(channel(11))

    private fun correct(name: String? = null, logo: String? = null) {
        corrections[channel(11)] = ChannelCorrections(name, logo, null, null, null, deliveredName = "FR HEXA HD", deliveredLogoUrl = "http://logo.invalid/secret/11.png")
    }

    private fun ask(entry: String) {
        show()
        holdOk()
        choose(entry)
        assertTrue(isAsking())
    }

    private fun isOffered(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun replace(text: String) {
        field.performTextReplacement(text)
        compose.waitForIdle()
    }

    @Test
    fun aChannelIsRenamedFromTheNameItHas() {
        ask("Renommer")
        field.assertIsFocused()
        assertEquals("Hexa", typed())
        assertTrue("it has its original name", !isOffered("Nom d’origine"))
        type(" Un ")
        field.performImeAction()
        compose.waitForIdle()
        assertEquals(listOf(Given(rename, "Hexa Un")), gestures)
        assertTrue(!isAsking())
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun aRenamedChannelTellsItsOriginalNameAndGoesBackToIt() {
        correct(name = "Hexa")
        ask("Renommer")
        compose.onNodeWithText("Nom donné par le fournisseur : FR HEXA HD").assertIsDisplayed()
        pressInDialog(Key.DirectionDown, Key.DirectionRight)
        assertFocused("Nom d’origine")
        pressInDialog(Key.DirectionCenter)
        assertEquals(listOf(Given(rename, null)), gestures)
        assertTrue(!isAsking())
    }

    /** The list shows a name made of the delivered one, without its country prefix nor its quality: the delivered one is told whole. */
    @Test
    fun aChannelShownByAnotherNameTellsTheDeliveredOne() {
        lists = listsOf(samples, favourites = listOf(12), channels = { it + (channel(11) to it.getValue(channel(11)).copy(deliveredName = "|FR| Hexa FHD")) })
        ask("Renommer")
        compose.onNodeWithText("Nom donné par le fournisseur : |FR| Hexa FHD").assertIsDisplayed()
        assertEquals("Hexa", typed())
        assertTrue("it is not renamed", !isOffered("Nom d’origine"))
    }

    @Test
    fun aNameLeftAsItIsWritesNothing() {
        ask("Renommer")
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        assertTrue(!isAsking())
        assertEquals(emptyList<Any>(), gestures)
    }

    /** A refresh may bring another one meanwhile: the former, which nobody typed, is not to stay for good. */
    @Test
    fun aNameTheProviderChangesMeanwhileIsNoneTheUserGave() {
        ask("Renommer")
        lists = listsOf(samples.map { if (it.number == 11) ListedSample(11, "Hexa HD", "FR", null) else it })
        compose.waitForIdle()
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        assertTrue(!isAsking())
        assertEquals(emptyList<Any>(), gestures)
    }

    @Test
    fun aLogoIsTheAddressOfAnImage() {
        ask("Changer le logo")
        assertEquals("the address of the provider may hold credentials", "", typed())
        assertTrue(!isOffered("Logo d’origine"))
        for (wrong in listOf("", "ftp://logos.invalid/hexa.png", "file:///sdcard/hexa.png", "hexa", "https://", "http://logos.invalid/" + "x".repeat(9_000))) {
            replace(wrong)
            assertEquals(wrong, typed())
            pressInDialog(Key.DirectionDown, Key.DirectionCenter)
            compose.onNodeWithText("Cette adresse n’est pas valide. Exemple : https://example.com/logo.png").assertIsDisplayed()
            field.assertIsFocused()
        }
        assertEquals(emptyList<Any>(), gestures)
        replace(" logos.invalid/hexa.png ")
        assertTrue("still refused", !isOffered("Cette adresse n’est pas valide. Exemple : https://example.com/logo.png"))
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        assertEquals(listOf(Given(changeLogo, "http://logos.invalid/hexa.png")), gestures)
        assertTrue(!isAsking())
        assertTold("Logo changé : Hexa", offersUndo = false)
    }

    /** Dots once left, as that of a source: it may hold credentials. */
    @Test
    fun theAddressGivenBeforeIsThereToCorrectAndCanBeDropped() {
        correct(logo = "https://logos.invalid/hexa.png?token=1234")
        ask("Changer le logo")
        assertEquals("https://logos.invalid/hexa.png?token=1234", typed())
        assertEquals(null, field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Password))
        pressInDialog(Key.DirectionDown)
        assertEquals(Unit, field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Password))
        pressInDialog(Key.DirectionRight)
        assertFocused("Logo d’origine")
        pressInDialog(Key.DirectionCenter)
        assertEquals(listOf(Given(changeLogo, null)), gestures)
    }

    @Test
    fun whatIsTypedIsNotPrinted() = assertEquals("Given(ChangeLogo(channel=${channel(11)}))", Given(changeLogo, "https://logos.invalid/?token=1234").toString())
}
