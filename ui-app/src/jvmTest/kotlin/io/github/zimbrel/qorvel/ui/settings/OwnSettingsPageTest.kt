package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_back
import io.github.zimbrel.qorvel.resources.own_settings_kept
import io.github.zimbrel.qorvel.resources.own_settings_own
import io.github.zimbrel.qorvel.resources.own_settings_shared
import io.github.zimbrel.qorvel.resources.own_settings_shared_again
import io.github.zimbrel.qorvel.resources.own_settings_title
import io.github.zimbrel.qorvel.resources.profile_default_name
import io.github.zimbrel.qorvel.resources.settings_for_profile
import io.github.zimbrel.qorvel.resources.settings_off
import io.github.zimbrel.qorvel.resources.sources_title
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.ui.AppPage
import io.github.zimbrel.qorvel.ui.AppRootAt
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.junit.Rule
import org.junit.rules.TestRule

/** What this device keeps for itself of the settings the devices share, as on the TV. */
@OptIn(ExperimentalComposeUiApi::class)
class OwnSettingsPageTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val support = TestAppData()
    private val data get() = support.data
    private val loop = SceneLoop()
    private var scene: ImageComposeScene? = null
    private val hands = Hands(loop) { scene!! }

    @AfterTest
    fun stop() {
        scene?.close()
        support.close()
    }

    private fun open(page: AppPage) {
        scene?.close()
        scene = ImageComposeScene(400, 1600, density = Density(1f), coroutineContext = loop) { UiAppTheme { AppRootAt(data, Modifier, page) } }
    }

    private fun openVault() = runBlocking { data.database.await().vaultQueries.insert(ByteArray(16), ByteArray(32), ByteArray(32), 1L) }

    private val profile get() = data.viewers.current.value!!.profile

    private fun shared() = runBlocking { data.database.await().profileQueries.selectById(profile.id).executeAsOne() }

    private fun Hands.line(title: StringResource, value: String) = nodes().firstOrNull { node -> node.says().let { said(title) in it && value in it } }

    private fun Hands.untilLine(title: StringResource, value: String) {
        assertTrue(comes({ frames(1) }) { line(title, value) != null }, "never $value: ${nodes().map { it.says() }}")
        frames()
    }

    private fun Hands.isOn(title: StringResource) = line(title, "")?.config?.getOrNull(SemanticsProperties.ToggleableState)

    private fun Hands.touchLine(title: StringResource, value: String) = touch(checkNotNull(line(title, value)).says())

    @Test
    fun nothingOfItShowsWithoutAVaultAndItComesWithOne() = hands.run {
        open(AppPage.PEOPLE)
        until(Res.string.sources_title)
        assertFalse(shows(Res.string.own_settings_title))
        openVault()
        untilLine(Res.string.own_settings_title, "0")
    }

    @Test
    fun aSettingIsKeptHereThenSharedAgain() = hands.run {
        openVault()
        open(AppPage.PEOPLE)
        untilLine(Res.string.own_settings_title, "0")
        touchLine(Res.string.own_settings_title, "0")
        // Another profile keeps others.
        until(Res.string.settings_for_profile, said(Res.string.profile_default_name))
        val colors = Setting.COLORS.title
        untilLine(colors, said(Res.string.own_settings_shared))
        assertEquals(ToggleableState.Off, isOn(colors))
        touchLine(colors, said(Res.string.own_settings_shared))
        untilLine(colors, said(Res.string.own_settings_own))
        until(Res.string.own_settings_kept, said(colors))
        assertEquals(ToggleableState.On, isOn(colors))
        assertTrue(runBlocking { data.viewers.changeColors { it.copy(accent = ACCENTS[3]) }.await() })
        assertNull(shared().accent, "the other devices hear nothing of it")
        assertNotNull(profile.accent)

        touchLine(colors, said(Res.string.own_settings_own))
        untilLine(colors, said(Res.string.own_settings_shared))
        until(Res.string.own_settings_shared_again, said(colors))
        assertTrue(comes({ frames(1) }) { profile.accent == null }, "what the others have, at once")
        touchLine(colors, said(Res.string.own_settings_shared))
        untilLine(colors, said(Res.string.own_settings_own))
        touch(Res.string.app_back)
        untilLine(Res.string.own_settings_title, "1")
    }

    /** The settings that are open go back at once to what the others have. */
    @Test
    fun whatIsSharedAgainShowsAtOnce() = hands.run {
        openVault()
        val qualities = Setting.QUALITIES.title
        runBlocking {
            assertEquals(SettingEnd.DONE, data.setOwn(setOf("group_variants"), isOwn = true).await())
            assertEquals(SettingEnd.DONE, data.groupVariants(false).await())
        }
        open(AppPage.CHANNELS)
        // Once it is read: until then it is off too.
        untilLine(qualities, said(Res.string.settings_off))
        runBlocking { assertEquals(SettingEnd.DONE, data.setOwn(setOf("group_variants"), isOwn = false).await()) }
        assertTrue(comes({ frames(1) }) { isOn(qualities) == ToggleableState.On })
    }

    /** The vault was given up: a value kept from its time may still be given back. */
    @Test
    fun aValueKeptWithoutAVaultMayStillBeGivenBack() = runBlocking {
        assertNull(data.ownSettings().first())
        assertEquals(SettingEnd.DONE, data.setOwn(setOf("audio_languages"), isOwn = true).await())
        assertEquals(true, data.ownSettings().first()?.get("audio_languages"))
        assertEquals(SettingEnd.DONE, data.setOwn(setOf("audio_languages"), isOwn = false).await())
        assertNull(data.ownSettings().first { it == null })
    }
}
