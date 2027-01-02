package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.wordsPasted
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_done
import io.github.zimbrel.qorvel.resources.vault_add_same
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_all_copied
import io.github.zimbrel.qorvel.resources.vault_all_copy
import io.github.zimbrel.qorvel.resources.vault_all_kept
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_new_show
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_storage_address
import io.github.zimbrel.qorvel.resources.vault_storage_code
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_next
import io.github.zimbrel.qorvel.tv.vault.Meeting
import io.github.zimbrel.qorvel.ui.AppPage
import io.github.zimbrel.qorvel.ui.AppRootAt
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.junit.Rule
import org.junit.rules.TestRule

/**
 * From the settings of a phone that has nothing to a TV that is in its vault, over a real storage: the words are copied, the app is left for each thing to keep or to
 * find elsewhere, and no word is typed. The TV joins by what it shares with the other apps. Fictive values only.
 */
@OptIn(ExperimentalComposeUiApi::class)
class WholeWayOfAPhoneTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val storage = HouseholdOnServer()
    private val loop = SceneLoop()
    private val departures = MutableStateFlow(0)
    private val front = MutableStateFlow(true)
    private val clipboard = FakeClipboard()
    private val elsewhere = CoroutineScope(Dispatchers.Default)
    private val phone = storage.app("Phone", "android", inFront = front, clipboard = clipboard, screens = CoroutineScope(loop))
    private val tv = storage.app("Bedroom", "android-tv")
    private var scene: ImageComposeScene? = null
    private val hands = Hands(loop) { scene!! }

    @AfterTest
    fun stop() {
        scene?.close()
        elsewhere.cancel()
        storage.close()
    }

    private fun until(isSo: () -> Boolean) = assertTrue(comes({ hands.frames(1) }, isSo), "${storage.said()}")

    private fun <T> Deferred<T>.seen(): T {
        until { isCompleted }
        return runBlocking { await() }
    }

    private fun texts() = hands.nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }

    private fun fill(field: StringResource, text: String) {
        val said = hands.said(field)
        val node = hands.nodes().single { SemanticsActions.SetText in it.config && it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains(said) }
        checkNotNull(node.config[SemanticsActions.SetText].action)(AnnotatedString(text))
        hands.frames()
    }

    /** To another app, which shows over this one, and back. */
    private fun away(meanwhile: () -> Unit = {}) {
        departures.value++
        front.value = false
        hands.frames()
        meanwhile()
        front.value = true
        hands.frames()
    }

    @Test
    fun aVaultMadeOnAPhoneIsOnItsStorageAndHasATvWithoutAWordTyped() {
        val household = assertNotNull(phone.data.household)
        val viewers = phone.data.viewers
        scene = ImageComposeScene(400, 1600, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                if (viewers.current.collectAsState().value != null) CompositionLocalProvider(LocalBackSteps provides BackSteps(), LocalDepartures provides departures) {
                    AppRootAt(phone.data, Modifier, AppPage.PEOPLE, offersProfiles = true)
                }
            }
        }
        phone.data.firstScreenShown()
        tv.data.firstScreenShown()

        hands.until(Res.string.settings_vault)
        hands.touch(Res.string.settings_vault)
        hands.until(Res.string.vault_new_start)
        hands.touch(Res.string.vault_new_start)
        hands.touch(Res.string.vault_new_show)
        hands.until("24. ")
        hands.touch(Res.string.vault_all_copy)
        hands.until(Res.string.vault_all_copied)
        val copied = assertNotNull(clipboard.held)
        assertNotNull(wordsPasted(copied))

        // To keep them.
        away()
        hands.until("24. ${copied.substringAfterLast(' ')}")
        hands.touch(Res.string.vault_all_kept)
        hands.until(Res.string.vault_storage_connect)
        // To find the code.
        away { clipboard.held = HouseholdOnServer.CODE }
        hands.touch(Res.string.vault_storage_connect)
        fill(Res.string.vault_storage_address, storage.origin)
        away()
        fill(Res.string.vault_storage_code, assertNotNull(clipboard.held))
        hands.touch(Res.string.vault_storage_next)
        hands.until(Res.string.vault_add_start)
        until { household.exchangeState.value == SyncState.UP_TO_DATE }
        runBlocking { assertEquals(storage.origin, household.storage()) }

        hands.touch(Res.string.vault_add_start)
        hands.touch(Res.string.vault_add_by_code)
        until { texts().any(SHORT_CODE::matches) }
        val code = texts().first(SHORT_CODE::matches).replace(" ", "")
        val guest = assertNotNull(tv.data.household)
        val met = assertIs<Meeting.Met>(elsewhere.async { guest.storages().meet(storage.origin, code, isInPlace = false) }.seen()).device
        hands.until(Res.string.vault_add_same, "Bedroom")
        assertTrue(met.code.chunked(3).joinToString(" ") in texts(), "both show the same")
        val joined = elsewhere.async { met.join() }
        hands.touch(Res.string.vault_code_yes)
        hands.until(Res.string.vault_add_done, "Bedroom")
        assertNull(joined.seen())
        runBlocking { assertEquals(VaultState.OPEN, guest.state()); assertEquals(storage.origin, guest.storage()) }
        until { guest.exchangeState.value == SyncState.UP_TO_DATE }
        assertEquals(listOf("Phone", "Bedroom"), runBlocking { guest.vault.await().members() }.filter { it.isActive }.map { it.name })
        // Nothing of the words is left on the screen, and what the user copied since is theirs.
        assertFalse(texts().any { text -> copied.split(' ').any { ". $it" in text } })
        assertEquals(HouseholdOnServer.CODE, clipboard.held)
    }

    private companion object {
        val SHORT_CODE = Regex("[0-9A-Z]{5} [0-9A-Z]{5}")
    }
}
