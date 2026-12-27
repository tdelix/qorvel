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

    /** The one that let in the device by which this one was taken out: it keeps its place unless the user says otherwise, once that is confirmed too. */
    var letInBy: String? by mutableStateOf(null)
        private set

    /** That one was not answered for yet, and is to be before anything goes on. */
    private var isLetInByUnconfirmed = false

    /** The one of [returning], [suspects] or [letInBy] that is to be answered for once more: nothing changed of it yet. */
    var toConfirm: VaultDevice? by mutableStateOf(null)
        private set

    /** The device that was answered for last, for the remote to come back to it. */
    var last: String? = null
        private set

    /**
     * Starts from what is proposed for [devices]: those [returning] and the [suspects] lose their place too, and so do those of [leaving];
     * those that are [answered] for already need no other answer. [letInBy] keeps its own unless the user says otherwise.
     */
    fun propose(devices: List<VaultDevice>, from: DevicesFrom, returning: Set<String> = emptySet(), suspects: Set<String> = emptySet(), letInBy: String? = null, leaving: Set<String> = emptySet(), answered: Set<String> = emptySet()) {
        clear()
        val proposed = proposedPlaces(devices, from)
        without = proposed.leaving + returning + suspects + leaving
        unanswered = proposed.unanswered - answered
        isEachAnswered = proposed.unanswered.isNotEmpty()
        this.returning = returning
        this.suspects = suspects
        this.letInBy = letInBy
        isLetInByUnconfirmed = letInBy != null
    }

    /** Whether [device] keeps its place, or loses it. */
    fun answer(device: VaultDevice, isKept: Boolean) {
        last = device.id
        val isConfirmed = toConfirm != null
        toConfirm = device.takeIf { isKept && !isConfirmed && (it.id in returning + suspects || it.id == letInBy) && it.id in without }
        if (toConfirm != null) return
        without = if (isKept) without - device.id else without + device.id
        unanswered -= device.id
        if (device.id == letInBy) isLetInByUnconfirmed = false
    }

    /** Whether there is a question to answer about one of [devices] before anything goes on: it is asked then. */
    fun asksFirst(devices: List<VaultDevice>): Boolean {
        toConfirm = devices.find { it.id == letInBy && it.id !in without }?.takeIf { isLetInByUnconfirmed } ?: return false
        last = letInBy
        return true
    }

    /** The question is left without an answer; false when there is none. */
    fun leaveQuestion(): Boolean = (toConfirm != null).also { toConfirm = null }

    fun clear() {
        without = emptySet()
        unanswered = emptySet()
        isEachAnswered = false
        returning = emptySet()
        suspects = emptySet()
        letInBy = null
        isLetInByUnconfirmed = false
        toConfirm = null
        last = null
    }
}
