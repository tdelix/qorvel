package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.RemoteStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DataCipher
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.tests.RemoteFile
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The buttons of the remote in a file of the folder of the app, over the whole app. */
@OptIn(ExperimentalTestApi::class)
class RemoteFileSettingsTest : ProfilesAppTest() {

    private val file by lazy { File(RuntimeEnvironment.getApplication().getExternalFilesDir(null), RemoteFile.NAME) }

    private val red = KeyBinding(RemoteContext.LIVE, RemoteKeys.COLOURS.first(), Gesture.SHORT)
    private val other = RemoteMapping(mapOf(red to RemoteAction.GUIDE), mapOf(KeyPress(999, Gesture.LONG) to RemoteAction.SWITCH_PROFILE))

    private fun tables() = graph.remote.value.mapping.let { it.overrides to it.global }

    private fun set(mapping: RemoteMapping) = assertEquals(SettingEnd.DONE, runBlocking { graph.changeRemote({ it.copy(mapping = mapping) }).await() })

    private fun toEntry(title: String) {
        openSettings("Boutons et gestes")
        press(Remote.RIGHT)
        repeat(9) { if (compose.onAllNodes(isFocused() and hasText(title)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus(title)
    }

    private fun import() {
        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.DOWN, Remote.OK)
    }

    private fun onStoredMapping(key: DataCipher, text: String) {
        graph = app.start(key)
        showPortal()
        runBlocking { DeviceSettingStore(graph.database.await(), app.clock).put(RemoteStore.MAPPING_KEY, text) }
        close()
    }

    private fun startAgain(key: DataCipher) {
        graph = app.start(key)
        show()
        awaitCursor("Delta")
    }

    private fun awaitTrouble(text: String) {
        compose.waitUntil(TIMEOUT_MS) { isSaid(text) }
        awaitFocus("Fermer")
    }

    private fun isSaid(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun whatWasExportedIsTakenBackOnceConfirmed() {
        graph = app.start()
        showPortal()
        set(other)
        toEntry("Exporter les boutons")
        press(Remote.OK)
        await("Les boutons sont dans ${graph.testTools.remoteFilePath}. Ce fichier s’efface avec l’app.")
        assertTrue(file.exists())
        set(RemoteMapping(mapOf(red to RemoteAction.SEARCH)))
        // One that is there is replaced after a yes alone.
        press(Remote.OK)
        awaitFocus("Annuler")
        compose.onNode(hasText("Remplacer le fichier ?")).assertExists()
        press(Remote.OK)
        awaitNoDialog()

        press(Remote.DOWN, Remote.OK)
        awaitFocus("Annuler")
        press(Remote.OK)
        awaitNoDialog()
        assertEquals("not without a yes", RemoteAction.SEARCH, tables().first[red])
        import()
        await("Les boutons du fichier sont en service.")
        assertEquals(other.overrides to other.global, tables())
    }

    @Test
    fun aFileThatIsRefusedSaysWhyAndChangesNothing() {
        graph = app.start()
        showPortal()
        set(other)
        toEntry("Importer les boutons")
        file.delete()
        val entry = { context: String, gesture: String, action: String, key: Int -> """{"context":"$context","key":$key,"gesture":"$gesture","action":"$action"}""" }
        val ok = entry("live", "SHORT", "GUIDE", 183)
        val refused = mapOf(
            null to "Il n’y a pas de fichier",
            "secret of the file" to "Le fichier est illisible",
            """{"format":7}""" to "format 7",
            """{"format":1,"overrides":[${entry("live", "SHORT", "DANCE", 183)}]}""" to "« DANCE »",
            """{"format":1,"overrides":[$ok,$ok]}""" to "deux fois le même bouton : Rouge · Direct · Appui court",
            """{"format":1,"overrides":[${entry("guide", "SHORT", "SEARCH", RemoteKeys.BACK)}]}""" to "garde son rôle : Retour · Guide · Appui court",
        )
        for ((text, said) in refused) {
            text?.let(file::writeText)
            press(Remote.OK)
            awaitFocus("Fermer")
            assertTrue("$said for $text", isSaid(said))
            assertFalse(isSaid("secret of"))
            press(Remote.OK)
            awaitNoDialog()
            assertEquals(other.overrides to other.global, tables())
        }
    }

    @Test
    fun aChildExportsAndImportsWithThePinAlone() {
        graph = app.start()
        showPortal()
        val child = child()
        set(other)
        assertEquals(SettingEnd.DONE, runBlocking { graph.testTools.exportRemote(null).await() })
        set(RemoteMapping())
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        assertEquals(SettingEnd.LOCKED, runBlocking { graph.testTools.exportRemote(null).await() })
        toEntry("Exporter les boutons")
        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.DOWN, Remote.OK)
        awaitPin()
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        awaitNoDialog()
        press(Remote.DOWN)
        import()
        awaitPin()
        assertEquals(RemoteControls().mapping.overrides, tables().first)
        pin(CODE)
        await("Les boutons du fichier sont en service.")
        assertEquals(other.overrides to other.global, tables())
    }

    /** It stays stored for the version of the app that wrote it. */
    @Test
    fun aMappingThatCannotBeReadLeavesTheFirstRolesAndIsToldOnce() {
        val key = AesGcmCipher.sessionKey()
        onStoredMapping(key, """{"format":7}""")
        startAgain(key)
        awaitTrouble("Vos réglages de la télécommande n’ont pas pu être relus : ses boutons sont comme à l’origine.")
        assertEquals(RemoteControls(), graph.remote.value)
        close()

        // Not closed by the viewer: not told yet.
        startAgain(key)
        awaitTrouble("Vos réglages de la télécommande n’ont pas pu être relus")
        press(Remote.OK)
        awaitNoDialog()
        compose.waitUntil(TIMEOUT_MS) { runBlocking { RemoteStore(DeviceSettingStore(graph.database.await(), app.clock)).trouble() } == null }
        assertEquals(SettingEnd.DONE, runBlocking { graph.changeRemote({ it.copy(timing = it.timing.copy(doubleTapMillis = 400)) }).await() })
        assertEquals("""{"format":7}""", runBlocking { DeviceSettingStore(graph.database.await(), app.clock).get(RemoteStore.MAPPING_KEY) })
        close()

        startAgain(key)
        assertFalse(isSaid("Vos réglages de la télécommande"))
        toEntry("Boutons d’origine")
        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.DOWN, Remote.OK)
        await("La télécommande est comme à l’origine.")
        assertFalse("nothing is to come back", "7" in runBlocking { DeviceSettingStore(graph.database.await(), app.clock).get(RemoteStore.MAPPING_KEY) }.orEmpty())
    }

    @Test
    fun theButtonsThatTookTheirRoleBackAreNamedAndTheOthersStay() {
        val key = AesGcmCipher.sessionKey()
        onStoredMapping(
            key,
            """{"format":1,"overrides":[{"context":"live","key":183,"gesture":"SHORT","action":"GUIDE"},{"context":"guide","key":4,"gesture":"SHORT","action":"SEARCH"}]}""",
        )
        startAgain(key)
        awaitTrouble("Ces boutons de la télécommande ont repris leur rôle d’origine : Retour · Guide · Appui court")
        assertEquals(mapOf(red to RemoteAction.GUIDE), tables().first)
    }
}
