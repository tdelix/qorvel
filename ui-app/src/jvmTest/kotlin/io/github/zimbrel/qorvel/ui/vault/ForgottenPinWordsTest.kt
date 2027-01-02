package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_save
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.pin_ask_of
import io.github.zimbrel.qorvel.resources.pin_forgotten
import io.github.zimbrel.qorvel.resources.pin_forgotten_erase
import io.github.zimbrel.qorvel.resources.pin_forgotten_words
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_title
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_use
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_wrong
import io.github.zimbrel.qorvel.resources.pin_new_of
import io.github.zimbrel.qorvel.resources.pin_ok
import io.github.zimbrel.qorvel.resources.pin_wait
import io.github.zimbrel.qorvel.resources.profiles_pin_saved
import io.github.zimbrel.qorvel.resources.vault_words_not_pasted
import io.github.zimbrel.qorvel.resources.vault_words_paste
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TestRule

/** The forgotten PIN of the only adult, as a child's profile is in use, with a vault of its own that nobody else has. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class ForgottenPinWordsTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val departures = MutableStateFlow(0)
    private val time = TestTimeSource()
    private val began = time.markNow()
    private val clipboard = FakeClipboard()
    private var support: TestAppData? = null
    private var scene: ImageComposeScene? = null
    private val hands = Hands(loop) { scene!! }
    private val viewers get() = support!!.data.viewers
    private lateinit var adult: String
    private lateinit var child: String
    private lateinit var words: String
    private var isAsked by mutableStateOf(true)
    private var opened: PinPass? = null

    @AfterTest
    fun stop() {
        scene?.close()
        support?.close()
    }

    private fun open(hasVault: Boolean = true) {
        val support = TestAppData(seenInHousehold = { DeviceDescription("Phone", "android") }, elapsed = { began.elapsedNow() }, clipboard = clipboard, screens = CoroutineScope(loop)).also { this.support = it }
        runBlocking {
            support.data.database.await()
            adult = viewers.current.first { it != null }!!.profile.id
            assertTrue(viewers.source.create("Child", pin(CHILDS), null).await().isMade)
            child = viewers.all.first { all -> all.any { it.isChild } }.single { it.isChild }.id
            val its = checkNotNull(viewers.createPin(pin(FORMER)).await())
            if (hasVault) support.data.household!!.prepare(listOf(its)) { true }!!.use {
                words = it.words.joinToString(" ")
                assertEquals(WordsCheck.MADE, it.confirmKept())
            }
            assertTrue(viewers.use(child).await())
        }
        val asked = viewers.pin(adult)
        scene = ImageComposeScene(400, 1600, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalDepartures provides departures) { if (isAsked) PinSheet(asked, onRight = { opened = it }, onCancel = { isAsked = false }, whose = "Parents") } }
        }
        hands.until(Res.string.pin_ask_of, "Parents")
        hands.touch(Res.string.pin_forgotten)
    }

    private fun pin(digits: String) = checkNotNull(Pin.of(digits))

    private fun opens(id: String, digits: String) = runBlocking { viewers.pin(id).attempt(pin(digits)) is PinAttempt.Right }

    private fun toTheWords() {
        hands.until(Res.string.pin_forgotten_words)
        hands.touch(Res.string.pin_forgotten_words_use)
        hands.until(Res.string.vault_words_paste)
    }

    private fun paste(text: String) {
        clipboard.held = text
        hands.touch(Res.string.vault_words_paste)
    }

    /** Twice, as it is asked for. */
    private fun giveNewPin(digits: String) {
        hands.nodes().filter { SemanticsActions.SetText in it.config }.also { assertEquals(2, it.size) }.forEach { checkNotNull(it.config[SemanticsActions.SetText].action)(AnnotatedString(digits)) }
        hands.frames()
        hands.touch(Res.string.ask_save)
    }

    @Test
    fun theWordsGiveThatProfileAloneAnotherPinThatIsToBeTyped() {
        open()
        assertFalse(hands.shows(Res.string.pin_forgotten_erase))
        toTheWords()
        assertTrue(support!!.data.household!!.isOnScreen.value, "no picture is taken of what is under it")
        paste(words)
        hands.until(Res.string.pin_new_of, "Parents")
        assertFalse(support!!.data.household!!.isOnScreen.value)
        giveNewPin(NEW)
        hands.until(Res.string.profiles_pin_saved)
        assertNull(opened, "the words open nothing")
        assertEquals(child, viewers.current.value?.profile?.id)
        assertTrue(opens(child, CHILDS))
        assertFalse(opens(adult, FORMER))

        hands.touch(Res.string.guide_close)
        hands.until(Res.string.pin_ask_of, "Parents")
        hands.fill(NEW)
        hands.touch(Res.string.pin_ok)
        assertTrue(comes({ hands.frames(1) }) { opened != null })
        assertEquals(adult, opened?.profileId)
    }

    @Test
    fun wrongWordsGiveNothingThenWaitLongerAndLonger() {
        open()
        toTheWords()
        paste("abandon zoo")
        hands.until(Res.string.vault_words_not_pasted)
        // Those of nobody, and those of the vault but for two that changed places: nothing tells which.
        val swapped = words.split(" ").let { listOf(it[1], it[0]) + it.drop(2) }.takeIf { it.joinToString(" ") != words } ?: FakeStorages.WORDS
        listOf(FakeStorages.WORDS, swapped, FakeStorages.WORDS, FakeStorages.WORDS).forEach {
            paste(it.joinToString(" "))
            hands.until(Res.string.pin_forgotten_words_wrong)
        }
        paste(FakeStorages.WORDS.joinToString(" "))
        hands.until(Res.string.pin_wait, 1)
        // Nor are the right ones looked at meanwhile.
        paste(words)
        hands.frames(60)
        hands.until(Res.string.pin_wait, 1)
        assertFalse(hands.shows(Res.string.pin_new_of, "Parents"))
        assertTrue(opens(adult, FORMER))
        time += 1.minutes
        paste(words)
        hands.until(Res.string.pin_new_of, "Parents")
    }

    /** Whoever comes back may be the child. */
    @Test
    fun theyGoWithTheApp() {
        open()
        toTheWords()
        hands.type("zoo")
        departures.value++
        hands.frames()
        assertFalse(isAsked)
        assertFalse(hands.shows(Res.string.pin_forgotten_words_title))
        assertFalse(support!!.data.household!!.isOnScreen.value)
        isAsked = true
        hands.until(Res.string.pin_ask_of, "Parents")
        assertFalse(hands.shows(Res.string.pin_forgotten_words_title))
    }

    /** The PIN that they were about to give as well. */
    @Test
    fun whatTheyGaveGoesWithTheApp() {
        open()
        toTheWords()
        paste(words)
        hands.until(Res.string.pin_new_of, "Parents")
        departures.value++
        hands.frames()
        assertFalse(hands.shows(Res.string.pin_new_of, "Parents"))
        assertTrue(opens(adult, FORMER))
    }

    @Test
    fun withoutAVaultTheDataIsLeftToErase() {
        open(hasVault = false)
        hands.until(Res.string.pin_forgotten_erase)
        assertFalse(hands.shows(Res.string.pin_forgotten_words_use))
    }

    private companion object {
        const val FORMER = "2468"
        const val CHILDS = "1379"
        const val NEW = "8642"
    }
}
