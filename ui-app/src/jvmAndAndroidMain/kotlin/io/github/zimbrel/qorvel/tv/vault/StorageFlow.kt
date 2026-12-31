package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.ShortCodes
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.storageOriginOf
import io.github.zimbrel.qorvel.core.vault.wordsPasted
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_failed
import io.github.zimbrel.qorvel.resources.vault_backup_no_vault
import io.github.zimbrel.qorvel.resources.vault_code_differs
import io.github.zimbrel.qorvel.resources.vault_code_forgotten
import io.github.zimbrel.qorvel.resources.vault_devices_leaving
import io.github.zimbrel.qorvel.resources.vault_devices_unanswered
import io.github.zimbrel.qorvel.resources.vault_shown_expired
import io.github.zimbrel.qorvel.resources.vault_shown_forgotten
import io.github.zimbrel.qorvel.resources.vault_storage_address_wrong
import io.github.zimbrel.qorvel.resources.vault_storage_code_refused
import io.github.zimbrel.qorvel.resources.vault_storage_no_answer
import io.github.zimbrel.qorvel.resources.vault_storage_not_a_storage
import io.github.zimbrel.qorvel.resources.vault_storage_other_words
import io.github.zimbrel.qorvel.resources.vault_words_forgotten
import io.github.zimbrel.qorvel.resources.vault_words_not_pasted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource

/** What a storage is asked for. */
enum class StorageGoal {
    /** To keep the vault that is on this device. */
    CONNECT,

    /** The vault of other devices, for one that has none. */
    JOIN,

    /** The same, for a device that cannot read its own any more, and leaves it. */
    JOIN_IN_PLACE,

    /** The same, for a device that reads its own and that the storage does not know any more. */
    RETURN,
}

enum class StorageStep {
    START,

    /** This device shows a QR code, that one of the vault reads. */
    SHOWN,

    /** The other device read it and could not say where the storage is: its address is typed. */
    SHOWN_ADDRESS,

    /** This device reads that of the other one. */
    SCAN,
    ADDRESS,
    WORDS,
    CODE,
}

/**
 * The way to a storage: its address, the 24 words, then, to join a vault that is there, the devices that keep their place in it. A device of that vault can stand
 * for the words: this one is given the short code that it shows, then both show the code that the user compares. What is [kept] of a vault that was just made stands for
 * them as well, as long as this way is not left.
 *
 * @param showsCode whether a vault is joined by a QR code that this device shows, before any address is typed: for a screen that another device is held up to.
 */
@Stable
class StorageFlow(private val scope: CoroutineScope, private val storages: Storages, private val kept: KeptKeys? = null, private val showsCode: Boolean = false, private val onChanged: () -> Unit) {
    val work = BackupWork(scope)
    var goal by mutableStateOf(StorageGoal.JOIN)
        private set
    var step by mutableStateOf(StorageStep.START)
        private set
    val address = TextFieldState()
    val code = TextFieldState()
    val words = TypedWords()

    /** One of the refused words was typed again since. */
    var isCorrected by mutableStateOf(false)
        private set

    /** What was read, to look at before anything is written. */
    var found: FoundVault? by mutableStateOf(null)
        private set

    /** Whether a vault is on its way to this device; one that was to go to a storage and was there already is, as this device joins it in place. */
    val isEntering: Boolean get() = step != StorageStep.START && (goal != StorageGoal.CONNECT || found != null)

    /** The devices of the vault that is on this one, to look at before the words sign it for the storage. */
    var seen: SeenDevices? by mutableStateOf(null)
        private set

    /** What was typed of the short code of another device. */
    var shortCode by mutableStateOf("")
        private set

    /** The device that answered to it. */
    var met: OtherDevice? by mutableStateOf(null)
        private set

    /** The QR code on the screen, null while there is none that leads anywhere. */
    var shown: QrToRead? by mutableStateOf(null)
        private set

    /** The storage that the QR code of the other device leads to, where nothing is asked before the user agrees to go there. */
    var leadsTo: String? by mutableStateOf(null)
        private set

    /** The text of that code. */
    private var read = ""

    /** What waits for the device that reads it. */
    private var waiting: Job? = null

    /** One can be shown, as far as is known. */
    private var mayShow = false

    val places = DevicePlaces()

    /**
     * What the user said by a joining or a connection that failed: the storage may refuse those that it was to take out already, and they are to be taken out by the next one as well, unless
     * the user says otherwise. It is not forgotten with the words: the app may be left to look at the network.
     */
    private var chosen: PlacesChosen? = null

    /** The origin of the storage that this device exchanges through since this was opened. */
    var connected: String? by mutableStateOf(null)
        private set

    /** Those of the vault that was joined last that keep their place and exchange nothing until they are added again. */
    var toAddAgain: List<Said> by mutableStateOf(emptyList())
        private set
    private var origin = ""

    /** The vault was just made: its words are not asked for. */
    val isFresh: Boolean get() = kept?.areHere == true

    /** This way was begun without the words, and it goes on with them: that is told before they are asked for. */
    val asksAgain: Boolean get() = wasFresh && !isFresh
    private var wasFresh by mutableStateOf(false)

    /** [known] is the origin of the storage there was, null when there was none. */
    fun start(goal: StorageGoal, known: String? = null) {
        this.goal = goal
        wasFresh = goal == StorageGoal.CONNECT && isFresh
        if (known != null) address.setTextAndPlaceCursorAtEnd(known.removePrefix("https://"))
        work.said = emptyList()
        toAddAgain = emptyList()
        step = StorageStep.ADDRESS
        mayShow = showsCode && goal != StorageGoal.CONNECT
        if (mayShow) showCode()
    }

    /** A QR code that was never on a screen, in the place of the one there was. */
    fun showCode() = showCode(emptyList())

    /** [why] there is another one is told beside it. */
    private fun showCode(why: List<Said>) {
        giveCodeUp()
        step = StorageStep.SHOWN
        work.start(isToCome = true, onFailed = ::leaveCodes) {
            val asking = currentCoroutineContext().job
            // One that comes has to be closed, even with nobody left to look at it.
            withContext(NonCancellable) {
                when (val showing = storages.showCode(isInPlace = goal != StorageGoal.JOIN)) {
                    is CodeShowing.Shown -> {
                        if (asking.isActive) show(showing.code) else showing.code.giveUp()
                        why
                    }
                    is CodeShowing.Refused -> {
                        leaveCodes()
                        listOf(Said(showing.why))
                    }
                }
            }
        }
    }

    private fun leaveCodes() {
        mayShow = false
        step = StorageStep.ADDRESS
    }

    private fun show(code: QrToRead) {
        shown = code
        waitFor(code::listen)
    }

    /** One wait at a time: the former one is over before this one begins. */
    private fun waitFor(wait: suspend () -> CodeOutcome) {
        val former = waiting
        waiting = scope.launch {
            former?.cancelAndJoin()
            val outcome = try {
                wait()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Whoever left closed the network under it: nothing failed.
                ensureActive()
                giveCodeUp()
                work.said = listOf(Said(Res.string.vault_backup_failed))
                return@launch
            }
            work.said = cameTo(outcome)
        }
    }

    /** What is told of it. */
    private fun cameTo(outcome: CodeOutcome): List<Said> {
        when (outcome) {
            is CodeOutcome.Met -> {
                shown = null
                met = outcome.device
                step = StorageStep.SHOWN
            }
            CodeOutcome.Expired -> {
                giveCodeUp()
                step = StorageStep.SHOWN
                return listOf(Said(Res.string.vault_shown_expired, isFault = false))
            }
            // It says why itself.
            is CodeOutcome.Another -> showCode(listOf(Said(outcome.why)))
            is CodeOutcome.StillGood -> {
                shown?.let { waitFor(it::keep) }
                return listOf(Said(outcome.why))
            }
        }
        return emptyList()
    }

    /** The other device shows the address of the storage: nothing is listened to while it is typed, for the code not to be used up meanwhile. */
    fun typeAddress() {
        val code = shown ?: return
        if (work.isBusy || code.isAnswered.value) return
        work.said = emptyList()
        step = StorageStep.SHOWN_ADDRESS
        waitFor(code::keep)
    }

    /** By that address, with the code that the other device read. */
    fun meetThere() {
        val code = shown ?: return
        if (work.isBusy) return
        val read = storageOriginOf("${address.text}")
        if (read == null) {
            work.said = listOf(Said(Res.string.vault_storage_address_wrong))
            return
        }
        work.start(onFailed = ::giveCodeUp) {
            waiting?.cancelAndJoin()
            cameTo(code.meetAt(read))
        }
    }

    /** To the short code, or to the 24 words. */
    fun leaveCode() {
        if (work.isBusy) return
        giveCodeUp()
        work.said = emptyList()
        step = StorageStep.ADDRESS
    }

    private fun giveCodeUp() {
        waiting?.cancel()
        val code = shown ?: return
        shown = null
        code.close()
        // Begun at once, for the screen may be going, and its scope with it.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { code.giveUp() }
    }

    /** To the camera, for the QR code of a device of the vault. */
    fun scan() {
        if (work.isBusy) return
        work.said = emptyList()
        step = StorageStep.SCAN
    }

    /** The camera has [seen] a code: false when it is not looked at now, and is to be read again. Anybody may show such a code: the user is asked before this device goes where it leads. */
    fun read(seen: String): Boolean {
        if (step != StorageStep.SCAN || work.isBusy || met != null || leadsTo != null) return false
        work.start {
            when (val origin = storages.originOf(seen)) {
                is CodeOrigin.Found -> {
                    read = seen
                    leadsTo = origin.origin
                    emptyList()
                }
                is CodeOrigin.NotThatCode -> listOf(Said(origin.why))
            }
        }
        return true
    }

    /** The sources of this device may be shared with the vault that is there. From here on only the user of the other device has something to say of the code that both show. */
    fun goThere() {
        if (leadsTo == null || work.isBusy) return
        val code = read
        work.start(onFailed = ::forgetRead) {
            val meeting = storages.scan(code, isInPlace = goal != StorageGoal.JOIN)
            forgetRead()
            when (meeting) {
                is Meeting.Met -> {
                    met = meeting.device
                    if (meeting.device.asksUser) emptyList() else join(meeting.device)
                }
                is Meeting.Refused -> backToAddress(meeting.why)
                is Meeting.NotThatCode -> listOf(Said(meeting.why))
            }
        }
    }

    private fun forgetRead() {
        read = ""
        leadsTo = null
    }

    /** From the address to the words. */
    fun next() {
        if (!readAddress()) return
        val wasTold = asksAgain
        val keys = if (goal == StorageGoal.CONNECT) kept?.use() else null
        if (keys != null) return connect(keys)
        // Their time was over just now.
        if (asksAgain && !wasTold) return
        wasFresh = false
        step = StorageStep.WORDS
        // Those that a former address did not know.
        if (words.isComplete) attempt()
    }

    /** From the address to the short code. */
    fun useCode() {
        if (readAddress()) step = StorageStep.CODE
    }

    private fun readAddress(): Boolean {
        if (work.isBusy) return false
        val read = storageOriginOf("${address.text}")
        val fault = when {
            read == null -> Res.string.vault_storage_address_wrong
            goal == StorageGoal.CONNECT && code.text.isBlank() -> Res.string.vault_storage_code_refused
            else -> null
        }
        work.said = listOfNotNull(fault).map { Said(it) }
        if (read != null) origin = read
        return fault == null
    }

    fun type(character: Char) {
        if (work.isBusy || shortCode.length >= ShortCodes.LENGTH) return
        work.said = emptyList()
        shortCode += character
        if (shortCode.length == ShortCodes.LENGTH) meet()
    }

    fun erase() {
        if (!work.isBusy) shortCode = shortCode.dropLast(1)
    }

    /** One code is for one attempt: whatever comes of it, another one is typed. */
    private fun meet() {
        val typed = shortCode
        work.start(onFailed = { shortCode = "" }) {
            val meeting = storages.meet(origin, typed, isInPlace = goal != StorageGoal.JOIN)
            shortCode = ""
            when (meeting) {
                is Meeting.Met -> emptyList<Said>().also { met = meeting.device }
                is Meeting.Refused -> listOf(Said(meeting.why))
                is Meeting.NotThatCode -> listOf(Said(meeting.why))
            }
        }
    }

    /** Both devices show the same code. After a failure of the network, it can be said again. */
    fun agree() {
        val device = met ?: return
        if (work.isBusy) return
        work.start { join(device) }
    }

    private suspend fun join(device: OtherDevice): List<Said> {
        val why = try {
            device.join()
        } catch (e: CancellationException) {
            // It may have been written all the same.
            onChanged()
            throw e
        }
        if (why == null) return done(device.origin)
        forgetVault()
        // What was read leads there no more.
        return if (step == StorageStep.SCAN) backToAddress(why) else listOf(Said(why))
    }

    fun disagree() {
        val device = met ?: return
        if (work.isBusy) return
        work.start {
            forgetVault()
            device.refuse()
            listOf(Said(Res.string.vault_code_differs))
        }
    }

    /** Those that let this device in after the user had asked from here that they leave: each is asked about until it is answered. */
    val hosts: Flow<List<VaultMember>> get() = storages.hosts

    fun settleHost(host: VaultMember, isToLeave: Boolean) {
        if (work.isBusy) return
        work.start {
            storages.settleHost(host.id, isToLeave)
            // It is what the user said last of it, though a try that failed took it out.
            if (!isToLeave) chosen = chosen?.let { it.keeping(setOf(host.id)) ?: it }
            if (isToLeave) listOf(Said(Res.string.vault_devices_leaving)) else emptyList()
        }
    }

    /** All the words at once, as they were kept. What is no 24 words is said to be none, and nothing else is told of it. */
    fun paste(pasted: String) {
        if (work.isBusy || step != StorageStep.WORDS) return
        val all = wordsPasted(pasted)
        if (all == null) {
            work.said = listOf(Said(Res.string.vault_words_not_pasted))
            return
        }
        words.replace(all)
        attempt()
    }

    fun choose(word: String) {
        if (work.isBusy) return
        work.said = emptyList()
        val isFirstTime = words.given.size < TypedWords.COUNT
        words.choose(word)
        // Once they were refused, others may have to be corrected as well.
        if (isFirstTime && words.isComplete) attempt() else isCorrected = !isFirstTime
    }

    fun attempt() {
        if (work.isBusy) return
        val typed = words.given.joinToString(" ")
        isCorrected = false
        work.start(onFailed = { step = StorageStep.ADDRESS }) { if (goal == StorageGoal.CONNECT) connect(typed) else find(typed) }
    }

    /** [looked] is what the user was shown, and [out] those of it that lose their place. */
    private suspend fun connect(typed: String, looked: SeenDevices? = null, out: Set<String> = emptySet()): List<Said> = when (
        val put = storages.connect(origin, "${code.text}", typed, looked, out)
    ) {
        PutOutcome.Done -> done(origin)
        is PutOutcome.DevicesToSee -> show(put.seen)
        // Another screen did it: what it is comes with the state of the vault.
        PutOutcome.HasStorage -> done(null)
        // It has this very vault, but this device no token of it.
        PutOutcome.Exists -> find(typed)
        is PutOutcome.WrongWords -> wrongWords()
        PutOutcome.OtherWords -> {
            words.clear()
            backToAddress(Res.string.vault_storage_other_words)
        }
        PutOutcome.UnusableOrigin, PutOutcome.CodeRefused, PutOutcome.NotAStorage, PutOutcome.NoVault, PutOutcome.NoAnswer -> backToAddress(put.whyNot())
    }

    /** An address or a code that is wrong is corrected with the same [keys]; the words are typed for all the rest, once that was told ([asksAgain]). */
    private fun connect(keys: FreshKeys) = work.start(onFailed = { kept?.forget() }) {
        val put = try {
            storages.connect(origin, "${code.text}", keys)
        } finally {
            kept?.release()
        }
        when (put) {
            PutOutcome.Done -> done(origin)
            PutOutcome.HasStorage -> done(null)
            PutOutcome.UnusableOrigin, PutOutcome.CodeRefused, PutOutcome.NotAStorage, PutOutcome.NoVault, PutOutcome.NoAnswer -> backToAddress(put.whyNot())
            is PutOutcome.DevicesToSee, PutOutcome.Exists, is PutOutcome.WrongWords, PutOutcome.OtherWords -> {
                kept?.forget()
                emptyList()
            }
        }
    }

    /** What is told of it beside the address. */
    private fun PutOutcome.whyNot(): StringResource = when (this) {
        PutOutcome.CodeRefused -> Res.string.vault_storage_code_refused
        PutOutcome.NotAStorage -> Res.string.vault_storage_not_a_storage
        PutOutcome.NoVault -> Res.string.vault_backup_no_vault
        PutOutcome.NoAnswer -> Res.string.vault_storage_no_answer
        else -> Res.string.vault_storage_address_wrong
    }

    /** Nothing was sent: the vault goes to the storage once the user looked at [devices] ([putThere]). */
    private fun show(devices: SeenDevices): List<Said> {
        // Whoever comes back to the app types them again.
        if (!words.isComplete) return backToAddress(Res.string.vault_words_forgotten)
        propose(devices.vault, devices.others, devices.members, DevicesFrom.STORAGE, former = chosen)
        seen = devices
        return emptyList()
    }

    /** On with the devices that were looked at, but for those that lose their place. */
    fun putThere() {
        val looked = seen ?: return
        if (work.isBusy) return
        val agreed = agreed() ?: return
        chosen = agreed.chosenAmong(looked.vault, looked.others)
        val typed = words.given.joinToString(" ")
        forgetVault()
        work.start(onFailed = { step = StorageStep.ADDRESS }) { connect(typed, looked, agreed.without) }
    }

    private suspend fun find(typed: String): List<Said> {
        // A vault that is read has to be closed, even with nobody left to look at it.
        return when (val reading = withContext(NonCancellable) { storages.find(origin, typed, isInPlace = goal != StorageGoal.JOIN) }) {
            is FoundReading.Refused -> when (val why = reading.why) {
                Opening.WrongWords -> wrongWords()
                is Opening.Refused -> {
                    if (why.isForOtherWords) words.clear()
                    backToAddress(why.why)
                }
                is Opening.Opened -> why.said
            }
            is FoundReading.Found -> if (!words.isComplete || !scope.isActive) {
                // The app was left meanwhile, during this or the connection before it.
                reading.vault.close()
                backToAddress(Res.string.vault_words_forgotten)
            } else {
                val read = reading.vault
                propose(read.vault, read.devices, read.members, read.from, read.returning, read.takenOut, read.formerChoice?.takeIf { it.vault == read.vault } ?: chosen, read.cameBy, read.cut, read.mayBeCut, read.wanted)
                found = read
                emptyList()
            }
        }
    }

    private fun propose(
        vault: String, devices: List<VaultDevice>, members: List<VaultMember>, from: DevicesFrom, returning: Set<String> = emptySet(), takenOut: TakenOut? = null, former: PlacesChosen?, cameBy: Set<String> = emptySet(),
        cut: Set<String> = emptySet(), mayBeCut: Set<String> = emptySet(), wanted: Set<String> = emptySet(),
    ) {
        val shown = devices.ids()
        // One that somebody else took out meanwhile is out for whoever it let in.
        val (leaving, out) = wanted.partition { it in shown }
        val confirmed = former?.takeIf { it.vault == vault }?.confirmed.orEmpty()
        places.propose(
            devices, from, returning, takenOut?.suspects.orEmpty(), takenOut?.letInBy.orEmpty(), former?.leavingAmong(vault, shown).orEmpty() + leaving, former?.answeredAmong(vault, shown).orEmpty(),
            cameBy + former?.cameByAmong(vault, shown, members).orEmpty(), members, former?.outSince(vault, members).orEmpty() + out, confirmed, former?.takeIf { it.vault == vault }?.along.orEmpty() - wanted, cut, mayBeCut, takenOut?.byId,
        )
    }

    /** What is said of [devices] of [vault], for another try: one that is out since is not forgotten, for whoever it let in may come yet. */
    private fun PlacesAgreed.chosenAmong(vault: String, devices: List<VaultDevice>) = PlacesChosen(vault, devices.ids(), without + places.outSince, confirmed, along)

    /** Null as long as there is something to answer, which is said or asked. */
    private fun agreed(): PlacesAgreed? {
        if (places.unanswered.isNotEmpty()) work.said = listOf(Said(Res.string.vault_devices_unanswered))
        return places.agreed()
    }

    private fun List<VaultDevice>.ids() = mapTo(LinkedHashSet()) { it.id }

    /** They are to be corrected, unless they were forgotten meanwhile. */
    private fun wrongWords() = if (words.isComplete) emptyList() else backToAddress(Res.string.vault_words_forgotten)

    private fun backToAddress(why: StringResource): List<Said> {
        step = StorageStep.ADDRESS
        return listOf(Said(why))
    }

    private fun done(origin: String?): List<Said> {
        connected = origin
        chosen = null
        leave()
        onChanged()
        return emptyList()
    }

    fun answer(device: VaultDevice, isKept: Boolean) {
        if (work.isBusy) return
        places.answer(device, isKept)
        if (places.unanswered.isEmpty()) work.said = emptyList()
    }

    fun join() {
        val vault = found ?: return
        if (work.isBusy) return
        val agreed = agreed() ?: return
        chosen = agreed.chosenAmong(vault.vault, vault.devices)
        val toAddAgain = places.toAddAgain(vault.devices)
        // Read again before another try: the vault may have changed, or taken this device in without its answer coming.
        work.start(onFailed = ::leaveFound) {
            val why = vault.restore(agreed.without, agreed.confirmed, agreed.along, isInPlace = goal != StorageGoal.JOIN).asRefusalOfStorage()
            if (why == null) return@start done(origin).also { this.toAddAgain = toAddAgain }
            leaveFound()
            listOf(Said(why))
        }
    }

    private fun leaveFound() {
        forgetVault()
        step = StorageStep.ADDRESS
    }

    /** One step back; false when there is none here. */
    fun back(): Boolean {
        when {
            step == StorageStep.START -> return false
            step == StorageStep.CODE -> backFromCode()
            step == StorageStep.SHOWN -> backFromShown()
            // The code was given to that address, if it was one: another one is shown.
            step == StorageStep.SHOWN_ADDRESS -> if (work.isBusy) stopPairing().also { showCode() } else backToShown()
            step == StorageStep.SCAN -> backFromScan()
            work.isBusy -> Unit
            places.leaveQuestion() -> Unit
            found != null || seen != null -> leaveFound()
            step == StorageStep.WORDS -> if (!words.back()) step = StorageStep.ADDRESS
            mayShow -> showCode()
            else -> close()
        }
        return true
    }

    /** Nobody but the other device can end the wait for it: this is the way out. */
    private fun backFromCode() {
        when {
            work.isBusy || met != null -> stopPairing()
            shortCode.isEmpty() -> step = StorageStep.ADDRESS
            else -> shortCode = ""
        }
        work.said = emptyList()
    }

    private fun backFromShown() {
        val wasMet = met != null
        stopPairing()
        work.said = emptyList()
        // Whoever said nothing of the codes yet may want another one.
        if (!wasMet) leave()
    }

    private fun backToShown() {
        work.said = emptyList()
        step = StorageStep.SHOWN
        shown?.let { waitFor(it::listen) }
    }

    private fun backFromScan() {
        if (work.isBusy || met != null) {
            stopPairing()
        } else {
            forgetRead()
            step = StorageStep.ADDRESS
        }
        work.said = emptyList()
    }

    /** The other device is told, or its user could still say yes to one that is not there any more. */
    private fun stopPairing() {
        val device = met
        work.stop()
        giveCodeUp()
        forgetRead()
        forgetVault()
        // Begun at once, for the screen may be going, and its scope with it.
        if (device != null) scope.launch(start = CoroutineStart.UNDISPATCHED) { device.refuse() }
        shortCode = ""
    }

    /** Whoever comes back to the app may be somebody else. What is being written goes on: it is all or nothing. */
    fun forget() {
        // What is being sent has its own.
        kept?.forget()
        if (step == StorageStep.CODE) {
            // The storage is not asked for anything once the app is left.
            val wasThere = work.isBusy || met != null || shortCode.isNotEmpty()
            stopPairing()
            if (wasThere) work.said = listOf(Said(Res.string.vault_code_forgotten))
            return
        }
        if (step == StorageStep.SHOWN || step == StorageStep.SHOWN_ADDRESS || step == StorageStep.SCAN) return forgetQrCode()
        val wereThere = found != null || seen != null || words.given.isNotEmpty() || words.letters.isNotEmpty()
        forgetVault()
        words.clear()
        if (work.isBusy || step == StorageStep.START) return
        code.clearText()
        step = StorageStep.ADDRESS
        if (wereThere) work.said = listOf(Said(Res.string.vault_words_forgotten))
    }

    /** That of either device. A camera that was only open stays for whoever went to allow it. */
    private fun forgetQrCode() {
        val wasThere = shown != null || met != null || leadsTo != null || work.isBusy
        if (step == StorageStep.SCAN && !wasThere) return
        stopPairing()
        step = if (step == StorageStep.SCAN) StorageStep.ADDRESS else StorageStep.SHOWN
        if (wasThere) work.said = listOf(Said(Res.string.vault_shown_forgotten))
    }

    fun close() {
        if (met != null) stopPairing()
        leave()
        work.said = emptyList()
    }

    private fun leave() {
        kept?.forget()
        giveCodeUp()
        forgetRead()
        shortCode = ""
        forgetVault()
        words.clear()
        code.clearText()
        step = StorageStep.START
    }

    private fun forgetVault() {
        found?.close()
        found = null
        met?.close()
        met = null
        seen = null
        places.clear()
    }
}
