package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.CopyableWords
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_all_about
import io.github.zimbrel.qorvel.resources.vault_all_copied
import io.github.zimbrel.qorvel.resources.vault_all_copy
import io.github.zimbrel.qorvel.resources.vault_all_kept
import io.github.zimbrel.qorvel.resources.vault_all_not_copied
import io.github.zimbrel.qorvel.resources.vault_all_others
import io.github.zimbrel.qorvel.resources.vault_all_void
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_leave_ask
import io.github.zimbrel.qorvel.resources.vault_leave_go
import io.github.zimbrel.qorvel.resources.vault_leave_stay
import io.github.zimbrel.qorvel.resources.vault_new_failed
import io.github.zimbrel.qorvel.resources.vault_new_loss
import io.github.zimbrel.qorvel.resources.vault_new_show
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_new_storage
import io.github.zimbrel.qorvel.resources.vault_open
import io.github.zimbrel.qorvel.resources.vault_open_next
import io.github.zimbrel.qorvel.resources.vault_storage_about
import io.github.zimbrel.qorvel.resources.vault_storage_about_fresh
import io.github.zimbrel.qorvel.resources.vault_storage_at
import io.github.zimbrel.qorvel.resources.vault_storage_code_refused
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_next
import io.github.zimbrel.qorvel.resources.vault_words_again
import io.github.zimbrel.qorvel.tv.vault.KeptKeys
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalSecretClipboard
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.rules.TestRule

/** A vault made with a finger, whose words are copied and never typed back. They open nothing. */
@OptIn(ExperimentalComposeUiApi::class)
class NewVaultTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val prepared = mutableListOf<FakeWords>()
    private var gives: () -> CopyableWords? = { FakeWords().also(prepared::add) }
    private var held by mutableStateOf(HeldVault(VaultState.NONE, null))
    private val time = TestTimeSource()
    private val began = time.markNow()
    private val storages = FakeStorages().apply { devices = emptyList() }
    private val clipboard = FakeClipboard()
    private val front = MutableStateFlow(true)
    private val scope = CoroutineScope(loop)
    private val visit = QorveLisit("fictive", scope, front, { began.elapsedNow() }, CopiedWords(scope, clipboard, front) { began.elapsedNow() }) { _, _ -> gives() }
    private val scene by lazy {
        ImageComposeScene(360, 1600, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalBackSteps provides steps, LocalSecretClipboard provides clipboard) { VaultPane(held, SyncState.STOPPED, visit.flow, visit.making, onClose = {}) } }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() {
        visit.close()
        scene.close()
    }

    private fun toTheWords() = hands.run {
        until(Res.string.vault_new_start)
        touch(Res.string.vault_new_start)
        until(Res.string.vault_new_storage)
        touch(Res.string.vault_new_show)
        until(Res.string.vault_all_about)
    }

    private fun confirm() = hands.touch(Res.string.vault_all_kept)

    private fun words() = FakeStorages.WORDS.joinToString(" ")

    /** In another app for [time], which hides the clipboard. */
    private fun leaveFor(time: Duration) {
        front.value = false
        clipboard.isHidden = true
        hands.frames()
        assertTrue(visit.isAway)
        this.time += time
        clipboard.isHidden = false
        front.value = true
        visit.back()
        hands.frames()
    }

    private fun back() {
        assertTrue(steps.back())
        hands.frames()
    }

    @Test
    fun allTheWordsShowAndTheVaultIsMadeWithoutTypingAny() {
        toTheWords()
        FakeStorages.WORDS.forEachIndexed { index, word -> assertTrue(hands.shows("${index + 1}. $word")) }
        assertTrue(hands.shows(Res.string.vault_new_loss))
        confirm()
        hands.until(Res.string.vault_open)
        assertEquals(1, made())
        assertTrue(prepared.single().isClosed)
        assertFalse(hands.shows(Res.string.vault_new_start))
        held = HeldVault(VaultState.OPEN, null)
        hands.until(Res.string.vault_open_next)
        assertFalse(steps.isOpen)
    }

    private fun made() = visit.changes

    @Test
    fun theWordsAreCopiedInTheirOrderThenTakenOutOfTheClipboard() {
        toTheWords()
        assertTrue(hands.shows(Res.string.vault_all_others))
        assertNull(clipboard.held)
        hands.touch(Res.string.vault_all_copy)
        hands.until(Res.string.vault_all_copied)
        assertEquals(words(), clipboard.held)
        time += CopiedWords.LONGEST - 1.seconds
        settle()
        assertEquals(words(), clipboard.held)
        time += 1.seconds
        assertTrue(comes({ hands.frames(1) }) { clipboard.held == null })
    }

    private fun settle() {
        Thread.sleep(CopiedWords.LOOK_EVERY.inWholeMilliseconds + 500)
        hands.frames()
    }

    @Test
    fun aRefusedCopyIsToldAndPaperIsEnough() {
        clipboard.refuses = true
        toTheWords()
        hands.touch(Res.string.vault_all_copy)
        hands.until(Res.string.vault_all_not_copied)
        confirm()
        hands.until(Res.string.vault_open)
    }

    /** Whatever the user put there since is theirs. */
    @Test
    fun whatTheUserCopiedSinceStays() {
        toTheWords()
        hands.touch(Res.string.vault_all_copy)
        clipboard.held = "something else"
        time += CopiedWords.LONGEST
        settle()
        assertEquals("something else", clipboard.held)
        back()
        hands.touch(Res.string.vault_leave_go)
        hands.until(Res.string.vault_all_void)
        assertEquals("something else", clipboard.held)
    }

    /** Behind the password manager nothing tells what is there: it is looked at on the way back. */
    @Test
    fun theCopyIsTakenOutOnceTheAppIsBack() {
        toTheWords()
        hands.touch(Res.string.vault_all_copy)
        front.value = false
        clipboard.isHidden = true
        hands.frames()
        time += 3.minutes
        settle()
        assertEquals(words(), clipboard.held)
        clipboard.isHidden = false
        front.value = true
        visit.back()
        assertTrue(comes({ hands.frames(1) }) { clipboard.held == null })
        assertTrue(hands.shows("1. ${FakeStorages.WORDS[0]}"))
    }

    @Test
    fun wordsThatAreGivenUpAreTakenOutAtOnce() {
        toTheWords()
        hands.touch(Res.string.vault_all_copy)
        back()
        hands.touch(Res.string.vault_leave_go)
        hands.until(Res.string.vault_all_void)
        assertNull(clipboard.held)
    }

    /** "They are saved" may be said before they are pasted, and no screen has them again: neither the page that is left nor the storage takes the copy with it. */
    @Test
    fun theCopyOutlivesThePageOnceTheVaultIsMade() {
        makeForAStorage(copies = true)
        connect()
        hands.until(Res.string.vault_storage_at, "coffre.example.org")
        assertEquals(words(), clipboard.held)
        visit.close()
        hands.frames()
        assertEquals(words(), clipboard.held)
        time += CopiedWords.LONGEST
        assertTrue(comes({ hands.frames(1) }) { clipboard.held == null })
    }

    @Test
    fun wordsWhosePageIsLeftAreTakenOutAtOnce() {
        toTheWords()
        hands.touch(Res.string.vault_all_copy)
        assertEquals(words(), clipboard.held)
        visit.close()
        assertTrue(comes({ hands.frames(1) }) { clipboard.held == null })
    }

    /** The page is gone as the clipboard is being written: what is there is taken out all the same. */
    @Test
    fun aCopyThatEndsAfterItsPageIsTakenOut() {
        toTheWords()
        val gate = CompletableDeferred<Unit>().also { clipboard.gate = it }
        hands.touch(Res.string.vault_all_copy)
        visit.close()
        hands.frames()
        gate.complete(Unit)
        assertTrue(comes({ hands.frames(1) }) { clipboard.puts == 1 && clipboard.held == null })
    }

    /** Each time away is short enough; all of them are not, nor is a window that stays open. */
    @Test
    fun theWordsAreGoneHalfAnHourAfterTheyShowed() {
        toTheWords()
        repeat(3) { leaveFor(9.minutes) }
        assertTrue(hands.shows("1. ${FakeStorages.WORDS[0]}"))
        time += 3.minutes
        assertTrue(comes({ hands.frames(1) }) { prepared.single().isClosed })
        hands.until(Res.string.vault_all_void)
    }

    private fun loadStorages() {
        scope.launch { visit.open({ storages }, { null }) }
        hands.frames()
    }

    /** A vault was made, and its page says that it is there. */
    private fun makeForAStorage(copies: Boolean = false) {
        loadStorages()
        toTheWords()
        if (copies) hands.touch(Res.string.vault_all_copy)
        confirm()
        held = HeldVault(VaultState.OPEN, null)
        hands.until(Res.string.vault_storage_about_fresh)
        assertFalse(prepared.single().keys.isClosed)
    }

    private fun connect() = hands.run {
        touch(Res.string.vault_storage_connect)
        fillIn()
        touch(Res.string.vault_storage_next)
    }

    private fun fillIn() {
        visit.flow!!.address.setTextAndPlaceCursorAtEnd("coffre.example.org")
        visit.flow!!.code.setTextAndPlaceCursorAtEnd("fictive-code")
        hands.frames()
    }

    private fun assertTheWordsAreAskedFor() {
        hands.until(Res.string.vault_storage_about)
        assertTrue(prepared.single().keys.isClosed)
        connect()
        hands.until(Res.string.vault_check_ask, 1)
        assertEquals(emptyList(), storages.connections)
    }

    @Test
    fun aVaultThatWasJustMadeGoesOnAStorageWithoutItsWords() {
        makeForAStorage()
        storages.puts += PutOutcome.CodeRefused
        connect()
        hands.until(Res.string.vault_storage_code_refused)
        assertFalse(prepared.single().keys.isClosed)
        hands.touch(Res.string.vault_storage_next)
        hands.until(Res.string.vault_storage_at, "coffre.example.org")
        assertEquals(List(2) { listOf("https://coffre.example.org", "fictive-code") }, storages.connections)
        assertTrue(prepared.single().keys.isClosed)
    }

    /** The words are in a password manager, and the creation code in yet another app. */
    @Test
    fun theVaultGoesOnAStorageThoughTheAppWasLeftOnTheWay() {
        loadStorages()
        toTheWords()
        hands.touch(Res.string.vault_all_copy)
        leaveFor(4.minutes)
        assertTrue(hands.shows("24. ${FakeStorages.WORDS[23]}"))
        assertFalse(prepared.single().isClosed)
        confirm()
        held = HeldVault(VaultState.OPEN, null)
        hands.until(Res.string.vault_storage_about_fresh)
        leaveFor(1.minutes)
        hands.touch(Res.string.vault_storage_connect)
        fillIn()
        leaveFor(4.minutes)
        assertEquals("fictive-code", "${visit.flow!!.code.text}")
        hands.touch(Res.string.vault_storage_next)
        hands.until(Res.string.vault_storage_at, "coffre.example.org")
        assertEquals(listOf(listOf("https://coffre.example.org", "fictive-code")), storages.connections)
        assertTrue(prepared.single().keys.isClosed)
    }

    /** From the making of the vault on, however short each time away is. */
    @Test
    fun theWordsAreAskedForOnceTheAppWasLeftForTooLong() {
        makeForAStorage()
        leaveFor(5.minutes)
        assertFalse(prepared.single().keys.isClosed)
        leaveFor(5.minutes)
        assertTheWordsAreAskedFor()
    }

    @Test
    fun whoeverComesBackTooLateToTheAddressIsToldThatTheWordsAreNeeded() {
        makeForAStorage()
        hands.touch(Res.string.vault_storage_connect)
        fillIn()
        assertFalse(hands.shows(Res.string.vault_words_again))
        leaveFor(QorveLisit.LONGEST)
        hands.until(Res.string.vault_words_again)
        assertTrue(prepared.single().keys.isClosed)
        assertEquals("", "${visit.flow!!.code.text}")
    }

    /** It is about to be joined in the place of the one that is here, which the PIN of an adult is asked for. */
    @Test
    fun aVaultThatIsOnTheStorageAlreadyIsOnItsWayHere() {
        val storages = FakeStorages().apply {
            devices = emptyList()
            puts += PutOutcome.Exists
        }
        val flow = StorageFlow(CoroutineScope(Dispatchers.Unconfined), storages) { }
        flow.start(StorageGoal.CONNECT, "https://coffre.example.org")
        flow.code.setTextAndPlaceCursorAtEnd("fictive-code")
        flow.next()
        assertFalse(flow.isEntering, "it goes there")
        FakeStorages.WORDS.forEach(flow::choose)
        assertNotNull(flow.found)
        assertTrue(flow.isEntering)
        flow.close()
        assertFalse(flow.isEntering)
        flow.start(StorageGoal.RETURN, "https://coffre.example.org")
        assertTrue(flow.isEntering)
        flow.close()
    }

    /** Whatever a try that failed had said of the host, the last word is that it stays. */
    @Test
    fun aHostThatIsKeptIsNotTakenOutByTheNextTry() {
        val storages = FakeStorages().apply { outcome = RestoreOutcome.DAMAGED }
        val flow = StorageFlow(CoroutineScope(Dispatchers.Unconfined), storages) { }
        val host = storages.devices[1]
        fun look() {
            flow.start(StorageGoal.RETURN, "https://coffre.example.org")
            flow.next()
            FakeStorages.WORDS.forEach(flow::choose)
            assertNotNull(flow.found)
        }
        look()
        flow.answer(host, isKept = false)
        flow.join()
        assertEquals(setOf(host.id), storages.without)
        flow.close()
        look()
        assertEquals(setOf(host.id), flow.places.without, "it is proposed again")
        flow.close()
        flow.settleHost(VaultMember(host.id, host.name, host.platform, isActive = true, isThisOne = false, addedBy = null), isToLeave = false)
        look()
        assertEquals(emptySet(), flow.places.without)
        flow.close()
    }

    @Test
    fun theWordsAreAskedForOnceTheAddressWasLeft() {
        makeForAStorage()
        hands.touch(Res.string.vault_storage_connect)
        back()
        assertTheWordsAreAskedFor()
    }

    @Test
    fun theWordsAreAskedForOnceTheirTimeIsOver() {
        makeForAStorage()
        time += KeptKeys.LONGEST
        connect()
        hands.until(Res.string.vault_words_again)
        assertTrue(prepared.single().keys.isClosed)
        hands.touch(Res.string.vault_storage_next)
        hands.until(Res.string.vault_check_ask, 1)
        assertEquals(emptyList(), storages.connections)
    }

    @Test
    fun theWordsAreAskedForWhenTheVaultIsAnotherOne() {
        makeForAStorage()
        storages.puts += PutOutcome.OtherWords
        connect()
        hands.until(Res.string.vault_words_again)
        hands.touch(Res.string.vault_storage_next)
        hands.until(Res.string.vault_check_ask, 1)
        assertTrue(prepared.single().keys.isClosed)
    }

    /** Its time is over though nobody comes back: nothing waits in memory for whoever finds the device. */
    @Test
    fun theWordsAreGoneOnceTheAppWasLeftForTooLong() {
        toTheWords()
        hands.touch(Res.string.vault_all_copy)
        leaveFor(QorveLisit.LONGEST - 1.seconds)
        assertTrue(hands.shows("1. ${FakeStorages.WORDS[0]}"))
        front.value = false
        hands.frames()
        time += QorveLisit.LONGEST
        assertTrue(comes({ hands.frames(1) }) { prepared.single().isClosed })
        hands.until(Res.string.vault_all_void)
        assertFalse(hands.shows("1. ${FakeStorages.WORDS[0]}"))
        assertEquals(0, made())
    }

    /** It is made, whoever still looks: what is in the password manager opens it. */
    @Test
    fun aVaultThatWasBeingMadeAsTheWordsAreForgottenIsTold() {
        toTheWords()
        val gate = CompletableDeferred<Unit>().also { prepared.single().gate = it }
        confirm()
        assertTrue(hands.shows(Res.string.vault_backup_busy))
        assertFalse(hands.shows(Res.string.vault_all_kept))
        leaveFor(QorveLisit.LONGEST)
        // Nothing tells yet that they are worth nothing.
        assertTrue(prepared.single().isClosed)
        assertTrue(hands.shows(Res.string.vault_backup_busy))
        assertFalse(hands.shows(Res.string.vault_all_void))
        assertFalse(hands.shows(Res.string.vault_all_copy))
        gate.complete(Unit)
        hands.until(Res.string.vault_open)
        assertEquals(1, made())
        assertFalse(visit.kept.areHere)
    }

    @Test
    fun wordsThatWereForgottenAreWorthNothingOnceTheVaultIsRefused() {
        toTheWords()
        hands.touch(Res.string.vault_all_copy)
        val gate = CompletableDeferred<Unit>().also { prepared.single().gate = it }
        prepared.single().isRefused = true
        confirm()
        visit.forget()
        hands.frames()
        assertFalse(hands.shows(Res.string.vault_all_void))
        assertEquals(words(), clipboard.held)
        gate.complete(Unit)
        hands.until(Res.string.vault_all_void)
        assertTrue(comes({ hands.frames(1) }) { clipboard.held == null })
        assertEquals(0, made())
    }

    /** Their time ends as the vault is being made: it is made of them, and what they give goes on to the storage. */
    @Test
    fun theHalfHourOfTheWordsWaitsForTheVault() {
        toTheWords()
        val gate = CompletableDeferred<Unit>().also { prepared.single().gate = it }
        confirm()
        time += NewVaultFlow.LONGEST
        settle()
        visit.back()
        hands.frames()
        assertFalse(prepared.single().isClosed)
        assertTrue(hands.shows(Res.string.vault_backup_busy))
        assertFalse(hands.shows(Res.string.vault_all_void))
        gate.complete(Unit)
        hands.until(Res.string.vault_open)
        assertEquals(1, made())
        assertTrue(visit.kept.areHere)
    }

    @Test
    fun backAsksBeforeTheWordsAreLost() {
        toTheWords()
        back()
        hands.until(Res.string.vault_leave_ask)
        hands.touch(Res.string.vault_leave_stay)
        hands.until("1. ${FakeStorages.WORDS[0]}")
        back()
        hands.touch(Res.string.vault_leave_go)
        hands.until(Res.string.vault_all_void)
        assertTrue(prepared.single().isClosed)
        back()
        hands.until(Res.string.vault_new_start)
        assertFalse(steps.isOpen)
    }

    @Test
    fun aVaultThatIsRefusedIsTold() {
        toTheWords()
        prepared.single().isRefused = true
        confirm()
        hands.until(Res.string.vault_new_failed)
        assertTrue(prepared.single().isClosed)
        assertEquals(0, made())
    }

    /** The process ended meanwhile: what is in the password manager is to be deleted. */
    @Test
    fun wordsOfAFormerLaunchAreSaidToBeWorthNothing() {
        hands.until(Res.string.vault_new_start)
        assertFalse(hands.shows(Res.string.vault_all_void))
        visit.making.tellLost()
        hands.until(Res.string.vault_all_void)
        hands.touch(Res.string.vault_new_start)
        hands.until(Res.string.vault_all_void)
    }

    @Test
    fun nothingIsShownWhereNoneCanBeMade() {
        gives = { null }
        hands.until(Res.string.vault_new_start)
        hands.touch(Res.string.vault_new_start)
        hands.touch(Res.string.vault_new_show)
        hands.until(Res.string.vault_new_failed)
        assertEquals(0, made())
    }
}
