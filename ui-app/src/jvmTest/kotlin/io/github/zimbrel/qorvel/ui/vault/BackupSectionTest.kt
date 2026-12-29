package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_auto_failed
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.resources.vault_backup_choose
import io.github.zimbrel.qorvel.resources.vault_backup_export
import io.github.zimbrel.qorvel.resources.vault_backup_exported
import io.github.zimbrel.qorvel.resources.vault_backup_failed
import io.github.zimbrel.qorvel.resources.vault_backup_folder
import io.github.zimbrel.qorvel.resources.vault_backup_folder_full
import io.github.zimbrel.qorvel.resources.vault_backup_folder_gone
import io.github.zimbrel.qorvel.resources.vault_backup_folder_own
import io.github.zimbrel.qorvel.resources.vault_backup_former
import io.github.zimbrel.qorvel.resources.vault_backup_former_ask
import io.github.zimbrel.qorvel.resources.vault_backup_former_delete
import io.github.zimbrel.qorvel.resources.vault_backup_former_deleted
import io.github.zimbrel.qorvel.resources.vault_backup_former_keep
import io.github.zimbrel.qorvel.resources.vault_backup_given_up
import io.github.zimbrel.qorvel.resources.vault_backup_left_out
import io.github.zimbrel.qorvel.resources.vault_backup_never
import io.github.zimbrel.qorvel.resources.vault_backup_own
import io.github.zimbrel.qorvel.resources.vault_backup_too_large
import io.github.zimbrel.qorvel.resources.vault_folder_none
import io.github.zimbrel.qorvel.resources.vault_folder_refused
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
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** The backups of a vault that is here, with a finger. */
@OptIn(ExperimentalComposeUiApi::class)
class BackupSectionTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val departures = MutableStateFlow(0)
    private val backups = FakeBackups()
    private var isChild = false
    private val flow = BackupFlow(CoroutineScope(loop), backups)
    private val making = NewVaultFlow(CoroutineScope(loop), { null }) {}
    private val scene by lazy {
        ImageComposeScene(360, 2000, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides departures) {
                    VaultPane(HeldVault(VaultState.OPEN, null), SyncState.STOPPED, null, making, onClose = {}, flow, isChild)
                }
            }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    @Test
    fun oneIsWrittenOnceItIsAskedFor() = hands.run {
        until(Res.string.vault_backup_never)
        until(Res.string.vault_backup_folder_own)
        touch(Res.string.vault_backup_export)
        until(Res.string.vault_backup_exported, "qorvel-0a1b2c3d-export-2026-12-28.qorvel")
        backups.exported = ExportedFile.Written("b", listOf("Fictive source"))
        touch(Res.string.vault_backup_export)
        until(Res.string.vault_backup_left_out, "Fictive source")
        backups.exported = ExportedFile.FolderRefused
        touch(Res.string.vault_backup_export)
        until(Res.string.vault_backup_folder_full)
    }

    /** The database may be locked, or the storage full: the page stays, and says so. */
    @Test
    fun whatCannotBeLookedAtIsSaidAndThePageStays() = hands.run {
        backups.isBroken = true
        until(Res.string.vault_backup_failed)
        until(Res.string.vault_backup_folder_own)
        backups.isBroken = false
        touch(Res.string.vault_backup_export)
        until(Res.string.vault_backup_exported, "qorvel-0a1b2c3d-export-2026-12-28.qorvel")
        assertFalse(shows(Res.string.vault_backup_failed))
    }

    @Test
    fun theFolderIsAnotherOneOnceItWasTried() = hands.run {
        until(Res.string.vault_backup_folder_own)
        assertFalse(shows(Res.string.vault_backup_own))
        backups.folders.picked = null
        touch(Res.string.vault_backup_choose)
        until(Res.string.vault_folder_none)
        backups.folders.picked = "/full"
        backups.folders.refused = "/full"
        touch(Res.string.vault_backup_choose)
        until(Res.string.vault_folder_refused)
        until(Res.string.vault_backup_folder_own)
        backups.folders.picked = "/media/key"
        touch(Res.string.vault_backup_choose)
        until(Res.string.vault_backup_folder, "/media/key")
        backups.folders.at = BackupPlace.Gone
        backups.automatic.value = AutomaticBackupState(Instant.fromEpochSeconds(1_798_000_000), AutomaticBackupState.Failure.FOLDER)
        until(Res.string.vault_backup_folder_gone)
        // One word of it, that says what to do.
        assertFalse(shows(Res.string.vault_backup_auto_failed))
        // Another folder does not help against this.
        backups.automatic.value = AutomaticBackupState(Instant.fromEpochSeconds(1_798_000_000), AutomaticBackupState.Failure.TOO_LARGE)
        until(Res.string.vault_backup_too_large)
        backups.automatic.value = AutomaticBackupState(Instant.fromEpochSeconds(1_798_000_000), AutomaticBackupState.Failure.FOLDER)
        backups.exported = ExportedFile.FolderRefused
        touch(Res.string.vault_backup_export)
        assertFalse(shows(Res.string.vault_backup_folder_full))
        assertFalse(shows(Res.string.vault_backup_never))
        touch(Res.string.vault_backup_own)
        until(Res.string.vault_backup_folder_own)
    }

    /** A server that is off: neither the way out of it nor another one waits for its answer. */
    @Test
    fun aFolderThatNeverAnswersIsLeftForAnotherOne() = hands.run {
        backups.folders.at = BackupPlace.Chosen("/dead")
        backups.folders.gate = CompletableDeferred()
        until(Res.string.vault_backup_own)
        touch(Res.string.vault_backup_export)
        until(Res.string.vault_backup_busy)
        touch(Res.string.vault_backup_own)
        until(Res.string.vault_backup_folder_own)
        assertFalse(shows(Res.string.vault_backup_own))
        until(Res.string.vault_backup_given_up)
        assertFalse(shows(Res.string.vault_backup_exported, "qorvel-0a1b2c3d-export-2026-12-28.qorvel"), "nothing passes for written")

        backups.folders.at = BackupPlace.Chosen("/dead")
        touch(Res.string.vault_backup_export)
        until(Res.string.vault_backup_busy)
        backups.folders.picked = "/media/key"
        touch(Res.string.vault_backup_choose)
        backups.folders.gate = null
        until(Res.string.vault_backup_folder, "/media/key")
    }

    /** The picker was closed with nothing chosen: what is being written goes on. */
    @Test
    fun nothingChosenGivesNothingUp() = hands.run {
        val gate = CompletableDeferred<Unit>()
        backups.folders.at = BackupPlace.Chosen("/slow")
        until(Res.string.vault_backup_own)
        backups.folders.gate = gate
        touch(Res.string.vault_backup_export)
        backups.folders.picked = null
        touch(Res.string.vault_backup_choose)
        Thread.sleep(PATIENCE.inWholeMilliseconds + 500)
        frames()
        assertTrue(shows(Res.string.vault_backup_busy))
        backups.folders.gate = null
        gate.complete(Unit)
        until(Res.string.vault_backup_exported, "qorvel-0a1b2c3d-export-2026-12-28.qorvel")
    }

    /** On the way back from the picker of Android, the PIN of a child is to be given again: the one who gave it may be gone. */
    @Test
    fun aChildChoosesNoFolderInAnotherApp() {
        isChild = true
        backups.folders.areChosenElsewhere = true
        hands.until(Res.string.vault_backup_export)
        assertFalse(hands.shows(Res.string.vault_backup_choose))
    }

    @Test
    fun aChildOfAComputerChoosesOneInItsWindow() {
        isChild = true
        hands.until(Res.string.vault_backup_choose)
    }

    @Test
    fun thoseOfFormerWordsGoOnceThatIsConfirmed() = hands.run {
        val former = FormerBackups(listOf(BackupFile("a.qorvel", Instant.fromEpochSeconds(1_798_000_000))), isReplaced = true)
        backups.former = former
        until(Res.string.vault_backup_former, 1)
        touch(Res.string.vault_backup_former_delete)
        until(Res.string.vault_backup_former_ask, 1)
        assertTrue(steps.back())
        until(Res.string.vault_backup_former, 1)
        touch(Res.string.vault_backup_former_delete)
        touch(Res.string.vault_backup_former_keep)
        until(Res.string.vault_backup_former, 1)
        touch(Res.string.vault_backup_former_delete)
        departures.value++
        until(Res.string.vault_backup_former, 1)
        assertEquals(emptyList(), backups.deleted.toList())
        touch(Res.string.vault_backup_former_delete)
        touch(Res.string.vault_backup_former_delete)
        until(Res.string.vault_backup_former_deleted)
        assertEquals(listOf(former), backups.deleted.toList())
    }

    @Test
    fun thoseThatNothingReplacesStay() {
        backups.former = FormerBackups(listOf(BackupFile("a.qorvel", Instant.fromEpochSeconds(1_798_000_000))), isReplaced = false)
        hands.until(Res.string.vault_backup_former, 1)
        assertFalse(hands.shows(Res.string.vault_backup_former_delete))
    }
}
