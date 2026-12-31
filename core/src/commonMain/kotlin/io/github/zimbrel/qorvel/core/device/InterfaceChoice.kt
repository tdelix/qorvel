package io.github.zimbrel.qorvel.core.device

import kotlinx.coroutines.flow.StateFlow

/** The two interfaces of the app: the one of a remote, and the one of a finger, for a phone and a tablet. */
enum class AppInterface(internal val key: String) {
    TV("tv"), TOUCH("touch");

    internal companion object {
        fun of(key: String?): AppInterface? = entries.find { it.key == key }
    }
}

/** An interface to be tried once: the one before comes back unless the user keeps it. */
data class InterfaceTrial(
    val tried: AppInterface,
    /** Whether it comes from the device itself: to keep it keeps « automatic » too. */
    val isAutomatic: Boolean = false,
    /** Whether the app has already started on it. */
    val hasStarted: Boolean = false,
)

/**
 * Which interface this device opens. A trial is told by its starts, never by the hour, which may change between two of them: one that is found
 * started was not kept, whatever ended the app, and the interface before it is opened.
 */
data class InterfaceState(
    /** What the device was recognised as, or what the user answered; null as long as neither is known. */
    val detected: AppInterface? = null,
    /** What the user chose; null for automatic. */
    val choice: AppInterface? = null,
    val trial: InterfaceTrial? = null,
) {
    /** The interface without any trial; null when the device is still to be recognised. */
    val settled: AppInterface? get() = choice ?: detected

    /** Whether the interface on the screen is a trial: the user is to be asked. */
    val isTried: Boolean get() = trial?.hasStarted == true

    /** The interface on the screen, once the start was told by [atStart]. */
    val opened: AppInterface? get() = trial?.takeIf { it.hasStarted }?.tried ?: settled

    /** The state of a start of the app, to be written before anything is drawn. */
    fun atStart(): InterfaceState = when {
        trial == null -> this
        trial.hasStarted -> copy(trial = null)
        else -> copy(trial = trial.copy(hasStarted = true))
    }

    /**
     * The user chose [wanted] in the settings, null for automatic, which opens what the device was just [recognised] as, or without an answer
     * what it was before. With a [trial] in the result the app is to start again; without one the interface is the same, and stays.
     */
    fun choose(wanted: AppInterface?, recognised: AppInterface? = null): InterfaceState {
        val next = wanted ?: recognised ?: detected ?: return this
        val trial = InterfaceTrial(next, isAutomatic = wanted == null)
        return if (next == settled) copy(trial = trial).keep() else copy(trial = trial)
    }

    /**
     * What the settings show, the device being [recognised] now, or not. The app that was there before it knew two interfaces stays that of the TV:
     * on a phone nobody chose it, and « automatic » is the other one. An interface being tried shows as the one in use.
     */
    fun setting(recognised: AppInterface?): InterfaceSetting = with(if (isTried) keep() else this) {
        InterfaceSetting(
            chosen = choice ?: detected?.takeIf { recognised != null && it != recognised },
            automatic = recognised ?: detected ?: AppInterface.TV,
        )
    }

    /** The user keeps the interface tried. */
    fun keep(): InterfaceState = when {
        trial == null -> this
        trial.isAutomatic -> InterfaceState(detected = trial.tried)
        else -> InterfaceState(detected, choice = trial.tried)
    }

    /** The user goes back, or did not answer in time. */
    fun giveUp(): InterfaceState = copy(trial = null)

    /** What is written of it: nothing for what is absent. */
    fun values(): Map<String, String> = buildMap {
        detected?.let { put(DETECTED, it.key) }
        choice?.let { put(CHOICE, it.key) }
        trial?.let {
            put(TRIAL, it.tried.key)
            if (it.isAutomatic) put(TRIAL_AUTOMATIC, true.toString())
            if (it.hasStarted) put(TRIAL_STARTED, true.toString())
        }
    }

    companion object {
        private const val DETECTED = "detected"
        private const val CHOICE = "choice"
        private const val TRIAL = "trial"
        private const val TRIAL_AUTOMATIC = "trialAutomatic"
        private const val TRIAL_STARTED = "trialStarted"

        /** What was written; an unknown value counts as an absent one. */
        fun of(values: Map<String, String>): InterfaceState = InterfaceState(
            detected = AppInterface.of(values[DETECTED]),
            choice = AppInterface.of(values[CHOICE]),
            trial = AppInterface.of(values[TRIAL])?.let { InterfaceTrial(it, values.isTrue(TRIAL_AUTOMATIC), values.isTrue(TRIAL_STARTED)) },
        )

        private fun Map<String, String>.isTrue(key: String): Boolean = this[key] == true.toString()
    }
}

/** Which interface the user has: the one [chosen], null for automatic, which gives [automatic] on this device. */
data class InterfaceSetting(val chosen: AppInterface?, val automatic: AppInterface)

/** The interface of this device as the settings change it. */
interface InterfaceChoices {
    val setting: StateFlow<InterfaceSetting>

    /** Whether [wanted], null for automatic, is written. The app starts again by itself where that opens another interface. */
    suspend fun choose(wanted: AppInterface?): Boolean
}

/** Where the state is kept: on this device alone, out of the database, as it is read before anything opens that. */
interface InterfaceStore {
    fun load(): InterfaceState

    /** Whether it is on the disk, once this returns. */
    fun save(state: InterfaceState): Boolean

    /** The state this start of the app opens on. A trial that cannot be written is not begun: nothing would end it. */
    fun start(): InterfaceState {
        val written = load()
        val next = written.atStart()
        return if (next == written || save(next)) next else written.giveUp()
    }
}
