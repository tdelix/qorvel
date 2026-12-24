package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentDialog
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.FasterZapStore
import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.update.UpdateChannelStore
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.organize.HIDDEN_ITEMS_TAG
import io.github.zimbrel.qorvel.tv.organize.PANEL_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

/** The settings with the remote alone, over the whole app. */
@OptIn(ExperimentalTestApi::class)
class SettingsTest : ProfilesAppTest() {

    /** On the test versions, under the version and the search for an update. */
    private fun toTheApplication() {
        toSection("Application")
        press(Remote.RIGHT)
        awaitFocus("Version")
        press(Remote.DOWN, Remote.DOWN)
        awaitFocus("Recevoir les versions de test")
    }

    private fun toTheLevel(shown: String) {
        toSection("Apparence")
        press(Remote.RIGHT, Remote.DOWN)
        awaitValue("Niveau de rendu", shown)
    }

    private fun awaitValue(setting: String, value: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText(setting) and hasText(value)).fetchSemanticsNodes().isNotEmpty() }

    private fun openOnAChild() {
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        openSettings()
    }

    private fun assertNone(text: String) = compose.onNode(hasText(text)).assertDoesNotExist()

    private fun cancelPin() {
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        awaitNoDialog()
    }

    /** What the next check for an update will ask for. */
    private fun channel() = stored(UpdateChannelStore.SETTING_KEY)

    private fun stored(key: String) = runBlocking { DeviceSettingStore(graph.database.await(), app.clock).get(key) }

    /** As a database that was started over left it. */
    private fun damagedCopy() = File("${app.database.path}.aside").apply {
        mkdirs()
        File(this, app.database.name).writeBytes(ByteArray(2_000_001))
    }

    /** Under the languages of the tracks. */
    private fun toTheIdleStop(shown: String) {
        press(Remote.RIGHT)
        awaitFocus("Langue audio")
        press(Remote.DOWN, Remote.DOWN)
        awaitValue("Arrêter si personne ne touche la télécommande", shown)
    }

    /** In the window of the choice: the entry under it keeps its focus, and may show the same value. */
    private fun awaitChoice(text: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(text) and hasAnyAncestor(isDialog()), TIMEOUT_MS)

    @Test
    fun theStopWithoutTheRemoteIsOffUntilADelayIsChosenThenKept() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        openSettings()
        toTheIdleStop("Désactivé")
        press(Remote.OK)
        awaitChoice("Désactivé")
        listOf("1 heure", "2 heures").forEach {
            press(Remote.DOWN)
            awaitChoice(it)
        }
        press(Remote.OK)
        awaitNoDialog()
        awaitValue("Arrêter si personne ne touche la télécommande", "2 heures")
        assertEquals("2", stored(IdleStopStore.SETTING_KEY))
        assertEquals(2, graph.idleStop.value)

        close()
        graph = app.start(key)
        show()
        awaitCursor("Delta")
        assertEquals(2, graph.idleStop.value)
        openSettings()
        toTheIdleStop("2 heures")
        press(Remote.OK)
        awaitValue("2 heures", "En cours")
        press(Remote.UP, Remote.UP, Remote.OK)
        awaitValue("Arrêter si personne ne touche la télécommande", "Désactivé")
        assertEquals(null, graph.idleStop.value)
    }

    /** It is that of the device, not of the profile. */
    @Test
    fun aChildChoosesTheStopWithoutTheRemoteWithThePinAlone() {
        graph = app.start()
        showPortal()
        openOnAChild()
        toTheIdleStop("Désactivé")
        press(Remote.OK)
        awaitChoice("Désactivé")
        press(Remote.DOWN, Remote.OK)
        awaitPin()
        cancelPin()
        assertEquals(null, stored(IdleStopStore.SETTING_KEY))

        press(Remote.OK)
        awaitChoice("Désactivé")
        press(Remote.DOWN, Remote.OK)
        awaitPin()
        pin(CODE)
        awaitValue("Arrêter si personne ne touche la télécommande", "1 heure")
        assertEquals("1", stored(IdleStopStore.SETTING_KEY))
    }

    /** Under the stop without the remote. */
    private fun toFasterZaps(shown: String) {
        press(Remote.RIGHT)
        awaitFocus("Langue audio")
        press(Remote.DOWN, Remote.DOWN, Remote.DOWN)
        awaitValue(FASTER_ZAPS, shown)
    }

    @Test
    fun changingChannelsFasterIsOffUntilChosenThenKept() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        openSettings()
        toFasterZaps("Désactivé")
        assertEquals(null, stored(FasterZapStore.SETTING_KEY))
        press(Remote.OK)
        awaitValue(FASTER_ZAPS, "Activé")
        assertEquals("true", stored(FasterZapStore.SETTING_KEY))

        close()
        graph = app.start(key)
        show()
        awaitCursor("Delta")
        openSettings()
        toFasterZaps("Activé")
        press(Remote.OK)
        awaitValue(FASTER_ZAPS, "Désactivé")
        assertEquals("false", stored(FasterZapStore.SETTING_KEY))
    }

    /** It is that of the device, not of the profile. */
    @Test
    fun aChildChangesChannelsFasterWithThePinAlone() {
        graph = app.start()
        showPortal()
        openOnAChild()
        toFasterZaps("Désactivé")
        press(Remote.OK)
        awaitPin()
        cancelPin()
        assertEquals(null, stored(FasterZapStore.SETTING_KEY))

        press(Remote.OK)
        awaitPin()
        pin(CODE)
        awaitValue(FASTER_ZAPS, "Activé")
        assertEquals("true", stored(FasterZapStore.SETTING_KEY))
    }

    /** The channel the test portal lists, watched for a few seconds by [profile]. */
    private fun watched(profile: String) = runBlocking {
        val delta = graph.channelLists().filterNotNull().first().channels.entries.single { it.value.name == "Delta" }.key
        graph.watched(profile, delta, 10.seconds).join()
        delta
    }

    private fun latest(profile: String) = runBlocking { graph.latestWatched(profile).first() }

    /** On the line of the list section that empties the channels watched, the section being the focused one. */
    private fun toClearRecent() {
        press(Remote.RIGHT)
        repeat(12) { if (compose.onAllNodes(isFocused() and hasText("Effacer les récents")).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus("Effacer les récents")
    }

    /** Giving up leaves them; the question starts on giving up; confirming empties those of the profile in use alone. */
    @Test
    fun clearingTheRecentChannelsAsksFirstAndEmptiesTheProfileInUseAlone() {
        graph = app.start()
        showPortal()
        val other = create("Autre")
        val mine = inUse()
        val delta = watched(mine)
        watched(other)
        openSettings("Guide et liste")
        toClearRecent()

        press(Remote.OK)
        awaitFocus("Annuler")
        compose.onNode(hasText("Effacer les chaînes regardées par ce profil ?")).assertExists()
        press(Remote.OK)
        awaitNoDialog()
        assertEquals(listOf(delta), latest(mine))

        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.DOWN)
        awaitFocus("Effacer")
        press(Remote.OK)
        await("Les récents sont effacés.")
        assertEquals(emptyList<Channel>(), latest(mine))
        assertEquals(listOf(delta), latest(other))
        awaitFocus("Effacer les récents")
    }

    /** The channels watched are the profile's own, not a setting of the device: a child needs no PIN to empty them. */
    @Test
    fun aChildEmptiesItsRecentChannelsWithoutThePin() {
        graph = app.start()
        showPortal()
        val main = inUse()
        val delta = watched(main)
        openOnAChild()
        val child = inUse()
        watched(child)
        toSection("Guide et liste")
        toClearRecent()

        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.DOWN)
        awaitFocus("Effacer")
        press(Remote.OK)
        await("Les récents sont effacés.")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        assertEquals(emptyList<Channel>(), latest(child))
        assertEquals(listOf(delta), latest(main))
    }

    /** What only serves the trial period is kept together in the last section, in this order, and nowhere else. */
    @Test
    fun theTrialToolsAreTheLastSectionAndNothingElsesHasThem() {
        graph = app.start()
        showPortal()
        val tools = listOf("Exporter la liste des chaînes", "Exporter les boutons", "Importer les boutons", "Exporter les rapports de plantage")
        openSettings("Tests")
        press(Remote.RIGHT)
        awaitFocus(tools[0])
        press(Remote.DOWN)
        awaitFocus(tools[1])
        press(Remote.DOWN)
        awaitFocus(tools[2])
        press(Remote.DOWN)
        awaitFocus(tools[3])
        press(Remote.DOWN)
        awaitFocus(tools[3])
        press(Remote.LEFT)
        awaitFocus("Tests")
        press(Remote.DOWN)
        awaitFocus("Tests")

        // Going up the sections, none of the others shows one of them.
        listOf("Application", "Comptes et coffre", "Télécommande", "Apparence", "Guide et liste", "Lecture", "Aide").forEach { section ->
            press(Remote.UP)
            awaitFocus(section)
            tools.forEach(::assertNone)
        }
    }

    @Test
    fun theSettingsOpenFromTheListAndBackReturnsThere() {
        graph = app.start()
        showPortal()
        openSettings()
        compose.onNode(hasTestTag(LIST_CURSOR_TAG)).assertDoesNotExist()
        // Nothing that leads nowhere: a section is there with its entries.
        compose.onNode(hasText("Langue audio")).assertExists()
        listOf("Éléments masqués", "Recevoir les versions de test").forEach(::assertNone)

        press(Remote.UP)
        awaitFocus("Aide")
        press(Remote.UP)
        awaitFocus("Aide")
        press(Remote.DOWN)
        awaitFocus("Lecture")
        press(Remote.DOWN)
        awaitFocus("Guide et liste")
        compose.onNode(hasText("Éléments masqués")).assertExists()
        press(Remote.DOWN)
        awaitFocus("Apparence")
        press(Remote.DOWN)
        awaitFocus("Télécommande")
        press(Remote.DOWN)
        awaitFocus("Comptes et coffre")
        press(Remote.DOWN)
        awaitFocus("Application")
        assertNone("Éléments masqués")
        press(Remote.DOWN)
        awaitFocus("Tests")
        press(Remote.DOWN)
        awaitFocus("Tests")
        press(Remote.UP)
        awaitFocus("Application")
        press(Remote.RIGHT)
        awaitFocus("Version")
        press(Remote.UP)
        awaitFocus("Version")
        press(Remote.LEFT)
        awaitFocus("Application")

        press(Remote.OK)
        awaitFocus("Version")
        leaveSettings("Application")
        compose.onNode(hasTestTag(SETTINGS_TAG)).assertDoesNotExist()
        awaitCursor("Delta")
    }

    /** Back from a setting goes up to its own section, one Down away from the next one; the settings close from the sections alone. */
    @Test
    fun backGoesFromASettingToItsSectionThenOut() {
        graph = app.start()
        showPortal()
        openSettings("Guide et liste")
        press(Remote.RIGHT, Remote.DOWN)
        back()
        awaitFocus("Guide et liste")
        compose.onNode(hasTestTag(SETTINGS_TAG)).assertExists()
        press(Remote.DOWN, Remote.OK)
        awaitFocus("Langue")
        leaveSettings("Apparence")
        compose.onNode(hasTestTag(SETTINGS_TAG)).assertDoesNotExist()
    }

    @Test
    fun leftGoesFromASettingToItsSectionThenOut() {
        graph = app.start()
        showPortal()
        openSettings("Apparence")
        press(Remote.RIGHT)
        awaitFocus("Langue")
        press(Remote.LEFT)
        awaitFocus("Apparence")
        press(Remote.LEFT)
        awaitFocus("Réglages")
        compose.onNode(hasTestTag(SETTINGS_TAG)).assertDoesNotExist()
        fromTheRailToTheList()
        awaitCursor("Delta")
    }

    /** One press goes up one level, however long it is held. */
    @Test
    fun leftHeldOnASettingStopsAtItsSection() {
        graph = app.start()
        showPortal()
        openSettings("Apparence")
        press(Remote.RIGHT)
        awaitFocus("Langue")
        compose.onNode(isFocused()).performKeyInput { pressKey(Remote.LEFT.key, pressDurationMillis = 1_500) }
        awaitFocus("Apparence")
        compose.onNode(hasTestTag(SETTINGS_TAG)).assertExists()
    }

    @Test
    fun backFromTheProfilesGivesTheirSettingBackThenItsSection() {
        graph = app.start()
        showPortal()
        openSettings("Comptes et coffre")
        press(Remote.RIGHT)
        awaitFocus("Profils")
        press(Remote.OK)
        awaitFocus("En cours")
        backOnTheDialog()
        awaitNoDialog()
        awaitFocus("Profils")

        // Left too, once on the profile itself.
        press(Remote.OK)
        awaitFocus("En cours")
        press(Remote.RIGHT)
        awaitFocus("Modifier")
        press(Remote.LEFT)
        awaitFocus("En cours")
        press(Remote.LEFT)
        awaitNoDialog()
        awaitFocus("Profils")
        leaveSettings("Comptes et coffre")
    }

    /** Given up, the PIN is not asked for again on the way out, nor what was typed of it kept. */
    @Test
    fun aChildGoesUpFromAPinWithoutBeingAskedAgain() {
        graph = app.start()
        showPortal()
        openOnAChild()
        toTheApplication()
        await("Désactivé")
        press(Remote.OK)
        awaitPin()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement(CODE)
        compose.onNode(hasTestTag(PIN_FIELD_TAG) and hasText("•".repeat(CODE.length))).assertExists()
        backOnTheDialog()
        awaitNoDialog()
        awaitFocus("Recevoir les versions de test")
        press(Remote.OK)
        awaitPin()
        compose.onNode(hasTestTag(PIN_FIELD_TAG) and hasText("•".repeat(CODE.length))).assertDoesNotExist()
        backOnTheDialog()
        awaitNoDialog()
        leaveSettings("Application")
        assertEquals(null, channel())
    }

    private fun backOnTheDialog() = compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }

    @Test
    fun theProfilesOpenFromTheSettingsToo() {
        graph = app.start()
        showPortal()
        create("Léa")
        openSettings("Comptes et coffre")
        press(Remote.RIGHT)
        awaitValue("Profils", "Profil principal")
        press(Remote.OK)
        awaitFocus("En cours")
        press(Remote.OK)
        awaitNoDialog()
        awaitFocus("Profils")
        press(Remote.OK, Remote.DOWN)
        awaitFocus("Léa")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.name == "Léa" }
        awaitCursor("Delta")
    }

    @Test
    fun whatPlaysStaysInACornerOfTheSettings() {
        graph = app.start()
        showPortal()
        watchFullScreen { press(Remote.OK) }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PLAYER_TAG)).fetchSemanticsNodes().isNotEmpty() }
        press(Remote.LEFT)
        awaitCursor("Delta")
        openSettings()
        compose.onNode(hasTestTag(INSET_TAG)).assertExists()
        back()
        awaitFocus("Réglages")
        fromTheRailToTheList()
        awaitCursor("Delta")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(INSET_TAG)).fetchSemanticsNodes().isEmpty() }
        compose.onNode(hasTestTag(PLAYER_TAG)).assertExists()
    }

    @Test
    fun theTestVersionsAreReceivedFromThenOn() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        openSettings()
        toTheApplication()
        await("Désactivé")
        assertEquals(null, channel())
        press(Remote.OK)
        await("Activé")
        assertEquals("test", channel())
        compose.onNode(hasText("Recevoir les versions de test")).assertIsFocused()

        close()
        graph = app.start(key)
        assertTrue(runBlocking { graph.takesTestVersions() })
        show()
        awaitCursor("Delta")
        openSettings()
        toTheApplication()
        await("Activé")
        press(Remote.OK)
        await("Désactivé")
        assertEquals("stable", channel())
    }

    /** The settings and the list under them follow; the remote stays where it is. */
    @Test
    fun theLanguageChangesEveryScreenAtOnceAndIsKept() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        openSettings("Apparence")
        press(Remote.RIGHT)
        awaitValue("Langue", "Comme l’appareil (Français)")
        press(Remote.OK)
        awaitFocus("Comme l’appareil")
        listOf("Deutsch", "English", "Español", "Français", "Nederlands").forEach {
            press(Remote.DOWN)
            awaitFocus(it)
        }
        repeat(4) { press(Remote.UP) }
        awaitFocus("Deutsch")
        press(Remote.OK)
        awaitNoDialog()
        awaitValue("Sprache", "Deutsch")
        assertEquals("de", runBlocking { ProfileStore(graph.database.await(), app.clock).current().uiLanguage })
        back()
        awaitFocus("Darstellung")
        back()
        awaitFocus("Einstellungen")
        await("Suchen")
        assertNone("Rechercher")

        close()
        graph = app.start(key)
        show()
        awaitCursor("Delta")
        press(Remote.LEFT, Remote.LEFT, Remote.UP)
        awaitFocus("Einstellungen")
        press(Remote.OK)
        awaitFocus("Hilfe")
        toSection("Darstellung")
        press(Remote.RIGHT, Remote.OK)
        awaitValue("Deutsch", "Aktiv")
        press(Remote.UP)
        awaitFocus("Wie das Gerät")
        press(Remote.OK)
        awaitValue("Langue", "Comme l’appareil (Français)")
        assertEquals(null, graph.language.tag.value)
    }

    /** It is that of its own profile alone. */
    @Test
    fun aChildChoosesItsLanguageWithoutThePin() {
        graph = app.start()
        showPortal()
        openOnAChild()
        toSection("Apparence")
        press(Remote.RIGHT, Remote.OK)
        awaitFocus("Comme l’appareil")
        press(Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitNoDialog()
        awaitValue("Language", "English")
        assertEquals(listOf(null, "en-GB"), runBlocking { graph.profiles().first() }.map { it.uiLanguage })
    }

    /** What was kept of them has nothing in it; the next import is at once. */
    @Test
    fun theGuidesAreTakenAgainForALanguageTheyLack() {
        graph = app.start()
        runBlocking {
            val database = graph.database.await()
            val guide = graph.guides.await().add("http://localhost/guide.xml")
            database.epgSourceQueries.updateRefreshed(app.clock.now().toEpochMilliseconds(), guide)
            fun refreshedAt() = database.epgSourceQueries.selectById(guide).executeAsOne().last_refreshed_at
            DeviceSettingStore(database, app.clock).put("guides_read_by", "1.0 fr")
            assertEquals(SettingEnd.DONE, graph.chooseLanguage("de").await())
            withTimeout(TIMEOUT_MS) { while (refreshedAt() != null) delay(20) }
            // So do those of its tracks, which a guide is kept in as well.
            database.epgSourceQueries.updateRefreshed(app.clock.now().toEpochMilliseconds(), guide)
            DeviceSettingStore(database, app.clock).put("guides_read_by", "1.0 de,fr")
            assertEquals(SettingEnd.DONE, graph.chooseAudio("it").await())
            withTimeout(TIMEOUT_MS) { while (refreshedAt() != null) delay(20) }
        }
    }

    /** Over a channel that plays, which goes on. */
    @Test
    fun theRenderLevelChangesAtOnceAndIsKept() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        // What the first launch measured.
        runBlocking { RenderLevelStore(DeviceSettingStore(graph.database.await(), app.clock), Dispatchers.IO).saveMeasuredLevel(RenderLevel.RICH) }
        showPortal()
        watchFullScreen { press(Remote.OK) }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PLAYER_TAG)).fetchSemanticsNodes().isNotEmpty() }
        press(Remote.LEFT)
        awaitCursor("Delta")
        openSettings()
        toTheLevel("Automatique (Riche)")
        press(Remote.OK)
        awaitFocus("Automatique")
        press(Remote.DOWN)
        awaitFocus("Léger")
        press(Remote.OK)
        awaitNoDialog()
        awaitValue("Niveau de rendu", "Léger")
        assertEquals("light", stored(RenderLevelStore.SETTING_KEY))
        assertEquals("the decoders too", RenderLevel.LIGHT, graph.lastRenderLevel)
        assertEquals(RenderLevel.LIGHT, runBlocking { graph.renderLevelInUse.first() })
        compose.onNode(hasTestTag(INSET_TAG)).assertExists()

        // Left without a choice, it stays as it is.
        press(Remote.OK)
        awaitValue("Léger", "En cours")
        press(Remote.DOWN)
        backOnTheDialog()
        awaitNoDialog()
        awaitValue("Niveau de rendu", "Léger")

        close()
        graph = app.start(key)
        show()
        awaitCursor("Delta")
        openSettings()
        toTheLevel("Léger")
        press(Remote.OK)
        awaitValue("Léger", "En cours")
        press(Remote.UP, Remote.OK)
        awaitValue("Niveau de rendu", "Automatique (Riche)")
        assertEquals("auto", stored(RenderLevelStore.SETTING_KEY))
    }

    /** It is that of the device, not of the profile. */
    @Test
    fun aChildChangesTheRenderLevelWithThePinAlone() {
        graph = app.start()
        showPortal()
        openOnAChild()
        toTheLevel("Automatique (Standard)")
        press(Remote.OK)
        awaitFocus("Automatique")
        press(Remote.DOWN, Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitPin()
        cancelPin()
        assertEquals(null, stored(RenderLevelStore.SETTING_KEY))

        press(Remote.OK)
        awaitFocus("Automatique")
        press(Remote.DOWN, Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitPin()
        pin(CODE)
        awaitValue("Niveau de rendu", "Riche")
        assertEquals("rich", stored(RenderLevelStore.SETTING_KEY))
    }

    /** They are those of the device, whoever watches it. */
    @Test
    fun aChildChoosesTheVersionsOfTheDeviceWithThePinAlone() {
        graph = app.start()
        showPortal()
        val other = child("Zoé")
        openOnAChild()
        assertEquals(SettingEnd.LOCKED, runBlocking { graph.takeTestVersions(true).await() })
        toTheApplication()
        await("Désactivé")
        press(Remote.OK)
        awaitPin()
        cancelPin()
        assertEquals(null, channel())
        compose.onNode(hasText("Recevoir les versions de test")).assertIsFocused()

        press(Remote.OK)
        awaitPin()
        pin(CODE)
        await("Activé")
        assertEquals("test", channel())
        // Each time: the remote may be back in the hands of the child.
        press(Remote.OK)
        awaitPin()
        assertEquals("test", channel())
        cancelPin()

        // That of another profile opens nothing here.
        val ofTheOther = runBlocking { (graph.pin(other).attempt(Pin.of(CODE)!!) as PinAttempt.Right).pass }
        assertEquals(SettingEnd.LOCKED, runBlocking { graph.takeTestVersions(false, ofTheOther).await() })
    }

    /** Whoever comes back to the app would only have to press OK. */
    @Test
    fun aPinLeftInItsFieldOverTheSettingsGoesWithTheApp() {
        graph = app.start()
        showPortal()
        openOnAChild()
        toTheApplication()
        await("Désactivé")
        press(Remote.OK)
        awaitPin()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement(CODE)
        leaveAndComeBack()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        assertEquals(null, channel())
        press(Remote.OK)
        awaitPin()
    }

    @Test
    fun theCopyOfTheDamagedDataIsDeletedOnceConfirmed() {
        val copy = damagedCopy()
        graph = app.start()
        showPortal()
        openSettings()
        toTheApplication()
        await("Copie des données abîmées")
        val since = requireNotNull(runBlocking { graph.damagedCopy() }).since
        compose.onNode(hasText(LocaleFormats(Locale.FRENCH, is24Hour = true).date(since), substring = true) and hasText("3 Mo", substring = true)).assertExists()
        press(Remote.DOWN)
        awaitFocus("Copie des données abîmées")
        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.OK)
        awaitNoDialog()
        assertTrue(copy.exists())

        awaitFocus("Copie des données abîmées")
        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.DOWN, Remote.OK)
        await("La copie est effacée.")
        assertFalse(copy.exists())
        assertTrue("the data in use stays", app.database.exists())
        assertNone("Copie des données abîmées")
        awaitFocus("Application")
        press(Remote.RIGHT)
        awaitFocus("Version")
    }

    @Test
    fun aChildDeletesTheCopyWithThePinAlone() {
        val copy = damagedCopy()
        graph = app.start()
        showPortal()
        openOnAChild()
        toTheApplication()
        await("Copie des données abîmées")
        press(Remote.DOWN, Remote.OK)
        awaitFocus("Annuler")
        press(Remote.DOWN, Remote.OK)
        awaitPin()
        assertTrue(copy.exists())
        pin(CODE)
        await("La copie est effacée.")
        assertFalse(copy.exists())
    }

    @Test
    fun thereIsNoCopyWhereNothingWasDamaged() {
        graph = app.start()
        showPortal()
        openSettings()
        toTheApplication()
        await("Désactivé")
        assertNone("Copie des données abîmées")
    }

    @Test
    fun theHiddenItemsAreShownAgainFromTheSettings() {
        graph = app.start()
        showPortal()
        val profile = inUse()
        choose("Masquer Delta")
        await("Chaîne masquée : Delta")
        awaitCursor("Epsilon")
        openSettings("Guide et liste")
        press(Remote.RIGHT)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText("Éléments masqués") and hasText("1")).fetchSemanticsNodes().isNotEmpty() }
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PANEL_CURSOR_TAG) and hasText("Delta")).fetchSemanticsNodes().isNotEmpty() }
        press(Remote.OK)
        await("Réaffiché : Delta")
        assertEquals(emptySet<Any>(), runBlocking { of(profile).hidden() })
        await("Rien n’est masqué.")
        press(Remote.DOWN, Remote.OK)

        press(Remote.LEFT)
        compose.onNode(hasTestTag(HIDDEN_ITEMS_TAG)).assertDoesNotExist()
        awaitFocus("Éléments masqués")
        leaveSettings("Guide et liste")
    }

    @Test
    fun aChildShowsTheHiddenItemsAgainWithThePinAlone() {
        graph = app.start()
        showPortal()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        choose("Masquer Delta")
        awaitCursor("Epsilon")
        openSettings("Guide et liste")
        press(Remote.RIGHT, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PANEL_CURSOR_TAG)).fetchSemanticsNodes().isNotEmpty() }
        press(Remote.OK)
        awaitPin()
        assertEquals(setOf<Any>(Channel(source, "1")), runBlocking { of(child).hidden() })
        pin(CODE)
        await("Réaffiché : Delta")
        assertEquals(emptySet<Any>(), runBlocking { of(child).hidden() })
    }

    /** One long OK, and the PIN is asked for once for all of them. */
    @Test
    fun aChildShowsSeveralHiddenItemsAgainWithOnePin() {
        graph = app.start()
        showPortal()
        val child = child()
        val both = setOf<Any>(Channel(source, "1"), Channel(source, "2"))
        runBlocking {
            of(child).hide(Delivered(Channel(source, "1"), "Delta", null))
            of(child).hide(Delivered(Channel(source, "2"), "Epsilon", null))
            assertTrue(graph.useProfile(child).await())
        }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Tout est masqué", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        press(Remote.LEFT, Remote.UP)
        awaitFocus("Réglages")
        press(Remote.OK)
        awaitFocus("Aide")
        toSection("Guide et liste")
        press(Remote.RIGHT, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PANEL_CURSOR_TAG)).fetchSemanticsNodes().isNotEmpty() }
        holdOk()
        await("1 élément coché")
        choose("Tout cocher")
        await("2 éléments cochés")
        choose("Réafficher")
        await("Réafficher 2 éléments ?")
        press(Remote.LEFT, Remote.OK)
        awaitPin()
        assertEquals(both, runBlocking { of(child).hidden() })
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        awaitNoDialog()
        await("2 éléments cochés")
        choose("Réafficher")
        await("Réafficher 2 éléments ?")
        press(Remote.LEFT, Remote.OK)
        awaitPin()
        pin(CODE)
        await("2 éléments réaffichés")
        assertEquals(emptySet<Any>(), runBlocking { of(child).hidden() })
        await("Rien n’est masqué.")
        back()
        awaitFocus("Éléments masqués")
    }

    /** Once given, the PIN holds for the next ones, but for as long as the app is in front alone. */
    @Test
    fun theHiddenItemsOfTheSettingsAskForThePinAgainOnceTheAppWasLeft() {
        graph = app.start()
        showPortal()
        val child = child()
        runBlocking {
            of(child).hide(Delivered(Channel(source, "1"), "Delta", null))
            of(child).hide(Delivered(Channel(source, "2"), "Epsilon", null))
            assertTrue(graph.useProfile(child).await())
        }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Tout est masqué", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        press(Remote.LEFT, Remote.UP)
        awaitFocus("Réglages")
        press(Remote.OK)
        awaitFocus("Aide")
        toSection("Guide et liste")
        press(Remote.RIGHT, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PANEL_CURSOR_TAG)).fetchSemanticsNodes().isNotEmpty() }
        await("Haut et bas : choisir · OK long : sélectionner plusieurs · Retour : fermer")
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        await("Réaffiché : Delta")
        assertEquals(setOf<Any>(Channel(source, "2")), runBlocking { of(child).hidden() })

        leaveAndComeBack()
        press(Remote.OK)
        awaitPin()
        assertEquals(setOf<Any>(Channel(source, "2")), runBlocking { of(child).hidden() })
    }
}

private const val FASTER_ZAPS = "Changer de chaîne plus vite (essai)"
