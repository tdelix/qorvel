package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.pin_ask
import io.github.zimbrel.qorvel.resources.pin_ok
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_new_show
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_restore_go
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_word_place
import io.github.zimbrel.qorvel.ui.AppPage
import io.github.zimbrel.qorvel.ui.AppRootAt
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import org.junit.rules.TestRule

/** The line of the vault in the settings: there where it is offered alone, and behind the PIN from a child's profile. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class VaultFromTheSettingsTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val steps = BackSteps()
    private var support: TestAppData? = null
    private var scene: ImageComposeScene? = null
    private val departures = MutableStateFlow(0)
    private val hands = Hands(loop) { scene!! }

    @AfterTest
    fun stop() {
        scene?.close()
        support?.close()
    }

    private fun open(isOffered: Boolean = true, isChild: Boolean = false, page: AppPage = AppPage.PEOPLE): TestAppData {
        val support = TestAppData(seenInHousehold = if (isOffered) { { DeviceDescription("Phone", "android") } } else null).also { this.support = it }
        val viewers = support.data.viewers
        runBlocking {
            support.data.database.await()
            if (isChild) {
                assertTrue(viewers.source.create("Child", Pin.of("1379")!!, null).await())
                assertTrue(viewers.use(viewers.all.first { all -> all.any { it.isChild } }.single { it.isChild }.id).await())
            }
        }
        scene = ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                // The settings are over the app, which knows who watches.
                if (viewers.current.collectAsState().value != null) CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides departures) { AppRootAt(support.data, Modifier, page, offersProfiles = true) }
            }
        }
        return support
    }

    private fun frames(count: Int = 6) = hands.frames(count)

    private fun nodes() = hands.nodes()

    /** As the child's profile is in use. */
    private fun givePin() {
        until(Res.string.pin_ask)
        hands.fill("1379")
        hands.touch(Res.string.pin_ok)
        until(Res.string.vault_new_start)
    }

    private fun with(what: StringResource) = runBlocking { getString(what) }.let { text -> nodes().filter { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } } }

    private fun until(what: StringResource) {
        assertTrue(comes({ frames(1) }) { with(what).isNotEmpty() }, "never: ${what.key}")
        frames()
    }

    private fun touch(what: StringResource) {
        checkNotNull(with(what).first { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action)()
        frames()
    }

    /** No picture is taken of its words nor of its codes. */
    @Test
    fun itsPageIsKeptOutOfThePicturesForAsLongAsItShows() {
        val data = open().data
        until(Res.string.settings_vault)
        assertFalse(data.hidesFromPictures.value)
        touch(Res.string.settings_vault)
        until(Res.string.vault_storage_join)
        assertTrue(data.hidesFromPictures.value)
        assertTrue(steps.back())
        frames()
        assertFalse(data.hidesFromPictures.value)
        assertTrue(with(Res.string.vault_storage_join).isEmpty())
    }

    @Test
    fun aChildGivesItsPin() {
        open(isChild = true)
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        until(Res.string.pin_ask)
        assertTrue(with(Res.string.vault_storage_join).isEmpty())
    }

    /** The PIN is given for as long as the app is there: whoever comes back may be the child. */
    @Test
    fun aChildGivesItsPinAgainOnceTheAppWasLeft() {
        val household = open(isChild = true).data.household!!
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        givePin()
        touch(Res.string.vault_new_start)
        touch(Res.string.vault_new_show)
        hands.until(Res.string.vault_word_place, 1, 24)
        departures.value++
        until(Res.string.settings_vault)
        assertTrue(nodes().none { "24" in it.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString() })
        assertFalse(household.isOnScreen.value)
        touch(Res.string.settings_vault)
        givePin()
        assertEquals(VaultState.NONE, runBlocking { household.state() })
    }

    /** A file that is chosen is not there for the child who comes back, either. */
    @Test
    fun aChildGivesItsPinAgainOnceTheAppWasLeftDuringARestore() {
        val support = open(isChild = true)
        File(support.folder, "backups").apply { mkdirs() }.resolve("fictive.qorvel").writeText("nothing")
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        givePin()
        touch(Res.string.vault_restore_go)
        hands.until("fictive.qorvel")
        hands.touch(nodes().map { hands.run { it.says() } }.first { "fictive.qorvel" in it })
        hands.type("abandon")
        hands.until(Res.string.vault_check_ask, 2)
        departures.value++
        until(Res.string.settings_vault)
        assertFalse(hands.shows(Res.string.vault_check_ask, 2))
        touch(Res.string.settings_vault)
        givePin()
        assertFalse(hands.shows("fictive.qorvel"))
    }

    /** Words that were already typed back as the app was left make nothing either. */
    @Test
    fun whoeverIsNotAllowedAnyMoreMakesNoVault() {
        val household = open().data.household!!
        runBlocking {
            assertNull(household.prepare { false })
            var isAllowed = true
            household.prepare { isAllowed }!!.use { words ->
                val typed = words.asked.map { words.words[it - 1] }
                isAllowed = false
                assertEquals(WordsCheck.REFUSED, words.confirm(typed))
                assertEquals(VaultState.NONE, household.state())
                isAllowed = true
                assertEquals(WordsCheck.MADE, words.confirm(typed))
            }
            assertEquals(VaultState.OPEN, household.state())
        }
    }

    @Test
    fun nothingLeadsToAVaultThatIsNotOffered() {
        open(isOffered = false)
        frames(60)
        assertTrue(nodes().isNotEmpty())
        assertTrue(with(Res.string.settings_vault).isEmpty())
    }
}
