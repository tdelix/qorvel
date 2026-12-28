package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.Absence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration

/**
 * Whether the app asks who watches, kept in `device_setting` (this device only, never synchronised); it does not until it is chosen, nor for an
 * unreadable value. Every call blocks on the database.
 */
class WhoWatchesStore(private val settings: DeviceSettingStore) {
    fun load(): Boolean = settings.get(SETTING_KEY) == ON

    fun save(isOn: Boolean) = settings.put(SETTING_KEY, if (isOn) ON else "")

    companion object {
        const val SETTING_KEY = "ask_who_watches"
        private const val ON = "on"

        /** From how many profiles there is something to ask, and the option is offered. */
        const val PROFILES = 2
    }
}

/**
 * When the app asks who watches: as it opens and as it comes back after a long absence, before anything plays or is asked of a provider. It is
 * asked until it is answered, whatever becomes of the screen meanwhile.
 *
 * @param isOn the option, null until it is read.
 * @param profiles how many profiles there are; it may wait, and fail, as what it reads.
 * @param isNobody whether no profile is in use: it is asked then whatever the option says, and however few they are; known once [profiles] answered.
 * @param onChange [isAsked] changed, called at once.
 */
class WhoWatches(
    private val scope: CoroutineScope,
    elapsed: () -> Duration,
    private val isOn: StateFlow<Boolean?>,
    private val profiles: suspend () -> Int,
    private val isNobody: () -> Boolean = { false },
    private val onChange: () -> Unit = {},
) {
    private val asked = MutableStateFlow<Boolean?>(null)
    private val absence = Absence(elapsed)

    // Somebody came back after long, and was not asked yet.
    private var isDue = false

    /** Null as long as it is not known: nothing is to show nor to play then either. */
    val isAsked: StateFlow<Boolean?> = asked.asStateFlow()

    /** The app opens. */
    fun ask() {
        // Off, nothing waits and nothing changes on the screen.
        if (isOn.value == false && !isNobody()) return set(false)
        set(null)
        scope.launch {
            val isDue = try {
                // First: what it reads is what reads the option too.
                val count = profiles()
                isNobody() || (isOn.value == true && count >= WhoWatchesStore.PROFILES)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Whoever reads the same thing tells of it.
                false
            }
            // Unless it was answered, or known, meanwhile.
            if (asked.compareAndSet(null, isDue)) onChange()
        }
    }

    /** The app opens, in a process that may be there already, or that asked nothing yet: a question that waits is still the one to answer. */
    fun opened() {
        isDue = false
        if (asked.value != true) ask()
    }

    /** The app went behind everything else. */
    fun left() = absence.left()

    /** The app is back in front; [canAsk] is false when what shows is not to be left: the question is put off until [askIfDue]. */
    fun back(canAsk: Boolean = true) {
        if (absence.isLongAtReturn()) isDue = true
        if (canAsk) askIfDue()
    }

    /** What showed may be left: the question it put off, if any, is asked. */
    fun askIfDue() {
        if (isDue) opened()
    }

    /** The profile in use is no more: it is asked at once, over whatever shows. */
    fun lost() {
        isDue = false
        set(true)
    }

    fun answered() = set(false)

    private fun set(isAsked: Boolean?) {
        asked.value = isAsked
        onChange()
    }
}
