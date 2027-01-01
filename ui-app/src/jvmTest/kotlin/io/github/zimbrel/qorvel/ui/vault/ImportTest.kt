package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.resources.vault_backup_choose
import io.github.zimbrel.qorvel.resources.vault_backup_export
import io.github.zimbrel.qorvel.resources.vault_backup_import
import io.github.zimbrel.qorvel.resources.vault_backup_imported
import io.github.zimbrel.qorvel.resources.vault_backup_leave_ask
import io.github.zimbrel.qorvel.resources.vault_file_damaged
import io.github.zimbrel.qorvel.resources.vault_file_other_vault
import io.github.zimbrel.qorvel.resources.vault_files_empty
import io.github.zimbrel.qorvel.resources.vault_leave_go
import io.github.zimbrel.qorvel.resources.vault_leave_stay
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_open
import io.github.zimbrel.qorvel.resources.vault_words_try
import io.github.zimbrel.qorvel.resources.vault_words_wrong
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.tv.vault.Said
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import org.junit.Rule
import org.junit.rules.TestRule

/** A backup taken into the vault that is here, with a finger. Its words open nothing. */
@OptIn(ExperimentalComposeUiApi::class)
class ImportTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val restores = FakeRestores().apply { refusal = Opening.Opened(listOf(Said(Res.string.vault_backup_imported, isFault = false))) }
    private var held by mutableStateOf(HeldVault(VaultState.OPEN, null))
    private val scope = CoroutineScope(loop)
    private val flow = RestoreFlow(scope, restores, isImport = true) { error("no vault comes of it") }
    private val backup = BackupFlow(scope, FakeBackups())
    private val making = NewVaultFlow(scope, { null }) {}
    private val scene by lazy {
        ImageComposeScene(360, 2000, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalBackSteps provides steps) { VaultPane(held, SyncState.STOPPED, null, making, onClose = {}, backup, importing = flow) } }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun Hands.toTheFiles() {
        until(Res.string.vault_backup_import)
        touch(Res.string.vault_backup_import)
        until(Res.string.vault_files_empty)
        touch(Res.string.vault_backup_choose)
        until(FakeRestores.FILES[0].name)
    }

    private fun Hands.choose() = touch(nodes().map { it.says() }.first { FakeRestores.FILES[0].name in it })

    private fun Hands.typeAll() = FakeStorages.WORDS.forEach { type(it) }

    private fun back() {
        assertTrue(steps.back())
        hands.frames()
    }

    @Test
    fun whatABackupHasIsTakenWithIts24Words() = hands.run {
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_backup_imported)
        assertTrue(shows(Res.string.vault_open), "on the page of the vault")
        assertEquals(listOf(FakeRestores.FILES[0].name to FakeStorages.WORDS.joinToString(" ")), restores.reads.toList())
        assertFalse(flow.words.isStarted)
        assertEquals(BackupPlace.Own, restores.folders.at, "the backups go where they went")
        touch(Res.string.vault_backup_export)
        assertFalse(shows(Res.string.vault_backup_imported), "it is told once")
    }

    @Test
    fun wrongWordsAreCorrectedAndAnotherReasonIsSaid() = hands.run {
        restores.refusal = Opening.WrongWords
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_words_wrong)
        restores.refusal = Opening.Refused(Res.string.vault_file_other_vault)
        touch(Res.string.vault_words_try)
        until(Res.string.vault_file_other_vault)
        assertTrue(shows(FakeRestores.FILES[0].name))
    }

    /** It changes the vault that is here: its end is to be known. */
    @Test
    fun whatIsBeingTakenIsNotLeft() = hands.run {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_backup_busy)
        back()
        assertTrue(flow.isShown)
        gate.complete(Unit)
        until(Res.string.vault_backup_imported)
    }

    /** Whoever comes back finds it going on, and its end. */
    @Test
    fun whatIsBeingTakenAsTheWordsAreForgottenIsNotLeftEither() = hands.run {
        val gate = CompletableDeferred<Unit>()
        restores.gate = gate
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_backup_busy)
        flow.forget()
        frames()
        assertFalse(flow.words.isStarted)
        assertTrue(shows(Res.string.vault_backup_busy))
        assertFalse(shows(FakeRestores.FILES[0].name), "nothing else is begun meanwhile")
        back()
        assertTrue(flow.isShown)
        gate.complete(Unit)
        until(Res.string.vault_backup_imported)
        assertFalse(flow.isImporting)
    }

    /** From the files, with words that were typed for one of them. */
    @Test
    fun backAsksBeforeTheWordsAreLost() = hands.run {
        restores.refusal = Opening.Refused(Res.string.vault_file_damaged)
        toTheFiles()
        choose()
        typeAll()
        until(Res.string.vault_file_damaged)
        back()
        until(Res.string.vault_backup_leave_ask)
        touch(Res.string.vault_leave_stay)
        until(FakeRestores.FILES[0].name)
        back()
        touch(Res.string.vault_leave_go)
        until(Res.string.vault_backup_import)
        assertFalse(flow.words.isStarted)
    }

    @Test
    fun onlyAVaultThatIsOpenTakesOne() = hands.run {
        until(Res.string.vault_backup_import)
        held = HeldVault(VaultState.NONE, null)
        until(Res.string.vault_new_start)
        assertFalse(shows(Res.string.vault_backup_import))
    }
}
