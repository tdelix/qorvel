package io.github.zimbrel.qorvel.tv.ui.language

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.source_load
import io.github.zimbrel.qorvel.tv.ADDRESS_FIELD_TAG
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QorvelApp
import io.github.zimbrel.qorvel.tv.QorvelApplication
import io.github.zimbrel.qorvel.tv.channels.channelRow
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.ui.update.UpdateDialogs
import io.github.zimbrel.qorvel.tv.update.FakeInstaller
import io.github.zimbrel.qorvel.tv.update.FakePermission
import io.github.zimbrel.qorvel.tv.update.FakeUpdateFiles
import io.github.zimbrel.qorvel.tv.update.OFFER
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration
import kotlin.time.Instant

/** The interface changes its language in place: the activity and what the screens hold stay. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LanguageSwitchTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private fun setContent(content: @Composable () -> Unit) =
        Robolectric.buildActivity(ComponentActivity::class.java).setup().also { controller -> controller.get().setContent { content() } }

    private fun show(graph: AppGraph, address: String = "") = setContent {
        val tag by graph.language.tag.collectAsState()
        InterfaceLanguage(tag) { QorvelTheme { QorvelApp(graph, address) } }
    }

    private fun await(matcher: SemanticsMatcher) = compose.waitUntilExactlyOneExists(matcher, TIMEOUT_MS)

    private fun choose(graph: AppGraph, tag: String?) = runBlocking { graph.chooseLanguage(tag).await() }

    // tv-material surfaces react to the remote's OK key and to the click action, not to a touch.
    private fun press(text: String) = press(hasText(text))

    private fun press(matcher: SemanticsMatcher) = compose.onNode(matcher).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun theLanguageChangesWithoutRestartingTheActivityNorLosingWhatIsTyped() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var before: MainActivity
            scenario.onActivity { before = it }
            val graph = ApplicationProvider.getApplicationContext<QorvelApplication>().graph
            await(hasTestTag(ADDRESS_FIELD_TAG))
            compose.onNodeWithText("Adresse de la liste M3U").assertIsDisplayed()
            compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextInput("http://list.invalid")

            choose(graph, "de")

            await(hasText("Adresse der M3U-Liste"))
            compose.onNodeWithText("Laden").assertIsDisplayed()
            compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused().assertTextEquals("http://list.invalid")
            scenario.onActivity { assertSame(before, it) }

            choose(graph, null)

            await(hasText("Adresse de la liste M3U"))
        }
    }

    @Test
    fun theFailureOfALoadIsSaidAgainInTheNewLanguage() {
        val graph = app.start()
        show(graph, app.address("/missing.m3u"))
        await(hasText("Chargement impossible : le serveur a répondu 404."))

        choose(graph, "de")

        await(hasText("Laden nicht möglich: Der Server hat mit 404 geantwortet."))
    }

    @Test
    fun theFailureOfAChannelIsSaidAgainInTheNewLanguage() {
        app.servePortal()
        app.answer("/portal.php#create_link", """{"js":false}""")
        val graph = app.start()
        runBlocking {
            val resolved = SourceEntry.Stalker(app.address("/portal.php"), MAC, "").resolve()
            graph.sources.await().add("Portal", resolved.addresses.single(), resolved.secrets)
        }
        show(graph)
        await(channelRow("Delta"))
        press(channelRow("Delta"))
        await(hasText("Le serveur ne répond pas comme prévu. Vérifiez l’adresse et le type de la source."))

        choose(graph, "de")

        await(hasText("Der Server antwortet nicht wie erwartet. Prüfen Sie die Adresse und die Art der Quelle."))
    }

    @Test
    fun theNumberOfChannelsIsWrittenAsTheLanguageDoes() {
        // Names the channel database does not know: it would group many of them by the country of a real channel.
        app.serveList(names = Array(1_234) { "Fictive $it" })
        val graph = app.start()
        show(graph, app.address("/list.m3u"))
        await(hasText("1 234 chaînes"))

        choose(graph, "de")

        await(hasText("1.234 Sender"))
    }

    @Test
    fun anOpenDialogFollowsWithTheSizeItShows() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val flow = UpdateFlow(scope, FakeUpdateFiles(), FakeInstaller(), FakePermission(), { Duration.ZERO }) {
            UpdateCheck.Offer(OFFER.copy(size = 1_234_000_000))
        }
        var tag by mutableStateOf<String?>(null)
        setContent { InterfaceLanguage(tag) { QorvelTheme { UpdateDialogs(flow, playing = false) } } }
        await(hasText("1 234", substring = true))

        tag = "de"

        await(hasText("1.234 MB", substring = true))
        compose.onNodeWithText("Installieren", useUnmergedTree = true).assertExists()
        scope.cancel()
    }

    @Test
    @Config(qualifiers = "ar-ldrtl")
    fun theReadingDirectionIsTheLanguagesNotTheSystems() {
        var direction: LayoutDirection? = null
        var tag by mutableStateOf<String?>(null)
        setContent {
            InterfaceLanguage(tag) {
                direction = LocalLayoutDirection.current
                Text(stringResource(Res.string.source_load))
            }
        }
        // No Arabic texts: English ones, read from left to right.
        compose.onNodeWithText("Load").assertExists()
        assertEquals(LayoutDirection.Ltr, direction)

        tag = "fr"
        compose.waitForIdle()

        compose.onNodeWithText("Charger").assertExists()
        assertEquals(LayoutDirection.Ltr, direction)
    }

    @Test
    @Config(qualifiers = "it")
    fun onASystemNotTranslatedTheFormatsAreThoseOfTheEnglishTexts() {
        setContent {
            InterfaceLanguage(null) {
                Text(stringResource(Res.string.source_load))
                Text(LocalFormats.current.number(12_345))
            }
        }

        compose.onNodeWithText("Load").assertExists()
        // Italian writes 12.345.
        compose.onNodeWithText("12,345").assertExists()
    }

    private fun setClock(hours: String?) =
        Settings.System.putString(ApplicationProvider.getApplicationContext<Context>().contentResolver, Settings.System.TIME_12_24, hours)

    private fun timeIn(hours: Int) = SemanticsMatcher("a time on $hours hours") { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("").orEmpty()
        if (hours == 24) Regex("\\d\\d:05").matches(text) else Regex("\\d{1,2}:05.(AM|PM)").matches(text)
    }

    /** The language says how a time is written, the clock of Android whether it counts 12 or 24 hours. */
    @Test
    fun theClockOfAndroidChangedInItsSettingsShowsOnTheWayBack() {
        setClock("12")
        var tag by mutableStateOf<String?>("fr")
        val controller = setContent { InterfaceLanguage(tag) { Text(LocalFormats.current.time(Instant.parse("2026-12-03T19:05:00Z"))) } }
        compose.onNode(timeIn(12)).assertExists()

        controller.pause()
        setClock("24")
        controller.resume()
        compose.waitForIdle()

        compose.onNode(timeIn(24)).assertExists()
        tag = "en"
        compose.waitForIdle()
        compose.onNode(timeIn(24)).assertExists()
    }

    /** Nothing chosen in the settings: Android then goes by the language of the device, not by the one of the interface. */
    @Test
    @Config(qualifiers = "en-rUS")
    fun withoutAChoiceTheClockIsTheOneOfTheDevicesLanguage() {
        setClock(null)
        setContent { InterfaceLanguage("fr") { Text(LocalFormats.current.time(Instant.parse("2026-12-03T19:05:00Z"))) } }

        compose.onNode(timeIn(12)).assertExists()
    }

    @Test
    fun aTextReadOutsideComposeFollows() {
        var tag by mutableStateOf<String?>("de")
        setContent { InterfaceLanguage(tag) { Text(stringResource(Res.string.source_load)) } }
        compose.waitForIdle()
        assertEquals("Laden", runBlocking { getString(Res.string.source_load) })

        tag = null
        compose.waitForIdle()
        assertEquals("Charger", runBlocking { getString(Res.string.source_load) })
    }

    @Test
    fun aKeyboardPluggedInKeepsTheChosenLanguage() {
        val controller = setContent { InterfaceLanguage("de") { Text(stringResource(Res.string.source_load)) } }
        compose.onNodeWithText("Laden").assertExists()

        // Android sets the language of the process to the system's again, then tells the activity.
        val resources = controller.get().resources
        val plugged = Configuration(resources.configuration).apply {
            keyboard = Configuration.KEYBOARD_QWERTY
            hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO
        }
        compose.runOnIdle {
            android.os.LocaleList.setDefault(plugged.locales)
            @Suppress("DEPRECATION")
            resources.updateConfiguration(plugged, resources.displayMetrics)
            controller.get().window.decorView.dispatchConfigurationChanged(plugged)
        }
        compose.waitForIdle()

        compose.onNodeWithText("Laden").assertExists()
        assertEquals("Laden", runBlocking { getString(Res.string.source_load) })
    }
}
