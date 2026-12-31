package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.vault.CopyableWords
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.tv.vault.KeptKeys
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.StorageStep
import io.github.zimbrel.qorvel.tv.vault.Storages
import io.github.zimbrel.qorvel.tv.vault.Untold
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * What [profile] is at on the page of the vault: the words that are shown, those that are typed, the keys they give, an address and a code. In memory alone. Whoever
 * goes to a password manager and comes back finds it again, for [LONGEST] at most; it is gone at once when the page is left on purpose, and for any other profile.
 *
 * @param parent outlives the screens; its thread is the only one that comes here.
 * @param elapsed as [KeptKeys] has it.
 * @param devicesOf gives those of the vault, by the PINs that were given and to whoever is allowed to change them, as far as what it is given tells; null where nothing leads there.
 * @param untold what came of what was asked about them, for whoever opens the page of the vault next.
 * @param untoldImport the same of a backup that was being taken into the vault as the page was left.
 * @param showsCode as [StorageFlow] has it.
 * @param prepare gives new words, by the PINs that were given, to whoever is allowed to have them, as far as what it is given tells.
 */
@Stable
internal class QorveLisit(
    val profile: String?,
    parent: CoroutineScope,
    inFront: Flow<Boolean>,
    private val elapsed: () -> Duration,
    copied: CopiedWords?,
    devicesOf: ((by: () -> List<PinPass>, isAllowed: () -> Boolean) -> HouseholdDevices)? = null,
    untold: Untold = Untold(),
    private val untoldImport: Untold = Untold(),
    private val showsCode: Boolean = false,
    prepare: suspend (by: List<PinPass>, isAllowed: () -> Boolean) -> CopyableWords?,
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))

    /** Bumped to read again what was changed from here. */
    var changes by mutableIntStateOf(0)
        private set

    /** Whether whoever is there may make a vault: nobody is while no page shows this. */
    var isAllowed: () -> Boolean = { false }

    /** The PINs that whoever is there gave on this page: none while no page shows this. */
    var given: () -> List<PinPass> = { emptyList() }

    val kept = KeptKeys(scope, elapsed)
    val making = NewVaultFlow(scope, { prepare(given()) { isAllowed() } }, kept, copied, elapsed) { changes++ }

    /** Null where nothing leads to them. */
    val listed: ListedDevices? = devicesOf?.let { of -> ListedDevices(scope, of({ given() }) { isAllowed() }, untold) }

    /** Null until a storage can be asked. */
    var flow: StorageFlow? by mutableStateOf(null)
        private set

    /** Null until a backup can be, and where none is read. */
    var restoring: RestoreFlow? by mutableStateOf(null)
        private set

    /** The way into the vault that is here for what a backup of it has: as [restoring]. */
    var importing: RestoreFlow? by mutableStateOf(null)
        private set

    /** Whether a vault is on its way to this device: one that is made, joined or taken back. */
    val isEntering: Boolean
        get() = making.isOpen || restoring?.isShown == true || flow?.isEntering == true

    /** Has that way left: nobody gave the PIN that it asks for. */
    fun leaveEntering() {
        if (making.isOpen) making.leave()
        if (restoring?.isShown == true) restoring?.close()
        if (flow?.isEntering == true) flow?.close()
    }

    /** The app was left, and nobody was seen on this page since: it is not to show anything before it is known who is there. */
    var isAway by mutableStateOf(false)
        private set
    private var since: Duration? = null
    private var ending: Job? = null

    init {
        // Told from here too: the page may be gone already.
        scope.launch { inFront.collect { if (!it) left() } }
    }

    suspend fun open(storages: suspend () -> Storages, restores: suspend () -> Restores?, imports: suspend () -> Restores? = { null }) {
        if (flow == null) flow = orNull(storages)?.let {
            StorageFlow(scope, it, kept, showsCode) { changes++ }
        }
        if (restoring == null) restoring = orNull(restores)?.let { RestoreFlow(scope, it) { changes++ } }
        if (importing == null) importing = orNull(imports)?.let { RestoreFlow(scope, it, isImport = true, untoldImport) {} }
    }

    /** What stops it is said by the state of the vault, which is read from the same place. */
    private suspend fun <T> orNull(read: suspend () -> T): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** The app is left. Nobody but the other device waits for a short code, or for whoever read a QR code: that one is told at once. */
    fun left() {
        flow?.let { if (it.step in BY_THE_OTHER) it.forget() }
        listed?.flow?.forgetQuestion()
        if (isAway) return
        isAway = true
        val at = elapsed().also { since = it }
        ending = scope.launch {
            // In short waits: they may stand still while the device sleeps, unlike the time.
            while (elapsed() < at + LONGEST) delay(KeptKeys.LOOK_EVERY)
            forget()
        }
    }

    /** [profile] is on this page again, whatever it was asked for having been given. */
    fun back() {
        ending?.cancel()
        since?.let { if (elapsed() >= it + LONGEST) forget() }
        making.forgetIfOver()
        since = null
        isAway = false
    }

    /** Has all that is secret forgotten, which is told where it was. What is being written goes on. */
    fun forget() {
        flow?.forget()
        making.restart()
        restoring?.forget()
        importing?.forget()
        listed?.flow?.forget()
        kept.forget()
    }

    /** The copy of words that a vault was made of stays for its time: whoever goes on to a password manager is to find it. */
    fun close() {
        flow?.close()
        making.restart()
        restoring?.close()
        importing?.run {
            // This page told it.
            tellNoMore()
            close()
        }
        listed?.close()
        kept.forget()
        scope.cancel()
    }

    /** Never what is in it. */
    override fun toString(): String = "QorveLisit(hidden)"

    companion object {
        /** Counted from each time the app is left. */
        val LONGEST = KeptKeys.LONGEST

        /** The steps that a device of the vault has its part in. */
        private val BY_THE_OTHER = setOf(StorageStep.CODE, StorageStep.SCAN, StorageStep.SHOWN, StorageStep.SHOWN_ADDRESS)
    }
}
