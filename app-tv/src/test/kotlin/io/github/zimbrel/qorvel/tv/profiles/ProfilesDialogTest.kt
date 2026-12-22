package io.github.zimbrel.qorvel.tv.profiles

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import kotlin.time.Duration

/** What is still being looked at when the app is left opens nothing once it is back. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class ProfilesDialogTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val activity: ActivityController<ComponentActivity> = Robolectric.buildActivity(ComponentActivity::class.java)
    private val tried = CompletableDeferred<PinAttempt?>()
    private val created = CompletableDeferred<PinPass?>()
    private var shown = 0

    /** A real one: nothing but a PIN makes it. */
    private val pass by lazy {
        val graph = app.start()
        runBlocking {
            graph.database.await()
            graph.createPin(graph.profile.filterNotNull().first().id, Pin.of("4711")!!).await()!!
        }
    }

    @After
    fun close() {
        activity.pause().stop().destroy()
    }

    private fun show(hasPin: Boolean) {
        pass
        val profile = ViewerProfile("one", "Léa", uiLanguage = null, hasPin = hasPin)
        val source = ProfilesSource(
            flowOf(listOf(profile)), create = { _, _, _ -> CompletableDeferred(true) }, rename = { _, _, _ -> CompletableDeferred(true) },
            delete = { _, _ -> CompletableDeferred(true) }, pin = { PinSource({ tried.await() }, { Duration.ZERO }) }, createPin = { created },
            setPin = { _, _, _ -> CompletableDeferred(true) }, clearPin = { _, _ -> CompletableDeferred(true) }, cap = { _, _, _ -> CompletableDeferred(true) },
        )
        activity.setup().get().setContent {
            QorvelTheme { ProfilesDialog(profile, source, showsAdults = false, onUse = { _, _ -> }, onDelete = {}, onAdults = { shown++ }, onClose = {}) }
        }
        compose.onNode(hasText("Afficher les chaînes adultes")).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun type(field: Int) {
        compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[field].performTextReplacement("4711")
        compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[field].performImeAction()
        compose.waitForIdle()
    }

    /** The answer comes with the app, before anything could be drawn again. */
    private fun leaveAndComeBack(answer: () -> Unit) {
        compose.runOnIdle {
            activity.pause().stop()
            activity.restart().resume()
            answer()
        }
        compose.waitForIdle()
    }

    @Test
    fun aPinFoundRightOnceTheAppIsBackShowsNothing() {
        show(hasPin = true)
        type(0)
        leaveAndComeBack { tried.complete(PinAttempt.Right(pass)) }
        assertEquals(0, shown)
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
    }

    @Test
    fun aPinMadeOnceTheAppIsBackShowsNothing() {
        show(hasPin = false)
        type(0)
        type(1)
        leaveAndComeBack { created.complete(pass) }
        assertEquals(0, shown)
        compose.onNode(hasText("Rien n’a été enregistré. Réessayez.")).assertDoesNotExist()
    }

    @Test
    fun aPinMadeInFrontShowsThem() {
        show(hasPin = false)
        type(0)
        type(1)
        compose.runOnIdle { created.complete(pass) }
        compose.waitForIdle()
        assertEquals(1, shown)
    }
}
