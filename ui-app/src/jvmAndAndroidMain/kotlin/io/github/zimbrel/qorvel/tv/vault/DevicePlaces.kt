package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.backup.proposedPlaces
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.PlaceAnswers
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.owedTo

/** What the user agreed to of the places in a vault, that a vault may be written with: only [DevicePlaces.agreed] makes one. The three are as [DevicePlaces] has them. */
class PlacesAgreed internal constructor(val without: Set<String>, val confirmed: Confirmed, val along: Set<String>)

/** Which devices keep their place in a vault, while the user looks at them. What is shown is read here, and what is written comes by [agreed] alone. */
@Stable
class DevicePlaces {
    private var answers by mutableStateOf(PlaceAnswers())

    /** The identifiers of the devices that lose their place. */
    val without: Set<String> get() = answers.without

    /** Those that keep it by the answer to a question about them alone. */
    internal val confirmed: Confirmed get() = answers.confirmed - without

    /** Those of [without] that nothing was said of: they are only proposed to leave, or go with whoever let them in and stay when that one does. */
    internal val along: Set<String> get() = answers.along + answers.unsaid

    /** Those that the user is to answer for before anything goes on. */
    val unanswered: Set<String> get() = if (isEachAnswered) answers.unsaid else emptySet()

    /** Each device is answered for by one of two choices, as nothing that is proposed is worth agreeing to. */
    var isEachAnswered by mutableStateOf(false)
        private set

    /** Those that were taken out of the vault already, as this device knew: they are given their place back once that is confirmed. */
    var returning: Set<String> by mutableStateOf(emptySet())
        private set

    /** Those that the storage refuses for good, whether they keep their place or not. */
    private var cut: Set<String> by mutableStateOf(emptySet())

    /** Those that it may refuse: it was asked to, and did not answer. */
    private var mayBeCut: Set<String> by mutableStateOf(emptySet())

    /** Those that took this device out, or that the one which did let in: they are kept once that is confirmed as well. */
    var suspects: Set<String> by mutableStateOf(emptySet())
        private set

    /** The one of [suspects] that took this device out itself. */
    private var remover: String? = null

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

    /** Those that came by a device that the user took out, before or in this very list, whether they keep their place or not: not by one that is only proposed to leave. */
    val guests: Set<String> get() = cameBy + answers.takenAlong(members, outSince)

    /** [guests], and those that came by one that was out already and is proposed to leave again: it is told of these, and asked about alone once a question was. */
    val broughtIn: Set<String> get() = guests + members.owedTo(returning intersect without)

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
     * those that were [confirmed] before, but where the list itself is worth nothing: what is doubted of them since is asked before anything goes on.
     * Whoever is taken out from there on takes along those that it let in, as [members] tells. Those that are [cut] are to be added again, should they keep their place, and so may those that [mayBeCut]. [remover] is the one
     * by which this device was taken out, if it is known: it is asked about as such, even when it was kept as one that such a device let in.
     */
    fun propose(
        devices: List<VaultDevice>, from: DevicesFrom, returning: Set<String> = emptySet(), suspects: Set<String> = emptySet(), letInBy: List<String> = emptyList(), leaving: Set<String> = emptySet(),
        answered: Set<String> = emptySet(), cameBy: Set<String> = emptySet(), members: List<VaultMember> = emptyList(), outSince: Set<String> = emptySet(), confirmed: Confirmed = emptyMap(),
        along: Set<String> = emptySet(), cut: Set<String> = emptySet(), mayBeCut: Set<String> = emptySet(), remover: String? = null,
    ) {
        clear()
        val proposed = proposedPlaces(devices, from)
        val doubted = returning + suspects - confirmed.keys
        val guests = cameBy - confirmed.keys
        val without = proposed.leaving + doubted + leaving + guests
        // One that is out because of where the list was read, or of what is doubted of it, takes nobody along: the user said nothing of it.
        val said = leaving - along
        val unsaid = proposed.leaving - (answered - along) + (doubted - said) + ((leaving intersect along) - guests)
        answers = PlaceAnswers(without, along = guests - said - unsaid, confirmed = confirmed - without, unsaid = unsaid)
        isEachAnswered = proposed.unanswered.isNotEmpty()
        this.returning = returning
        this.suspects = suspects
        this.remover = remover
        this.cut = cut
        this.mayBeCut = mayBeCut - cut
        saidBefore = said
        this.letInBy = letInBy
        this.devices = devices
        this.members = members
        this.outSince = outSince
    }

    /** All that the user is to hear before saying that [device] keeps its place, in the order it is told in. */
    fun doubtsOf(device: VaultDevice): Set<Doubt> = setOfNotNull(
        Doubt.RETURNING.takeIf { device.id in returning },
        Doubt.REMOVER.takeIf { device.id in suspects && device.id == remover },
        Doubt.SUSPECT.takeIf { device.id in suspects && device.id != remover },
        Doubt.GUEST.takeIf { device.id in broughtIn },
        Doubt.LET_IN_BY.takeIf { device.id in letInBy },
    )

    /** Whether [device] keeps its place, or would, though the storage refuses it: it exchanges nothing until it is added again. */
    fun isToAddAgain(device: VaultDevice): Boolean = device.id in cut && isStaying(device)

    /** The same, when it is only known that the storage may refuse it. */
    fun mayBeToAddAgain(device: VaultDevice): Boolean = device.id in mayBeCut && isStaying(device)

    private fun isStaying(device: VaultDevice) = device.id !in without || device == toConfirm

    /** What was not told of [device] when the user said that it keeps its place, if that was ever asked. */
    private fun newsOf(device: VaultDevice): Set<Doubt> = doubtsOf(device) - answers.confirmed[device.id].orEmpty()

    /** Whether [device] keeps its place, or loses it. */
    fun answer(device: VaultDevice, isKept: Boolean) {
        last = device.id
        val isAsked = toConfirm != null
        val doubts = doubtsOf(device)
        toConfirm = device.takeIf { isKept && !isAsked && newsOf(it).isNotEmpty() }
        if (toConfirm != null) return
        answers = answers.answered(members, outSince, device.id, isKept, doubts)
        if (isInTurn) asksFirst()
    }

    /** What the vault is to be written with, whichever way it goes; null as long as the user has something to answer, which is then asked. */
    fun agreed(): PlacesAgreed? = if (unanswered.isNotEmpty() || asksFirst()) null else PlacesAgreed(without, confirmed, along)

    /** Whether there is a question to answer about a device that keeps its place before anything goes on: it is asked then, and the next one after its answer. */
    internal fun asksFirst(): Boolean {
        toConfirm = (letInBy.mapNotNull { next -> devices.find { it.id == next } } + devices).firstOrNull { it.id !in without && (it.id in letInBy || it.id in answers.confirmed) && newsOf(it).isNotEmpty() }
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
        remover = null
        cut = emptySet()
        mayBeCut = emptySet()
        saidBefore = emptySet()
        letInBy = emptyList()
        members = emptyList()
        outSince = emptySet()
        devices = emptyList()
        isInTurn = false
        toConfirm = null
        last = null
    }
}
