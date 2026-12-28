package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.backup.proposedPlaces

/** Which devices keep their place in a vault, while the user looks at them. */
@Stable
internal class DevicePlaces {
    /** The identifiers of the devices that lose their place. */
    var without: Set<String> by mutableStateOf(emptySet())
        private set

    /** Those that the user is to answer for before anything goes on. */
    var unanswered: Set<String> by mutableStateOf(emptySet())
        private set

    /** Each device is answered for by one of two choices, as nothing that is proposed is worth agreeing to. */
    var isEachAnswered by mutableStateOf(false)
        private set

    /** Those that were taken out of the vault already, as this device knew: they are given their place back once that is confirmed. */
    var returning: Set<String> by mutableStateOf(emptySet())
        private set

    /** Those that took this device out, or that the one which did let in: they are kept once that is confirmed as well. */
    var suspects: Set<String> by mutableStateOf(emptySet())
        private set

    /** Those that came by a device that the user took out: they are kept once that is confirmed too. */
    var cameBy: Set<String> by mutableStateOf(emptySet())
        private set

    /** Those that let in the device by which this one was taken out, the nearest first: each keeps its place unless the user says otherwise, once that is confirmed too. */
    private var letInBy: List<String> = emptyList()

    /** Those of them that were not answered for yet, and are to be before anything goes on. */
    private var toAsk: Set<String> = emptySet()

    /** The devices that are looked at. */
    private var devices: List<VaultDevice> = emptyList()

    /** The question that is there came by [asksFirst]: the next one follows its answer. */
    private var isInTurn = false

    /** The one of [returning], [suspects], [cameBy] or [letInBy] that is to be answered for once more: nothing changed of it yet. */
    var toConfirm: VaultDevice? by mutableStateOf(null)
        private set

    /** The device that was answered for last, for the remote to come back to it. */
    var last: String? = null
        private set

    /**
     * Starts from what is proposed for [devices]: those [returning], the [suspects] and those that [cameBy] another lose their place too, and so do those of [leaving];
     * those that are [answered] for already need no other answer. [letInBy] keep their own unless the user says otherwise.
     */
    fun propose(devices: List<VaultDevice>, from: DevicesFrom, returning: Set<String> = emptySet(), suspects: Set<String> = emptySet(), letInBy: List<String> = emptyList(), leaving: Set<String> = emptySet(), answered: Set<String> = emptySet(), cameBy: Set<String> = emptySet()) {
        clear()
        val proposed = proposedPlaces(devices, from)
        without = proposed.leaving + returning + suspects + leaving + cameBy
        unanswered = proposed.unanswered - answered
        isEachAnswered = proposed.unanswered.isNotEmpty()
        this.returning = returning
        this.suspects = suspects
        this.cameBy = cameBy
        this.letInBy = letInBy
        this.devices = devices
        toAsk = letInBy.toSet()
    }

    /** Whether [device] keeps its place, or loses it. */
    fun answer(device: VaultDevice, isKept: Boolean) {
        last = device.id
        val isConfirmed = toConfirm != null
        toConfirm = device.takeIf { isKept && !isConfirmed && it.id in returning + suspects + cameBy + letInBy && it.id in without }
        if (toConfirm != null) return
        without = if (isKept) without - device.id else without + device.id
        unanswered -= device.id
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
        without = emptySet()
        unanswered = emptySet()
        isEachAnswered = false
        returning = emptySet()
        suspects = emptySet()
        cameBy = emptySet()
        letInBy = emptyList()
        toAsk = emptySet()
        devices = emptyList()
        isInTurn = false
        toConfirm = null
        last = null
    }
}
