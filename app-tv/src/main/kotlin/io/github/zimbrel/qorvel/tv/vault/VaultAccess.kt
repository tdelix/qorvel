package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sync.AttachmentStorage
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_file_unread
import io.github.zimbrel.qorvel.tv.Opening as LateOpening
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

/** Whether the settings lead to the vault. Off: nothing in the app shows it nor makes one. */
internal const val IS_VAULT_OFFERED = false

/** The vault of this device, as its screen needs it. Nothing is opened before the first call. */
interface VaultAccess {
    suspend fun state(): VaultState

    /**
     * The words of a new vault, of which nothing is written yet; null when none can be made, or by the profile in use without [pass], that of a child's.
     * Who may is looked at again as they are typed back.
     */
    suspend fun prepare(pass: PinPass?): ShownWords?
}

/** That of [household], in which the other devices see this one as [description]. Whoever asks gets its words: [GuardedVault] says who may. */
private class DeviceVault(private val household: LateOpening<HouseholdVault>, private val description: () -> DeviceDescription) : VaultAccess {
    override suspend fun state(): VaultState = household.await().state()

    override suspend fun prepare(pass: PinPass?): ShownWords? = household.await().prepare(description())
}

/** [vault], of which only the profiles that may make one get words. [isOpenTo]: whether the one in use does. */
private class GuardedVault(private val vault: VaultAccess, private val isOpenTo: (PinPass?) -> Boolean) : VaultAccess {
    override suspend fun state(): VaultState = vault.state()

    override suspend fun prepare(pass: PinPass?): ShownWords? =
        if (isOpenTo(pass)) vault.prepare(pass)?.let { prepared -> GuardedWords(prepared) { isOpenTo(pass) } } else null
}

/** Those [prepared], that make nothing once whoever types them may not: [isOpen]. */
private class GuardedWords(private val prepared: ShownWords, private val isOpen: () -> Boolean) : ShownWords by prepared {
    override suspend fun confirm(typed: List<String>): WordsCheck = if (isOpen()) prepared.confirm(typed) else WordsCheck.REFUSED
}

/**
 * [identity] is the very one that dates the records of the device. [isOpenTo]: whether the profile in use makes a vault, with the PIN of a child's or without.
 * [vaultOf] gives what is asked in the place of the one of the device. [attachmentsOf] gives the files of its storage and [exchangeOf] makes its exchange, given
 * what opens it.
 */
internal fun deviceVault(
    scope: CoroutineScope,
    context: Context,
    database: suspend () -> QorvelDatabase,
    secrets: suspend () -> CipherSecretVault,
    identity: suspend () -> DeviceIdentity,
    isOpenTo: (PinPass?) -> Boolean,
    clock: Clock,
    ioContext: CoroutineContext,
    vaultOf: (VaultAccess) -> VaultAccess,
    attachmentsOf: (household: suspend () -> HouseholdVault) -> AttachmentStorage,
    exchangeOf: (household: suspend () -> HouseholdVault, deviceName: () -> String) -> VaultExchange,
): HeldVault {
    val household = LateOpening(scope) { HouseholdVault(database(), secrets(), identity(), clock, ioContext) }
    return HeldVault(
        GuardedVault(vaultOf(DeviceVault(household) { descriptionOf(context) }), isOpenTo), exchangeOf(household::await) { descriptionOf(context).name },
        ReceivedSources(scope, database, household::await, secrets, attachmentsOf(household::await), ioContext),
    )
}

/**
 * The vault of the device, as its screen needs it by [access], its [exchange] with the storage, of which nothing runs before it is followed, and the sources
 * [received] by it.
 */
internal class HeldVault(val access: VaultAccess, val exchange: VaultExchange, val received: ReceivedSources)

/** The name its owner gave the device, or else its model. */
private fun descriptionOf(context: Context) = DeviceDescription(
    Settings.Global.getString(context.contentResolver, DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL,
    if (Build.MANUFACTURER.equals("Amazon", ignoreCase = true)) "fire-tv" else "android-tv",
)

/** `Settings.Global.DEVICE_NAME`, which Android 7.0 has no name for. */
private const val DEVICE_NAME = "device_name"

/** No vault is taken back from here yet. */
internal object NoRestores : Restores {
    override suspend fun read(name: String, words: String): FoundReading = FoundReading.Refused(Opening.Refused(Res.string.vault_file_unread))

    override suspend fun place(): BackupPlace = BackupPlace.Own

    override suspend fun choose(folder: Uri): Boolean = false

    override suspend fun useOwn() = Unit

    override suspend fun files(): List<BackupFile>? = null

    override suspend fun backupPlace(): BackupPlace = BackupPlace.Own

    override suspend fun toKeep(): String? = null

    override suspend fun keep(): Boolean = false
}

/**
 * The screen of [vault], whose state is read as it opens, then again once one is made. [pass] is the PIN that a child's profile gave.
 * [onFailed]: it cannot be read; [onTop], the screen is left.
 */
@Composable
internal fun VaultHost(vault: VaultAccess, pass: PinPass?, onFailed: () -> Unit, onTop: () -> Unit) {
    val currentOnFailed by rememberUpdatedState(onFailed)
    var state by remember(vault) { mutableStateOf<VaultState?>(null) }
    var made by remember(vault) { mutableIntStateOf(0) }
    var hasFailed by remember(vault) { mutableStateOf(false) }
    LaunchedEffect(vault, made) {
        try {
            state = vault.state()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // What it says is not told: it is about secrets. Once one is made, the screen says so without it.
            if (made == 0) hasFailed = true
        }
    }
    if (hasFailed) {
        // Once the screen is gone: it takes the remote as it comes up, maybe after this was found, and would leave with it.
        LaunchedEffect(vault) { currentOnFailed() }
        return
    }
    VaultScreen(state, { vault.prepare(pass) }, NoRestores, onMade = { made++ }, onTop = onTop)
}
