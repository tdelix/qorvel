package io.github.zimbrel.qorvel.tv.ui.update

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.tv.channels.BRAND_SIGN_TAG
import io.github.zimbrel.qorvel.tv.device.Preparation
import io.github.zimbrel.qorvel.tv.device.PreparationGate
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.update.DownloadRefusal
import io.github.zimbrel.qorvel.tv.update.FakeInstaller
import io.github.zimbrel.qorvel.tv.update.FakePermission
import io.github.zimbrel.qorvel.tv.update.FakeUpdateFiles
import io.github.zimbrel.qorvel.tv.update.InstallOutcome
import io.github.zimbrel.qorvel.tv.update.OFFER
import io.github.zimbrel.qorvel.tv.update.UpdateDownload
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.UpdateState
import io.github.zimbrel.qorvel.tv.update.verified
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/** The dialogs of the in-app update, each step reached by its buttons. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr")
class UpdateDialogsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var checks = 0
    private var now = Duration.ZERO
    private var files = FakeUpdateFiles(verified())
    private val installer = FakeInstaller(InstallOutcome.FAILED)
    private val permission = FakePermission()
    private val flow by lazy {
        UpdateFlow(scope, files, installer, permission, { now }) {
            checks++
            UpdateCheck.Offer(OFFER)
        }
    }
    private var playing by mutableStateOf(false)
    private lateinit var activity: ActivityController<ComponentActivity>

    @After
    fun tearDown() = scope.cancel()

    private fun show(host: @Composable (content: @Composable () -> Unit) -> Unit = { content -> content() }) {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { QorvelTheme { host { UpdateDialogs(flow, playing) } } }
        compose.waitForIdle()
    }

    private fun button(label: String) = compose.onNode(hasClickAction() and (hasText(label) or hasAnyDescendant(hasText(label))))

    // tv-material surfaces react to the remote's OK key and to the click action, not to a touch.
    private fun press(label: String) {
        button(label).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun assertShown(text: String) = compose.onNode(hasText(text)).assertExists()
    private fun assertNotShown(text: String) = compose.onNode(hasText(text)).assertDoesNotExist()

    /** The app's sign, once, before [title] on its line, and never read aloud: the dialog is QorveL's, not the system's. */
    private fun assertSignBefore(title: String) {
        val sign = compose.onAllNodesWithTag(BRAND_SIGN_TAG, useUnmergedTree = true).fetchSemanticsNodes().single()
        assertNull(sign.config.getOrNull(SemanticsProperties.ContentDescription))
        val line = compose.onNode(hasText(title)).fetchSemanticsNode().boundsInRoot
        assertTrue("${sign.boundsInRoot} before $line", sign.boundsInRoot.right <= line.left)
        assertTrue("${sign.boundsInRoot} on the line of $line", sign.boundsInRoot.center.y in line.top..line.bottom)
    }

    @Test
    fun theOfferSaysItsVersionAndSize() {
        show()
        assertShown("Mise à jour disponible")
        assertShown("QorveL 0.2.0 peut être installée (42 Mo).")
        assertSignBefore("Mise à jour disponible")
        button("Installer").assertIsFocused()
        button("Plus tard").assertExists()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theFocusedButtonIsDrawnInTheAccent() {
        show()
        val pixels = button("Installer").captureToImage().toPixelMap()
        // Beside the label, inside the rounded end.
        assertEquals(CadranColors.DefaultAccent, pixels[pixels.width / 2, 4])
    }

    @Test
    fun laterClosesTheOffer() {
        show()
        press("Plus tard")
        assertNotShown("Mise à jour disponible")
        assertEquals(0, files.downloads)
    }

    /** On "Install", the first button: Left is "Later". */
    @Test
    fun leftClosesTheOfferAndInstallsNothing() {
        show()
        button("Installer").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        assertNotShown("Mise à jour disponible")
        assertEquals(0, files.downloads)
    }

    @Test
    fun nothingIsCheckedDuringThePreparationOfTheFirstLaunch() {
        val preparation = Preparation(benchDue = { true }, record = {})
        show { content -> PreparationGate(preparation, measure = { awaitCancellation() }, content) }
        assertEquals(0, checks)
        assertNotShown("Mise à jour disponible")
        preparation.finish()
        compose.waitForIdle()
        assertEquals(1, checks)
        assertShown("Mise à jour disponible")
    }

    @Test
    fun theCheckWaitsForTheFirstFrame() {
        compose.mainClock.autoAdvance = false
        show()
        assertEquals(0, checks)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        assertEquals(1, checks)
    }

    private fun leaveAndComeBack(away: Duration) {
        activity.pause().stop()
        now += away
        compose.waitForIdle()
        activity.restart().start().resume()
        compose.waitForIdle()
    }

    @Test
    fun comingBackToTheFrontChecksAgain() {
        show()
        press("Plus tard")
        leaveAndComeBack(1.hours)
        assertEquals(2, checks)
        assertNotShown("Mise à jour disponible")
        leaveAndComeBack(24.hours)
        assertEquals(3, checks)
        assertShown("Mise à jour disponible")
    }

    @Test
    fun comingBackToAPlaybackShowsNothingOverIt() {
        show()
        press("Plus tard")
        playing = true
        leaveAndComeBack(25.hours)
        assertEquals(2, checks)
        assertNotShown("Mise à jour disponible")
        playing = false
        compose.waitForIdle()
        assertShown("Mise à jour disponible")
    }

    @Test
    fun theOfferWaitsForTheEndOfThePlayback() {
        playing = true
        show()
        assertEquals(1, checks)
        assertNotShown("Mise à jour disponible")
        playing = false
        compose.waitForIdle()
        assertShown("Mise à jour disponible")
    }

    @Test
    fun thePermissionStepOpensTheSettingsThenReadsThePermissionOnReturn() {
        permission.allowed = false
        permission.settings = Intent("settings")
        files.gate = CompletableDeferred()
        show()
        press("Installer")
        assertShown("Autorisation nécessaire")
        assertSignBefore("Autorisation nécessaire")
        press("Ouvrir les paramètres")
        assertEquals("settings", shadowOf(activity.get()).nextStartedActivity.action)

        permission.allowed = true
        activity.pause()
        activity.resume()
        compose.waitForIdle()
        assertShown("Téléchargement de la version 0.2.0…")
    }

    @Test
    fun withoutSettingsScreenOnlyThePathIsSaid() {
        permission.allowed = false
        show()
        press("Installer")
        assertShown(
            "Pour se mettre à jour, QorveL doit être autorisée à installer des applications. Dans les paramètres de l’appareil, " +
                "autorisez QorveL ou les sources inconnues, puis revenez ici.",
        )
        button("Ouvrir les paramètres").assertDoesNotExist()
        button("Plus tard").assertIsFocused()
    }

    @Test
    fun theDownloadCanBeGivenUp() {
        files.gate = CompletableDeferred()
        show()
        press("Installer")
        press("Annuler")
        assertNotShown("Téléchargement de la version 0.2.0…")
        assertEquals(UpdateState.Idle, flow.state.value)
    }

    @Test
    fun theConfirmationOfTheSystemIsStartedOnce() {
        installer.confirmation = Intent("confirm")
        installer.gate = CompletableDeferred()
        show()
        press("Installer")
        assertShown("Installation de la version 0.2.0. Confirmez quand le système le demande.")
        assertEquals("confirm", shadowOf(activity.get()).nextStartedActivity.action)

        activity.pause()
        activity.resume()
        compose.waitForIdle()
        assertNull("started again on return", shadowOf(activity.get()).nextStartedActivity)
    }

    @Test
    fun theConfirmationWaitsForTheAppToBeInFront() {
        installer.confirmation = Intent("confirm")
        files.gate = CompletableDeferred()
        installer.gate = CompletableDeferred()
        show()
        press("Installer")
        activity.pause()
        files.gate?.complete(Unit)
        compose.waitForIdle()
        assertNull("started from the background", shadowOf(activity.get()).nextStartedActivity)

        activity.resume()
        compose.waitForIdle()
        assertEquals("confirm", shadowOf(activity.get()).nextStartedActivity.action)
    }

    @Test
    fun aNetworkFailureOffersToTryAgain() {
        files = FakeUpdateFiles(UpdateDownload.Refused(DownloadRefusal.NETWORK), verified())
        show()
        press("Installer")
        assertShown("Le téléchargement a échoué. Vérifiez la connexion, puis réessayez.")
        press("Réessayer")
        assertEquals(2, files.downloads)
    }

    @Test
    fun aRefusedFileIsNotTriedAgain() {
        files = FakeUpdateFiles(UpdateDownload.Refused(DownloadRefusal.OTHER_CERTIFICATE))
        show()
        press("Installer")
        assertShown("Le fichier téléchargé a été refusé, car il n’a pas pu être vérifié.")
        button("Réessayer").assertDoesNotExist()
        press("Fermer")
        assertNotShown("Mise à jour non installée")
    }

    @Test
    fun aFailedInstallationIsSaid() {
        show()
        press("Installer")
        assertShown("Mise à jour non installée")
        assertSignBefore("Mise à jour non installée")
        assertShown("L’installation a échoué. QorveL proposera de nouveau la mise à jour au prochain démarrage.")
    }
}
