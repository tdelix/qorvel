package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_check_again
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_check_wrong
import io.github.zimbrel.qorvel.resources.vault_leave_ask
import io.github.zimbrel.qorvel.resources.vault_leave_go
import io.github.zimbrel.qorvel.resources.vault_leave_stay
import io.github.zimbrel.qorvel.resources.vault_new_failed
import io.github.zimbrel.qorvel.resources.vault_new_show
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_new_void
import io.github.zimbrel.qorvel.resources.vault_open
import io.github.zimbrel.qorvel.resources.vault_word_next
import io.github.zimbrel.qorvel.resources.vault_word_place
import io.github.zimbrel.qorvel.resources.vault_word_written
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** A vault made with a finger, or with the keys of a computer. Its words open nothing. */
@OptIn(ExperimentalComposeUiApi::class)
class NewVaultTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val departures = MutableStateFlow(0)
    private val prepared = mutableListOf<FakeWords>()
    private var gives: () -> ShownWords? = { FakeWords().also(prepared::add) }
    private var held by mutableStateOf(HeldVault(VaultState.NONE, null))
    private var made = 0
    private val making = NewVaultFlow(CoroutineScope(loop), { gives() }) { made++ }
    private val scene by lazy {
        ImageComposeScene(360, 1600, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides departures) { VaultPane(held, SyncState.STOPPED, null, making, onClose = {}) } }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun toTheWords() = hands.run {
        until(Res.string.vault_new_start)
        touch(Res.string.vault_new_start)
        touch(Res.string.vault_new_show)
        until(Res.string.vault_word_place, 1, 24)
    }

    private fun readAll() = hands.run {
        FakeStorages.WORDS.forEachIndexed { index, word ->
            assertTrue(shows(word) && shows(Res.string.vault_word_place, index + 1, 24))
            touch(if (index < 23) Res.string.vault_word_next else Res.string.vault_word_written)
        }
    }

    private fun typeBack() = hands.run {
        prepared.last().asked.forEach { place ->
            until(Res.string.vault_check_ask, place)
            type(FakeStorages.WORDS[place - 1])
        }
    }

    private fun back() {
        assertTrue(steps.back())
        hands.frames()
    }

    @Test
    fun aVaultIsMadeOnceThreeWordsAreTypedBack() {
        toTheWords()
        readAll()
        assertNull(prepared.single().typed)
        typeBack()
        hands.until(Res.string.vault_open)
        assertEquals(1, made)
        assertTrue(prepared.single().isClosed)
        assertFalse(hands.shows(Res.string.vault_new_start))
        held = HeldVault(VaultState.OPEN, null)
        hands.until(Res.string.vault_open)
        assertFalse(steps.isOpen)
    }

    @Test
    fun aWrongWordHasOthersAskedFor() {
        toTheWords()
        readAll()
        hands.type("zoo")
        hands.type("zoo")
        hands.type("zoo")
        hands.until(Res.string.vault_check_wrong)
        assertEquals(0, made)
        typeBack()
        assertEquals(1, made)
    }

    /** Whoever comes back may be somebody else: neither a word nor what was typed of one is there any more, and nothing can be made of them. */
    @Test
    fun theAppIsLeftWithoutTheWords() {
        toTheWords()
        departures.value++
        hands.until(Res.string.vault_new_void)
        assertTrue(prepared.single().isClosed)
        assertFalse(hands.shows(FakeStorages.WORDS[0]))
        hands.touch(Res.string.vault_new_show)
        readAll()
        hands.touch("Z")
        departures.value++
        hands.until(Res.string.vault_new_void)
        assertTrue(prepared.all { it.isClosed })
        assertEquals(2, prepared.size)
        assertEquals(0, made)
    }

    /** It is made, whoever still looks: what is on the paper opens it. */
    @Test
    fun aVaultThatWasBeingMadeAsTheAppIsLeftIsTold() {
        toTheWords()
        readAll()
        val gate = CompletableDeferred<Unit>().also { prepared.single().gate = it }
        typeBack()
        departures.value++
        hands.frames()
        gate.complete(Unit)
        hands.until(Res.string.vault_open)
        assertEquals(1, made)
    }

    @Test
    fun backAsksBeforeTheWordsAreLost() {
        toTheWords()
        hands.touch(Res.string.vault_word_next)
        back()
        hands.until(Res.string.vault_word_place, 1, 24)
        back()
        hands.until(Res.string.vault_leave_ask)
        hands.touch(Res.string.vault_leave_stay)
        hands.until(FakeStorages.WORDS[0])
        back()
        hands.touch(Res.string.vault_leave_go)
        hands.until(Res.string.vault_new_void)
        assertTrue(prepared.single().isClosed)
        back()
        hands.until(Res.string.vault_new_start)
        assertFalse(steps.isOpen)
    }

    @Test
    fun theWordsAreLookedAtAgainAndOthersAskedForThen() {
        toTheWords()
        readAll()
        val asked = prepared.single().asked
        hands.touch(Res.string.vault_check_again)
        hands.until(Res.string.vault_word_place, 1, 24)
        assertNotEquals(asked, prepared.single().asked)
    }

    @Test
    fun theKeysOfAComputerTypeTheWordsBack() {
        toTheWords()
        readAll()
        prepared.single().asked.forEach { place ->
            hands.until(Res.string.vault_check_ask, place)
            FakeStorages.WORDS[place - 1].forEach { hands.press(Key.Unknown, it) }
            hands.press(Key.Enter)
        }
        hands.until(Res.string.vault_open)
        assertEquals(1, made)
    }

    @Test
    fun nothingIsShownWhereNoneCanBeMade() {
        gives = { null }
        hands.until(Res.string.vault_new_start)
        hands.touch(Res.string.vault_new_start)
        hands.touch(Res.string.vault_new_show)
        hands.until(Res.string.vault_new_failed)
        assertEquals(0, made)
    }
}
