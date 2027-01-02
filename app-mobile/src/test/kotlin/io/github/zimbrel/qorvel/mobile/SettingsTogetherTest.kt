package io.github.zimbrel.qorvel.mobile

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.crash.crashReportsOf
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import io.github.zimbrel.qorvel.ui.settings.Setting
import io.github.zimbrel.qorvel.ui.settings.SettingsSection
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** What the settings hold, and what it does to the app while a channel plays. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class SettingsTogetherTest : OpenedAppTest() {
    /** It keeps the folders of the app for the life of the process, which these tests share, each with folders of its own. */
    @Before
    fun forgetTheFoldersOfTheTestBefore() = ReflectionHelpers.getStaticField<MutableMap<*, *>>(FileProvider::class.java, "sCache").clear()

    private val profile get() = graph.data.viewers.current.value!!.profile

    private fun press(text: String) {
        waitFor("$text to press") { compose.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(text) and hasClickAction()).onLast().performClick()
        compose.waitForIdle()
    }

    private fun shown() = words().filter { it in ENTRIES }

    @Test
    fun theyAreInTheirOrderAndBackGoesUpOneStepAtATime() {
        watch()
        goTo("Settings")
        assertEquals(ENTRIES, shown())
        press("Appearance")
        press("Colours")
        waitFor("the colours") { "Background" in words() }
        back()
        assertTrue("${words()}", "Colours" in words() && "Background" !in words())
        back()
        assertEquals(ENTRIES, shown())
        back()
        compose.onNode(hasText("TV") and isSelected()).assertExists()
    }

    /** The same names, in the same order, as on the TV; those of a remote and of a TV are not there, nor the test versions in an app that does not update itself. A second profile brings the question of who watches. */
    @Test
    fun aPhoneHasItsSettingsWhereTheTvHasThem() {
        runBlocking { assertTrue(graph.data.viewers.source.create("Tim", null, null).await().isMade) }
        watch()
        goTo("Settings")
        waitFor("what each holds") { HOLDS.all { it in words() } }
        // This app does not update itself: it has the version alone.
        val names = Setting.entries.associateWith { runBlocking { getString(it.title) } } + (Setting.UPDATE to "Version")
        val shown = SettingsSection.entries.filter { it != SettingsSection.BUTTONS }.associateWith { section ->
            press(runBlocking { getString(section.title) })
            waitFor("whom they hold for: ${words()}") { "For the whole device" in words() || "For the profile “Main profile”" in words() }
            val said = words()
            back()
            val listed = said.mapNotNull { word -> names.entries.firstOrNull { it.value == word }?.key }
            assertEquals("each once", listed.distinct(), listed)
            assertEquals("whom each holds for", listed.map { it.scope }.distinct().size, SCOPES.count { it in said })
            listed
        }
        shown.forEach { (section, listed) -> assertEquals("in the order of all the devices", section.settings.filter { it in listed }, listed) }
        assertEquals(
            Setting.entries.toSet() - setOf(
                Setting.SAME_CHANNELS, Setting.RANKING, Setting.MARGIN, Setting.GESTURE_HELP, Setting.BUTTONS, Setting.DOUBLE_PRESS,
                Setting.EXPORT_BUTTONS, Setting.IMPORT_BUTTONS, Setting.RESET_BUTTONS, Setting.TEST_VERSIONS, Setting.FILM_OPENING, Setting.DAMAGED_COPY,
                Setting.OWN_SETTINGS,
            ) - (if (IS_VAULT_OFFERED) emptySet() else setOf(Setting.VAULT)),
            shown.values.flatten().toSet(),
        )
    }

    /** On the smallest phone the app is drawn for, 360 dp by 640 with the 72 of the bars of the system, over the channel that plays, in the real font. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-rGB-w360dp-h568dp")
    fun aSectionFitsOnASmallPhoneInEveryLanguage() {
        watch()
        val scrolling = mutableListOf<String>()
        fun look(where: String) {
            compose.waitForIdle()
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).fetchSemanticsNodes().forEach {
                val past = it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
                if (past > 0f) scrolling += "$where by ${(past / activity.resources.displayMetrics.density).toInt()} dp"
            }
        }
        listOf("en", "fr", "es", "de", "nl").forEach { language ->
            runBlocking { assertTrue(graph.data.chooseLanguage(language).await()) }
            waitFor("in $language") { compose.onAllNodes(hasText(SETTINGS.getValue(language)) and isSelectable()).fetchSemanticsNodes().isNotEmpty() }
            goTo(SETTINGS.getValue(language))
            waitFor("the sections") { compose.onAllNodes(hasText(PLAYBACK.getValue(language)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            look("$language, the sections")
            repeat(SettingsSection.entries.size) { at ->
                val section = SettingsSection.entries[at]
                // The channel that plays has two texts as well, after them.
                compose.onAllNodes(hasClickAction() and SemanticsMatcher("a section") { it.config.getOrNull(SemanticsProperties.Text)?.size == 2 })[at].performClick()
                look("$language, ${section.name}")
                back()
            }
        }
        assertEquals(emptyList<String>(), scrolling)
    }

    /** A tablet: the menu stays, a page is always there, and only what is under a page has a way back. */
    @Test
    @Config(qualifiers = "en-rGB-w1280dp-h800dp")
    fun theyAreBesideTheirPageOnAWideWindow() {
        watch()
        goTo("Settings")
        waitFor("the first page") { "Audio language" in words() }
        assertFalse("${words()}", "Back" in words())
        press("Organise")
        waitFor("the page") { "Channels without a guide" in words() }
        assertFalse("Back" in words())
        assertEquals(ENTRIES, shown().distinct())
        press("Hidden items")
        waitFor("what is hidden") { "Nothing is hidden." in words() }
        assertTrue("Back" in words())
        back()
        assertTrue("${words()}", "Channels without a guide" in words())
        back()
        compose.onNode(hasText("TV") and isSelected()).assertExists()
    }

    @Test
    fun aColourIsThereAtOnceAndNothingIsPlayedAgain() {
        watch()
        val screen = activity
        goTo("Settings")
        press("Appearance")
        press("Colours")
        compose.onNode(hasContentDescription("Accent colour 4 of 11") and isSelectable()).performClick()
        press("Ink")
        waitFor("both are kept") { profile.background == CadranBackground.INK.code && profile.accent != null }
        compose.waitForIdle()
        compose.onNode(hasText("Ink") and isSelected()).assertExists()
        compose.onNode(hasContentDescription("Accent colour 4 of 11") and isSelected()).assertExists()
        goTo("TV")
        assertEquals(1, engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertSame(screen, activity)
        goTo("Settings")
        press("Appearance")
        press("Colours")
        press("Back to the original colours")
        waitFor("the original ones") { profile.background == null && profile.accent == null }
    }

    /** The texts, the formats and the lists follow, on the screen as it is; so does the turn of the phone, which gives the process its language back. */
    @Test
    fun aLanguageIsThereAtOnceAndNothingIsPlayedAgain() {
        watch()
        val screen = activity
        val asked = server.requestCount
        goTo("Settings")
        press("Appearance")
        press("Colours")
        runBlocking { assertTrue(graph.data.chooseLanguage("fr").await()) }
        waitFor("in French, on the page it was") { "Couleurs" in words() && "Revenir" !in words() && "Colours" !in words() }
        // The device has the process back in its own language with each new configuration.
        RuntimeEnvironment.setQualifiers("en-rGB-w740dp-h360dp-land")
        Locale.setDefault(Locale.UK)
        controller.configurationChange()
        waitFor("still in French") { "Couleurs" in words() }
        goTo("Réglages")
        compose.onNode(hasText("Guide") and isSelectable()).performClick()
        waitFor("the guide too") { words().any { it.startsWith("Groupe, ") } && "Maintenant" in words() }
        assertEquals(1, engine.preparations)
        assertSame(screen, activity)
        assertEquals("no provider hears of it", asked, server.requestCount)

        runBlocking { assertTrue(graph.data.chooseLanguage(null).await()) }
        waitFor("that of the device again") { "Settings" in words() && "Now" in words() }
        assertEquals(1, engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    /** From its line, as the viewer finds it: each language by its own name, then that of the device. */
    @Test
    fun theLanguageIsChosenAmongThoseTheAppIsTranslatedIn() {
        watch()
        val asked = server.requestCount
        goTo("Settings")
        press("Appearance")
        waitFor("what the device gives") { "Same as the device (English)" in words() }
        press("App language")
        waitFor("the languages") { listOf("Same as the device", "Deutsch", "English", "Español", "Français", "Nederlands").all { it in words() } }
        press("Français")
        waitFor("in French") { "Langue de l’app" in words() && profile.uiLanguage == "fr" }
        compose.onNode(hasText("Français") and isSelected()).assertExists()
        assertEquals(1, engine.preparations)
        assertEquals("no provider hears of it", asked, server.requestCount)
        press("Comme l’appareil")
        waitFor("that of the device again") { "App language" in words() && profile.uiLanguage == null }
        compose.onNode(hasText("Same as the device") and isSelected()).assertExists()
        back()
        waitFor("what the device gives again") { "Same as the device (English)" in words() }
    }

    /** The texts and the dates alike, as on the TV: Portuguese has none here. */
    @Test
    @Config(qualifiers = "pt-rBR-w360dp-h1200dp")
    fun aDeviceInALanguageWithoutTextsHasAllOfItInEnglish() {
        watch()
        waitFor("in English") { "Settings" in words() }
        assertEquals("the dates too", "en", Locale.getDefault().language)
        goTo("Settings")
        press("Appearance")
        waitFor("it is said") { "Same as the device (English)" in words() }
    }

    @Test
    fun theHelpSaysWhatAFingerDoesOnAPhone() {
        watch()
        goTo("Settings")
        press("Buttons and gestures")
        waitFor("the gestures") { GESTURES.all { it in words() } }
        back()
        assertEquals(ENTRIES, shown())
    }

    /** Neither the turn nor the drawer: a tablet has them not. */
    @Test
    @Config(qualifiers = "en-rGB-w1280dp-h800dp")
    fun theHelpOfATabletLeavesOutWhatOnlyAPhoneDoes() {
        watch()
        goTo("Settings")
        press("Buttons and gestures")
        waitFor("the gestures") { (GESTURES - PHONE_GESTURES).all { it in words() } }
        assertEquals(emptyList<String>(), PHONE_GESTURES.filter { it in words() })
    }

    @Test
    fun theNumbersShowInTheListTheGuideAndTheSearch() {
        watch()
        waitFor("the list") { words().any { "Channel 2" in it } }
        assertFalse("${words()}", words().any { "2 · " in it })
        goTo("Settings")
        press("List and guide")
        waitFor("it is read") { "Hidden" in words() }
        press("Channel numbers")
        waitFor("turned on") { "Shown" in words() }
        val numbered: (String) -> Boolean = { it.replace(Regex("[⁨⁩]"), "") == "2 · Channel 2" }
        goTo("TV")
        waitFor("in the list") { words().any(numbered) }
        openGuide()
        waitFor("in the guide") { words().any(numbered) }
        goTo("Search")
        waitFor("the field") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("Channel 2")
        waitFor("in the search") { passes(); words().any(numbered) }
    }

    @Test
    fun theRecentChannelsAreForgottenOnceTheViewerAgrees() {
        watch()
        watchesForAWhile()
        waitFor("it is one of them") { runBlocking { graph.data.lastWatched() }.isNotEmpty() }
        goTo("Settings")
        press("Organise")
        press("Clear recent channels")
        assertTrue(isAsked("Clear the channels this profile watched?"))
        press("Cancel")
        moment()
        assertTrue(runBlocking { graph.data.lastWatched() }.isNotEmpty())
        press("Clear recent channels")
        press("Clear")
        waitFor("it is said") { "The recent channels are cleared." in words() }
        assertTrue(runBlocking { graph.data.lastWatched() }.isEmpty())
    }

    @Test
    @Suppress("DEPRECATION")
    fun theListIsHandedOverToTheAppTheViewerChooses() {
        runBlocking {
            val viewers = graph.data.viewers
            assertTrue(viewers.source.create("Tim", Pin.of("1379"), null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await())
        }
        watch()
        goTo("Settings")
        press("Application")
        press("Export the channels")
        waitFor("the PIN is asked for") { isAsked("The PIN of this profile") }
        assertEquals(null, shadowOf(application).nextStartedActivity)
        typePin("1379")
        var started: Intent? = null
        waitFor("the choice of the system") { shadowOf(application).nextStartedActivity?.let { started = it }; started != null }
        assertEquals(Intent.ACTION_CHOOSER, started!!.action)
        val sent = started!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, sent.action)
        assertTrue(sent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val address = sent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("content" to "${application.packageName}.shared", address.scheme to address.authority)
        assertNotNull(sent.clipData)
        val written = application.cacheDir.resolve("shared/qorvel-channels.csv").readText()
        assertTrue(written, "Channel 2" in written)
        assertFalse(written, "http" in written || "stream.invalid" in written || server.hostName in written)
    }

    /** Nothing leaves before they are asked for, nor is there anything to hand over before a crash. */
    @Test
    @Suppress("DEPRECATION")
    fun theReportsOfTheCrashesAreHandedOverToTheAppTheViewerChooses() {
        watch()
        goTo("Settings")
        press("Application")
        press("Crash reports")
        waitFor("there is none") { "No crash was recorded." in words() }
        assertEquals(null, shadowOf(application).nextStartedActivity)
        crashReportsOf(application).keep("crash report of a test", 1)
        press("Crash reports")
        var started: Intent? = null
        waitFor("the choice of the system") { shadowOf(application).nextStartedActivity?.let { started = it }; started != null }
        assertEquals(Intent.ACTION_CHOOSER, started!!.action)
        val sent = started!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND to "text/plain", sent.action to sent.type)
        assertTrue(sent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!.path.orEmpty().endsWith("qorvel-crash.txt"))
        assertEquals("crash report of a test", application.cacheDir.resolve("shared/qorvel-crash.txt").readText())
    }

    @Test
    fun fromAChildsProfileTheReportsAskForThePinFirst() {
        crashReportsOf(application).keep("crash report of a test", 1)
        runBlocking {
            val viewers = graph.data.viewers
            assertTrue(viewers.source.create("Tim", Pin.of("1379"), null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await())
        }
        watch()
        goTo("Settings")
        press("Application")
        press("Crash reports")
        waitFor("the PIN is asked for") { isAsked("The PIN of this profile") }
        assertEquals(null, shadowOf(application).nextStartedActivity)
        assertFalse(application.cacheDir.resolve("shared/qorvel-crash.txt").exists())
        typePin("1379")
        waitFor("the choice of the system") { shadowOf(application).nextStartedActivity != null }
    }

    private companion object {
        val HOLDS = listOf(
            "Subtitles, sound, small window", "Hidden items, channels without a guide", "Numbers, qualities, names", "Colours, language, interface", "Help", "Profiles, sources, who is watching",
            "Version, exports",
        )
        val SCOPES = listOf("For the whole device", "For the profile “Main profile”")
        val SETTINGS = mapOf("en" to "Settings", "fr" to "Réglages", "es" to "Ajustes", "de" to "Einstellungen", "nl" to "Instellingen")
        val PLAYBACK = mapOf("en" to "Playback", "fr" to "Lecture", "es" to "Reproducción", "de" to "Wiedergabe", "nl" to "Afspelen")
        val ENTRIES = listOf("Playback", "Organise", "List and guide", "Appearance", "Buttons and gestures", "Profiles and sources", "Application")
        val PHONE_GESTURES = listOf("Turn the phone", "Swipe left or up, phone turned")
        val GESTURES = listOf("Touch the picture") + PHONE_GESTURES + listOf("Long press on a channel or a group", "Touch a channel in the guide")
    }
}

/** The same before any source. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class SettingsWithoutSourceTogetherTest : OpenedAppTest() {
    override fun prepare() = Unit

    @Test
    fun theyAreThereBeforeAnySourceAndOfferToAddOne() {
        open()
        waitFor("the first opening") { "Welcome to QorveL" in words() }
        goTo("Settings")
        waitFor("what they hold") { "Appearance" in words() && "Add a source" in words() }
        compose.onNode(hasText("Appearance") and hasClickAction()).performClick()
        waitFor("a page of theirs") { "Colours" in words() }
        back()
        compose.onNode(hasText("Profiles and sources") and hasClickAction()).performClick()
        waitFor("where the sources are") { "Sources and guides" in words() }
        compose.onNode(hasText("Sources and guides") and hasClickAction()).performClick()
        waitFor("no source yet") { "Welcome to QorveL" in words() }
        back()
        back()
        compose.onNode(hasText("Add a source") and hasClickAction()).performClick()
        waitFor("the form") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        back()
        waitFor("where it was asked for") { "Appearance" in words() }
        assertTrue(application.engines.isEmpty())
    }
}
