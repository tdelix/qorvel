package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.TwinAccess
import io.github.zimbrel.qorvel.core.sync.TwinMerge
import io.github.zimbrel.qorvel.core.sync.TwinProfiles
import io.github.zimbrel.qorvel.core.sync.TwinSources
import io.github.zimbrel.qorvel.core.sync.Twins
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.twins_changed
import io.github.zimbrel.qorvel.resources.twins_done_profiles
import io.github.zimbrel.qorvel.resources.twins_done_sources
import io.github.zimbrel.qorvel.resources.twins_locked
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** One of two that are probably the same: what tells it from the other. */
class Twin(val id: String, val name: String, val addedAt: Instant, val hasPin: Boolean = false)

/** [twins] as they are shown, never with what opens a source. [isBySerial]: what may differ of two sources is their serial number, not a password. */
class TwinPair(val twins: Twins, val kept: Twin, val gone: Twin, val isBySerial: Boolean = false)

/** The [pairs] to propose, and the profile in use when its PIN is asked for before anything of them is decided: [lockedBy], null when none is. */
class FoundTwins(val pairs: List<TwinPair>, val lockedBy: String? = null)

/** What the household has twice, as its screen needs it. What is decided goes on whatever becomes of the screen; it ends with null when it failed, nothing being changed. */
interface HouseholdTwins {
    /** Whether there is something to propose, now and as the sources and the profiles change. */
    val areThere: Flow<Boolean>

    /** Whether the user is to be told of them, once on this device: not before the first exchange of its vault is over, which brings what the others had. */
    val toTell: Flow<Boolean>

    /** The user was. */
    fun told()

    /** Null when they cannot be read. */
    suspend fun find(): FoundTwins?

    fun merge(twins: Twins, access: TwinAccess?, passes: Collection<PinPass>): Deferred<TwinMerge?>

    /** Keeps both for good, on every device. */
    fun keepBoth(twins: Twins, passes: Collection<PinPass>): Deferred<TwinMerge?>

    fun pin(profileId: String): PinSource
}

/** The PIN of [profileId] that is asked for; [twin] when it is one of the two profiles, which have the same name. */
class AskedPin(val profileId: String, val twin: Twin?)

/**
 * One proposal at a time, the first of those found as the screen opened or as the last decision was made: what comes meanwhile takes the place of nothing that
 * is being read. [given]: the PIN of a child's profile that led here. [onStop] has what plays of some sources left; [onLocked]: what opened the screen no longer does.
 */
@Stable
class TwinsFlow(
    private val scope: CoroutineScope,
    private val twins: HouseholdTwins,
    given: PinPass?,
    private val onStop: (sources: Set<String>) -> Unit,
    private val onLocked: () -> Unit,
) {
    private var found: FoundTwins? by mutableStateOf(null)
    val pair: TwinPair? get() = found?.pairs?.firstOrNull()

    /** They were looked for, and there may be none. */
    var isLookedFor by mutableStateOf(false)
        private set
    var isBusy by mutableStateOf(false)
        private set

    /** Which of the two sources opens is asked. */
    var isChoosing by mutableStateOf(false)
        private set
    var asked: AskedPin? by mutableStateOf(null)
        private set
    var said: Said? by mutableStateOf(null)
        private set

    /** Counts the decisions that ended: the remote is back where nothing is lost after each. */
    var ended by mutableIntStateOf(0)
        private set

    private val passes = listOfNotNull(given).associateByTo(mutableMapOf()) { it.profileId }
    private var onceUnlocked: () -> Unit = {}

    suspend fun look() {
        val now = twins.find()
        found = now
        if (now == null) said = Said(Res.string.profiles_failed)
        isLookedFor = true
    }

    fun merge() = merge(access = null)

    fun choose(access: TwinAccess) = merge(access)

    private fun merge(access: TwinAccess?) {
        val pair = pair ?: return
        val ofPair = if (pair.twins is TwinProfiles) listOf(pair.kept, pair.gone).filter { it.hasPin } else emptyList()
        unlocked(ofPair) {
            // Before the first call: with nothing to ask, it merges at once.
            if (pair.twins is TwinSources) onStop(setOf(pair.kept.id, pair.gone.id))
            decide(pair, Said(if (pair.twins is TwinSources) Res.string.twins_done_sources else Res.string.twins_done_profiles, isFault = false)) { twins.merge(pair.twins, access, it) }
        }
    }

    fun keepBoth() {
        val pair = pair ?: return
        unlocked(emptyList()) { decide(pair, whenDone = null) { twins.keepBoth(pair.twins, it) } }
    }

    /** Runs [act] once the PIN of the profile in use, if it takes one, and those of the profiles [ofPair] are given, one after the other. */
    private fun unlocked(ofPair: List<Twin>, act: () -> Unit) {
        if (isBusy) return
        val missing = (listOfNotNull(found?.lockedBy) + ofPair.map { it.id }).firstOrNull { it !in passes }
        if (missing == null) return act()
        onceUnlocked = { unlocked(ofPair, act) }
        asked = AskedPin(missing, ofPair.firstOrNull { it.id == missing })
    }

    /** Nothing for a code that was still being looked at as the app was left: the question is gone. */
    fun unlock(pass: PinPass) {
        if (asked?.profileId != pass.profileId) return
        asked = null
        passes[pass.profileId] = pass
        onceUnlocked()
    }

    fun giveUpPin() {
        asked = null
    }

    private fun decide(pair: TwinPair, whenDone: Said?, ask: (Collection<PinPass>) -> Deferred<TwinMerge?>) {
        said = null
        isBusy = true
        val end = ask(passes.values.toList())
        scope.launch {
            val outcome = end.await()
            isChoosing = outcome == TwinMerge.ACCESS_TO_CHOOSE
            when (outcome) {
                TwinMerge.DONE -> said = whenDone
                TwinMerge.ACCESS_TO_CHOOSE -> Unit
                TwinMerge.NOT_TWINS -> said = Said(Res.string.twins_changed)
                // The profile in use is no longer the one whose PIN was given, or one of the two was just given one.
                TwinMerge.LOCKED -> if (pair.twins is TwinSources) onLocked() else {
                    passes.clear()
                    said = Said(Res.string.twins_locked)
                }
                TwinMerge.CLOCK_REFUSED -> said = Said(Res.string.vault_backup_clock)
                null -> said = Said(Res.string.profiles_failed)
            }
            if (!isChoosing) look()
            isBusy = false
            ended++
        }
    }

    /** One step back; false when there is none, and the screen is to be left. Out of the question, both sources stay as they are. */
    fun back(): Boolean = (isChoosing && !isBusy).also { if (it) isChoosing = false }

    /** Whoever comes back to the app may be somebody else. */
    fun forget() {
        passes.clear()
        asked = null
        isChoosing = false
    }
}
