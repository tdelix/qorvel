package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.sync.DevicesAtStake
import io.github.zimbrel.qorvel.core.sync.TakeBackOutcome
import io.github.zimbrel.qorvel.core.sync.TakeBackReading
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.wordsPasted
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_no_vault
import io.github.zimbrel.qorvel.resources.vault_devices_unanswered
import io.github.zimbrel.qorvel.resources.vault_storage_no_answer
import io.github.zimbrel.qorvel.resources.vault_storage_other_words
import io.github.zimbrel.qorvel.resources.vault_take_back_done
import io.github.zimbrel.qorvel.resources.vault_take_back_nothing
import io.github.zimbrel.qorvel.resources.vault_take_back_refused
import io.github.zimbrel.qorvel.resources.vault_take_back_unanswered
import io.github.zimbrel.qorvel.resources.vault_words_forgotten
import io.github.zimbrel.qorvel.resources.vault_words_not_pasted
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** The vault taken back with its 24 words: they are typed, then the user looks at the devices that keep their place, then the words sign. [onEnd] gets what came of it. */
@Stable
class TakeBackFlow(scope: CoroutineScope, private val devices: HouseholdDevices, private val onEnd: (List<Said>) -> Unit) {
    val work = BackupWork(scope)
    val words = TypedWords()

    /** One of the refused words was typed again since. */
    var isCorrected by mutableStateOf(false)
        private set

    /** What the words would take back, to look at before they sign anything. */
    var seen: DevicesAtStake? by mutableStateOf(null)
        private set
    val places = DevicePlaces()

    /** The words are signing: what comes of it is told, even once the screen is gone. */
    private var isSigning = false

    fun choose(word: String) {
        if (work.isBusy) return
        work.said = emptyList()
        val isFirstTime = words.given.size < TypedWords.COUNT
        words.choose(word)
        // Once they were refused, others may have to be corrected as well.
        if (isFirstTime && words.isComplete) look() else isCorrected = !isFirstTime
    }

    /** As [StorageFlow.paste]. */
    fun paste(pasted: String) {
        if (work.isBusy || seen != null) return
        val all = wordsPasted(pasted)
        if (all == null) {
            work.said = listOf(Said(Res.string.vault_words_not_pasted))
            return
        }
        words.replace(all)
        look()
    }

    fun look() {
        if (work.isBusy) return
        val typed = words.given.joinToString(" ")
        isCorrected = false
        work.start(onFailed = ::endWithWhatIsSaid) {
            val reading = asking { devices.lookBeforeTakingBack(typed) }
            when {
                // They were forgotten meanwhile.
                !words.isComplete -> end(Said(Res.string.vault_words_forgotten))
                reading is TakeBackReading.Found -> show(reading.devices, reading.formerChoice)
                reading is TakeBackReading.Refused -> tell(reading.why)
                else -> end(Said(Res.string.vault_storage_no_answer))
            }
            emptyList()
        }
    }

    private fun show(found: DevicesAtStake, former: PlacesChosen?) {
        val by = found.takenOut
        val ids = found.devices.mapTo(LinkedHashSet()) { it.id }
        val vault = found.vault
        val ofThisVault = former?.takeIf { it.vault == vault }
        // One that somebody else took out meanwhile is out for whoever it let in.
        val (leaving, outSince) = found.leaving.partition { it in ids }
        places.propose(
            found.devices, found.from, found.returning, by?.suspects.orEmpty(), by?.letInBy.orEmpty(),
            former?.leavingAmong(vault, ids).orEmpty() + leaving, former?.answeredAmong(vault, ids).orEmpty(), found.cameBy + former?.cameByAmong(vault, ids, found.members).orEmpty(), found.members,
            former?.outSince(vault, found.members).orEmpty() + outSince, ofThisVault?.confirmed.orEmpty(), ofThisVault?.along.orEmpty() - found.leaving, found.cut, found.mayBeCut, by?.byId,
        )
        seen = found
    }

    fun answer(device: VaultDevice, isKept: Boolean) {
        if (work.isBusy) return
        places.answer(device, isKept)
        if (places.unanswered.isEmpty()) work.said = emptyList()
    }

    /** The words sign: those that lose their place were chosen. */
    fun takeBack() {
        val looked = seen ?: return
        if (work.isBusy) return
        if (places.unanswered.isNotEmpty()) {
            work.said = listOf(Said(Res.string.vault_devices_unanswered))
            return
        }
        val agreed = places.agreed() ?: return
        val toAddAgain = places.toAddAgain(looked.devices)
        val typed = words.given.joinToString(" ")
        // They stay no longer than it takes to read them once: whatever comes of it, they are typed again.
        clear()
        isSigning = true
        work.start(onFailed = ::endWithWhatIsSaid) {
            val outcome = withContext(NonCancellable) { asking { devices.takeBack(typed, looked, agreed.without, agreed.confirmed, agreed.along) } }
            if (outcome == null) end(Said(Res.string.vault_take_back_unanswered)) else tell(outcome, toAddAgain)
            emptyList()
        }
    }

    /** [toAddAgain] is told once the vault is taken back: those that keep their place there and exchange nothing. */
    private fun tell(outcome: TakeBackOutcome, toAddAgain: List<Said> = emptyList()) = when (outcome) {
        TakeBackOutcome.Taken -> end(Said(Res.string.vault_take_back_done, isFault = false), *toAddAgain.toTypedArray())
        // They are to be corrected, unless they are gone.
        is TakeBackOutcome.WrongWords -> if (words.isComplete) Unit else end(Said(Res.string.vault_words_forgotten))
        TakeBackOutcome.OtherWords -> end(Said(Res.string.vault_storage_other_words))
        TakeBackOutcome.NothingToTake -> end(Said(Res.string.vault_take_back_nothing))
        TakeBackOutcome.Refused -> end(Said(Res.string.vault_take_back_refused))
        TakeBackOutcome.NoVault -> end(Said(Res.string.vault_backup_no_vault))
    }

    private fun endWithWhatIsSaid() = onEnd(work.said).also {
        isSigning = false
        clear()
    }

    private fun end(vararg said: Said) {
        isSigning = false
        clear()
        onEnd(said.toList())
    }

    /** One step back; false when there is none here. What the storage is asked goes on: it is all or nothing. */
    fun back(): Boolean = when {
        work.isBusy || places.leaveQuestion() -> true
        seen != null -> false.also { clear() }
        else -> words.back().also { if (!it) clear() }
    }

    /** Whoever comes back to the app may be somebody else. */
    fun forget() {
        if (isSigning) return
        val wereThere = words.isStarted || seen != null
        // Nothing is written of a look.
        work.stop()
        clear()
        onEnd(if (wereThere) listOf(Said(Res.string.vault_words_forgotten)) else emptyList())
    }

    fun close() = clear()

    private fun clear() {
        work.said = emptyList()
        words.clear()
        isCorrected = false
        seen = null
        places.clear()
    }
}
