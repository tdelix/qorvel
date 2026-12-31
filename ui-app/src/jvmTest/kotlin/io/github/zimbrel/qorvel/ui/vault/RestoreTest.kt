package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.resources.vault_backup_choose
import io.github.zimbrel.qorvel.resources.vault_backup_own
import io.github.zimbrel.qorvel.resources.vault_device_put_back
import io.github.zimbrel.qorvel.resources.vault_device_put_back_yes
import io.github.zimbrel.qorvel.resources.vault_file_damaged
import io.github.zimbrel.qorvel.resources.vault_files_empty
import io.github.zimbrel.qorvel.resources.vault_folder_refused
import io.github.zimbrel.qorvel.resources.vault_leave_go
import io.github.zimbrel.qorvel.resources.vault_leave_stay
import io.github.zimbrel.qorvel.resources.vault_open
import io.github.zimbrel.qorvel.resources.vault_restore_about
import io.github.zimbrel.qorvel.resources.vault_restore_folder_ask
import io.github.zimbrel.qorvel.resources.vault_restore_folder_yes
import io.github.zimbrel.qorvel.resources.vault_restore_go
import io.github.zimbrel.qorvel.resources.vault_restore_in_place
import io.github.zimbrel.qorvel.resources.vault_restore_kept
import io.github.zimbrel.qorvel.resources.vault_restore_known_device
import io.github.zimbrel.qorvel.resources.vault_restore_leave_ask
import io.github.zimbrel.qorvel.resources.vault_restore_removed
import io.github.zimbrel.qorvel.resources.vault_unreadable
import io.github.zimbrel.qorvel.resources.vault_unreadable_start
import io.github.zimbrel.qorvel.resources.vault_words_forgotten
import io.github.zimbrel.qorvel.resources.vault_words_not_pasted
import io.github.zimbrel.qorvel.resources.vault_words_paste
import io.github.zimbrel.qorvel.resources.vault_words_try
import io.github.zimbrel.qorvel.resources.vault_words_wrong
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalSecretClipboard
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TestRule

/** A vault taken back from a backup with a finger. Its words open nothing. */
@OptIn(ExperimentalComposeUiApi::class)
class RestoreTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val clipboard = FakeClipboard()
    private val restores = FakeRestores()
    private var held by mutableStateOf(HeldVault(VaultState.NONE, null))
    private var isChild = false
    private val flow = RestoreFlow(CoroutineScope(loop), restores) { held = HeldVault(VaultState.OPEN, null) }
    private val making = NewVaultFlow(CoroutineScope(loop), { null }) {}
    private val scene by lazy {
        ImageComposeScene(360, 2000, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalBackSteps provides steps, LocalSecretClipboard provides clipboard) {
                    VaultPane(held, SyncState.STOPPED, null, making, onClose = {}, isChild = isChild, restoring = flow)
                }
            }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun Hands.toTheFiles() {
        until(Res.string.vault_restore_go)
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_files_empty)
        touch(Res.string.vault_backup_choose)
        until(FakeRestores.FILES[0].name)
    }

    /** The line of a file says when it was written, then its name. */
    private fun Hands.choose(place: Int = 0) = touch(nodes().map { it.says() }.first { FakeRestores.FILES[place].name in it })

    private fun Hands.typeAll() = FakeStorages.WORDS.forEach { type(it) }

    private fun back() {
        assertTrue(steps.back())
        hands.frames()
    }

    @Test
    fun theVaultIsBackWithItsFileAndIts24Words() = hands.run {
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_restore_about)
        assertEquals(listOf(FakeRestores.FILES[0].name to FakeStorages.WORDS.joinToString(" ")), restores.reads.toList())
        assertNull(restores.without, "nothing is written before the devices are looked at")
        // Nobody keeps a place that was not given.
        touch("Chambre · fire-tv, ${said(Res.string.vault_restore_kept)}")
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_restore_folder_ask, "/media/key")
        assertEquals(setOf("a1"), restores.without)
        assertEquals(false, restores.isInPlace)
        assertEquals(1, restores.closed)
        touch(Res.string.vault_restore_folder_yes)
        until(Res.string.vault_open)
    }

    /** The yes was for one that is out already, and says nothing of whoever let it in being taken out since. */
    @Test
    fun whatIsNewOfAKeptDeviceIsAskedBeforeAnythingIsRestored() = hands.run {
        restores.returning = setOf("b2")
        restores.members = listOf(VaultMember("a1", "Salon", "android-tv", isActive = true, isThisOne = false, addedBy = null), VaultMember("b2", "Chambre", "fire-tv", isActive = true, isThisOne = false, addedBy = "a1"))
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_restore_about)
        touch("Chambre · fire-tv, ${said(Res.string.vault_restore_kept)}")
        until(Res.string.vault_device_put_back, "Chambre")
        touch(Res.string.vault_device_put_back_yes)
        touch("Salon · android-tv, ${said(Res.string.vault_restore_kept)}")
        touch("Salon · android-tv, ${said(Res.string.vault_restore_removed)}")
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_device_put_back, "Chambre")
        assertNull(restores.without, "nothing is restored before the answer")
        touch(Res.string.vault_device_put_back_yes)
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_restore_folder_ask, "/media/key")
        assertEquals(setOf("a1") to mapOf("b2" to setOf(Doubt.RETURNING, Doubt.GUEST)), restores.without to restores.confirmed)
    }

    @Test
    fun theBackupsStayWhereTheyGoUnlessTheFolderTakesThem() = hands.run {
        restores.takesBackups = false
        toTheFiles()
        choose()
        typeAll()
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_restore_folder_ask, "/media/key")
        touch(Res.string.vault_restore_folder_yes)
        until(Res.string.vault_folder_refused)
        back()
        until(Res.string.vault_open)
        assertEquals(BackupPlace.Own, restores.folders.at)
    }

    @Test
    fun wrongWordsAreShownAndThoseOfAnotherFileStay() = hands.run {
        restores.refusal = Opening.WrongWords
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_words_wrong)
        restores.refusal = Opening.Refused(Res.string.vault_file_damaged)
        touch(Res.string.vault_words_try)
        until(Res.string.vault_file_damaged)
        restores.refusal = null
        choose(1)
        until(Res.string.vault_restore_about)
        assertEquals(FakeRestores.FILES[1].name, restores.reads.last().first)
    }

    @Test
    fun whyNothingIsRestoredIsSaid() = hands.run {
        restores.outcome = RestoreOutcome.KNOWN_DEVICE
        toTheFiles()
        choose()
        typeAll()
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_restore_known_device)
        assertEquals(VaultState.NONE, held.state)
    }

    @Test
    fun aDeviceThatLostItsKeysIsToldBeforeItLeavesItsVault() = hands.run {
        held = HeldVault(VaultState.UNREADABLE, null)
        until(Res.string.vault_unreadable)
        touch(Res.string.vault_unreadable_start)
        until(Res.string.vault_files_empty)
        touch(Res.string.vault_backup_choose)
        choose()
        typeAll()
        until(Res.string.vault_restore_in_place)
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_restore_folder_ask, "/media/key")
        assertEquals(true, restores.isInPlace)
    }

    @Test
    fun backAsksBeforeTheWordsAreLost() = hands.run {
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_restore_about)
        back()
        until(Res.string.vault_restore_leave_ask)
        touch(Res.string.vault_leave_stay)
        until(Res.string.vault_restore_about)
        back()
        touch(Res.string.vault_leave_go)
        until(Res.string.vault_restore_go)
        assertFalse(shows(Res.string.vault_restore_about))
        assertEquals(1, restores.closed)
        assertNull(restores.without)
    }

    @Test
    fun theWordsArePastedAllAtOnce() = hands.run {
        toTheFiles()
        choose()
        clipboard.held = "nothing"
        touch(Res.string.vault_words_paste)
        until(Res.string.vault_words_not_pasted)
        clipboard.held = FakeStorages.WORDS.joinToString("  ")
        touch(Res.string.vault_words_paste)
        until(Res.string.vault_restore_about)
        assertEquals(FakeStorages.WORDS.joinToString(" "), restores.reads.single().second)
    }

    /** Neither the words nor the vault that they opened are there any more. */
    @Test
    fun theKeysAreGoneOnceTheyAreForgotten() = hands.run {
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_restore_about)
        flow.forget()
        until(Res.string.vault_words_forgotten)
        assertEquals(1, restores.closed)
        assertFalse(flow.words.isStarted)

        choose()
        type(FakeStorages.WORDS[0])
        flow.forget()
        until(Res.string.vault_words_forgotten)
        assertFalse(flow.words.isStarted)
    }

    @Test
    fun aVaultThatComesOnceItsWordsAreForgottenIsClosed() = hands.run {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        toTheFiles()
        choose()
        typeAll()
        flow.forget()
        frames()
        gate.complete(Unit)
        until(Res.string.vault_words_forgotten)
        assertEquals(1, restores.closed)
        assertFalse(shows(Res.string.vault_restore_about))
    }

    private suspend fun FakeRestores.goesTo(folder: String?) = if (folder == null) useOwn() else choose(folder)

    /** The backups go to a server that is off: a key is read all the same. */
    @Test
    fun aFolderThatNeverAnswersIsLeftForAnotherOne() = hands.run {
        restores.dead = "/dead"
        runBlocking { restores.goesTo("/dead") }
        until(Res.string.vault_restore_go)
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_backup_busy)
        touch(Res.string.vault_backup_choose)
        until(FakeRestores.FILES[0].name)
        runBlocking { restores.goesTo("/dead") }
        back()
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_backup_busy)
        touch(Res.string.vault_backup_own)
        until(Res.string.vault_files_empty)
    }

    @Test
    fun nothingChosenLeavesTheFolderThatIsRead() = hands.run {
        restores.dead = "/dead"
        runBlocking { restores.goesTo("/dead") }
        until(Res.string.vault_restore_go)
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_backup_busy)
        restores.folders.picked = null
        touch(Res.string.vault_backup_choose)
        Thread.sleep(PATIENCE.inWholeMilliseconds + 500)
        frames()
        assertTrue(shows(Res.string.vault_backup_busy))
    }

    /** A key that is not read to its end is left, with the words, and what comes of it all the same opens nothing. */
    @Test
    fun aFileThatNeverEndsIsLeftWithItsWords() = hands.run {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_backup_busy)
        back()
        until(FakeRestores.FILES[1].name)
        restores.gate = null
        choose(1)
        until(Res.string.vault_restore_about)
        gate.complete(Unit)
        frames()
        assertEquals(1, restores.closed, "the one that came too late")
        assertTrue(shows(Res.string.vault_restore_about))
        assertEquals(FakeRestores.FILES[1].name, restores.reads.last().first)
    }

    /** The key was taken out since: nothing is written yet, so that it may be left. */
    @Test
    fun aRestorationThatWaitsForItsFolderIsLeft() = hands.run {
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_restore_about)
        restores.dead = "/media/key"
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_backup_busy)
        back()
        touch(Res.string.vault_leave_go)
        until(Res.string.vault_restore_go)
        frames()
        assertNull(restores.without, "nothing was written")
        assertEquals(1, restores.closed)
        assertEquals(VaultState.NONE, held.state)
    }

    @Test
    fun aFolderThatNeverTakesTheBackupsIsLeft() = hands.run {
        toTheFiles()
        choose()
        typeAll()
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_restore_folder_ask, "/media/key")
        restores.dead = "/media/key"
        touch(Res.string.vault_restore_folder_yes)
        back()
        until(Res.string.vault_open)
        assertEquals(BackupPlace.Own, restores.folders.at)
    }

    /** On the way back from the picker of Android, the PIN of a child is to be given again. */
    @Test
    fun aChildChoosesNoFolderInAnotherApp() = hands.run {
        isChild = true
        restores.folders.areChosenElsewhere = true
        until(Res.string.vault_restore_go)
        touch(Res.string.vault_restore_go)
        until(Res.string.vault_files_empty)
        assertFalse(shows(Res.string.vault_backup_choose))
    }
}
