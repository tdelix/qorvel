package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.backup.proposedPlaces
import io.github.zimbrel.qorvel.core.vault.PlaceAnswers
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.owedTo

/** Which devices keep their place in a vault, while the user looks at them. */
@Stable
class DevicePlaces {
    private var answers by mutableStateOf(PlaceAnswers())

    /** The identifiers of the devices that lose their place. */
    val without: Set<String> get() = answers.without

    /** Those that keep it by the answer to a question about them alone. */
    val confirmed: Set<String> get() = answers.confirmed

    /** Those of [without] that nothing was said of: they go with whoever let them in, and stay when that one does. */
    val along: Set<String> get() = answers.along

    /** Those that the user is to answer for before anything goes on. */
    val unanswered: Set<String> get() = if (isEachAnswered) answers.unsaid else emptySet()

    /** Each device is answered for by one of two choices, as nothing that is proposed is worth agreeing to. */
    var isEachAnswered by mutableStateOf(false)
        private set

    /** Those that were taken out of the vault already, as this device knew: they are given their place back once that is confirmed. */
    var returning: Set<String> by mutableStateOf(emptySet())
        private set

    /** Those that took this device out, or that the one which did let in: they are kept once that is confirmed as well. */
    var suspects: Set<String> by mutableStateOf(emptySet())
        private set

    /** Those that the user took out by a former try, and not for the only reason that whoever let them in was. */
    private var saidBefore: Set<String> = emptySet()

    /** Those that came by a device that the user took out before these were shown, as long as it is out: they are kept once that is confirmed too. */
    val cameBy: Set<String> get() = members.owedTo(outSince + (saidBefore intersect without))

    /** Those that let in the device by which this one was taken out, the nearest first: each keeps its place unless the user says otherwise, once that is confirmed too. */
    var letInBy: List<String> = emptyList()
        private set

    /** Every device that the vault names, for who let another one in. */
    private var members: List<VaultMember> = emptyList()

    /** Those that the user wanted out before these were shown, and that somebody else took out since. */
    var outSince: Set<String> = emptySet()
        private set

    /** Those that came by a device that the user took out, before or in this very list, whether they keep their place or not. */
    val guests: Set<String> get() = cameBy + answers.takenAlong(members, outSince)

    /** Those of them that were not answered for yet, and are to be before anything goes on. */
    private var toAsk: Set<String> = emptySet()

    /** The devices that are looked at. */
    private var devices: List<VaultDevice> = emptyList()

    /** The question that is there came by [asksFirst]: the next one follows its answer. */
    private var isInTurn = false

    /** The one of [returning], [suspects], [guests] or [letInBy] that is to be answered for once more: nothing changed of it yet. */
    var toConfirm: VaultDevice? by mutableStateOf(null)
        private set

    /** The device that was answered for last, for the remote to come back to it. */
    var last: String? = null
        private set

    /**
     * Starts from what is proposed for [devices]: those [returning], the [suspects] and those that [cameBy] another lose their place too, and so do those of [leaving],
     * of which those [along] stay when whoever let them in does. Those that are [answered] for already need no other answer. [letInBy] keep their own unless the user says otherwise, and so do
     * those that were [confirmed] before, whatever is doubted of them, but where the list itself is worth nothing.
     * Whoever is taken out from there on takes along those that it let in, as [members] tells.
     */
    fun propose(
        devices: List<VaultDevice>, from: DevicesFrom, returning: Set<String> = emptySet(), suspects: Set<String> = emptySet(), letInBy: List<String> = emptyList(), leaving: Set<String> = emptySet(),
        answered: Set<String> = emptySet(), cameBy: Set<String> = emptySet(), members: List<VaultMember> = emptyList(), outSince: Set<String> = emptySet(), confirmed: Set<String> = emptySet(),
        along: Set<String> = emptySet(),
    ) {
        clear()
        val proposed = proposedPlaces(devices, from)
        val doubted = returning + suspects - confirmed
        val without = proposed.leaving + doubted + leaving + cameBy
        // One that is out because of where the list was read takes nobody along: the user said nothing of it.
        val said = leaving - along
        val unsaid = proposed.leaving - (answered - along)
        answers = PlaceAnswers(without, along = cameBy - said - doubted - unsaid, confirmed = confirmed - without, unsaid = unsaid)
        isEachAnswered = proposed.unanswered.isNotEmpty()
        this.returning = returning
        this.suspects = suspects
        saidBefore = said
        this.letInBy = letInBy
        this.devices = devices
        this.members = members
        this.outSince = outSince
        toAsk = letInBy.toSet() - this.confirmed
    }

    /** Whether [device] keeps its place, or loses it. */
    fun answer(device: VaultDevice, isKept: Boolean) {
        last = device.id
        val isAsked = toConfirm != null
        val isDoubtful = device.id in returning + suspects + guests + letInBy
        toConfirm = device.takeIf { isKept && isDoubtful && !isAsked && it.id in without }
        if (toConfirm != null) return
        answers = answers.answered(members, outSince, device.id, isKept, isConfirmed = isKept && isDoubtful)
        toAsk -= device.id
        if (isInTurn) asksFirst()
    }

    /** Whether there is a question to answer about a device that keeps its place before anything goes on: it is asked then, and the next one after its answer. */
    fun asksFirst(): Boolean {
        toConfirm = letInBy.firstOrNull { it in toAsk && it !in without }?.let { next -> devices.find { it.id == next } }
        isInTurn = toConfirm != null
        toConfirm?.let { last = it.id }
        return isInTurn
    }

    /** The question is left without an answer; false when there is none. */
    fun leaveQuestion(): Boolean = (toConfirm != null).also {
        toConfirm = null
        isInTurn = false
    }

    fun clear() {
        answers = PlaceAnswers()
        isEachAnswered = false
        returning = emptySet()
        suspects = emptySet()
        saidBefore = emptySet()
        letInBy = emptyList()
        members = emptyList()
        outSince = emptySet()
        toAsk = emptySet()
        devices = emptyList()
        isInTurn = false
        toConfirm = null
        last = null
    }
}
