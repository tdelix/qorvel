package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.Unlocked
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What a gesture is about, as it was called when it was asked for: it may be gone from the list by the time that is told. [former] is what a renamed [channel], or group, was called before. */
data class Named(val channel: String? = null, val group: String? = null, val isGone: Boolean = false, val former: String? = null)

internal fun ItemMenu.named(entry: ItemEntry) = Named(channel?.name, if (entry is AddToGroup) entry.group.name else group.name)

/** What [entry] of this menu changes; null for an entry that leads elsewhere. */
fun ItemMenu.gesture(entry: ItemEntry): OrganizeGesture<Channel>? {
    val its = channel?.channel
    return when (entry) {
        is AddToGroup -> its?.let { OrganizeGesture.AddToGroup(entry.group.key, it) }
        is AlsoAt, ItemAction.PROGRAMMES, ItemAction.HIDDEN_ITEMS, ItemAction.SELECT, ItemAction.MOVE, ItemAction.TICK_ALL, ItemAction.CHOOSE_ENGINE, ItemAction.SEPARATE_VARIANT -> null
        ItemAction.REGROUP_VARIANTS -> its?.let { OrganizeGesture.SetAlone(it, isAlone = false) }
        ItemAction.ADD_FAVOURITE -> its?.let { OrganizeGesture.AddFavourite(it) }
        ItemAction.REMOVE_FAVOURITE -> its?.let { OrganizeGesture.RemoveFavourite(it) }
        ItemAction.REMOVE_FROM_RECENT -> its?.let { OrganizeGesture.RemoveFromRecent(setOf(it)) }
        ItemAction.REMOVE_FROM_GROUP -> its?.let { OrganizeGesture.RemoveFromGroup(group.key, it) }
        ItemAction.NEW_GROUP -> OrganizeGesture.NewGroup(its)
        ItemAction.RENAME -> if (its == null) OrganizeGesture.RenameGroup(group.key) else OrganizeGesture.RenameChannel(its)
        ItemAction.CHANGE_LOGO -> its?.let { OrganizeGesture.ChangeLogo(it) }
        ItemAction.DELETE_GROUP -> OrganizeGesture.DeleteGroup(group.key)
        ItemAction.HIDE_CHANNEL -> its?.let { OrganizeGesture.HideChannel(it) }
        ItemAction.HIDE_GROUP -> when (val container = OrderContainer.decode(group.key)) {
            // The same item as from one of its channels.
            is Country -> OrganizeGesture.HideCountry(container.code)
            is Theme -> OrganizeGesture.HideTheme(container.code)
            // Hidden as its provider delivers it, which the gestures on several items alone do.
            is ProviderGroup -> OrganizeGesture.HideAll(emptySet(), setOf(group.key))
            else -> OrganizeGesture.HideGroup(group.key)
        }
        ItemAction.HIDE_COUNTRY -> channel?.place?.let { OrganizeGesture.HideCountry(it.country) }
        ItemAction.HIDE_THEME -> channel?.place?.let { OrganizeGesture.HideTheme(it.theme) }
    }
}

/**
 * The changes the viewer makes to the list, one after the other: what they still lack, a name or the PIN of the profile, and what came of the
 * last one, told for a while. One that hides or deletes can be taken back as long as it is told.
 *
 * @param write carries a change out, whatever becomes of the screen.
 */
class ListEdits(private val scope: CoroutineScope, private val write: (OrganizeGesture<Channel>) -> Deferred<GestureEnd>) {

    /** That [gesture] ended so; [named] is what it was about. */
    data class Told(val gesture: OrganizeGesture<Channel>, val end: GestureEnd, val named: Named) {
        val isDone: Boolean get() = end == GestureEnd.Done || end is GestureEnd.GroupMade

        /** What takes it back: a group made of several channels is, by what its name was asked for. */
        internal val undoable: OrganizeGesture.Undoable<Channel>?
            get() = (if (gesture is Given) gesture.gesture as? OrganizeGesture.Batch<Channel> else gesture as? OrganizeGesture.Undoable<Channel>)?.takeIf { isDone }
        val offersUndo: Boolean get() = undoable != null
    }

    private class Asked(val gesture: OrganizeGesture<Channel>, val named: Named)

    private val mutableTold = MutableStateFlow<Told?>(null)
    private val mutableNaming = MutableStateFlow<OrganizeGesture.Asking<Channel>?>(null)
    private val mutableLocked = MutableStateFlow<OrganizeGesture<Channel>?>(null)
    private val mutableWriting = MutableStateFlow(false)
    private var naming = Named()
    private var locked: Asked? = null

    // Given for what comes next too, as long as the hidden items are shown.
    private var kept: PinPass? = null
    private var last: Asked? = null
    private var showing: Job? = null

    val told: StateFlow<Told?> = mutableTold.asStateFlow()

    /** Whether the last change is still being written: asked for twice, taking it back would give nothing back. */
    val isWriting: StateFlow<Boolean> = mutableWriting.asStateFlow()

    /** What waits for a name, to be given by [name]. */
    val toName: StateFlow<OrganizeGesture.Asking<Channel>?> = mutableNaming.asStateFlow()

    /** What waits for the PIN of the profile, to be given by [unlock]. */
    val toUnlock: StateFlow<OrganizeGesture<Channel>?> = mutableLocked.asStateFlow()

    fun make(gesture: OrganizeGesture<Channel>, named: Named = Named()) {
        if (gesture is OrganizeGesture.Asking) {
            naming = named
            mutableNaming.value = gesture
        } else {
            carryOut(Asked(gesture, named), given = null)
        }
    }

    /** The name asked for; null for the one of the provider. */
    fun name(text: String?) {
        val gesture = mutableNaming.value ?: return
        mutableNaming.value = null
        carryOut(Asked(Given(gesture, text), naming), given = null)
    }

    /** [pass] is that of the PIN; once it [isKept], the next changes do without another, until it is forgotten. */
    fun unlock(pass: PinPass, isKept: Boolean = false) {
        val asked = locked ?: return
        forgetLocked()
        if (isKept) kept = pass
        carryOut(asked, pass)
    }

    fun forgetPin() {
        kept = null
    }

    /** Takes back what is told, as long as it is. */
    fun undo() {
        val told = mutableTold.value ?: return
        carryOut(Asked(OrganizeGesture.Undo(told.undoable ?: return), told.named), given = null)
    }

    /** Tells that [gesture] cannot be made as it was asked for, nothing being written. */
    fun refuse(gesture: OrganizeGesture<Channel>, named: Named = Named()) {
        last = null
        mutableWriting.value = false
        tell(Told(gesture, GestureEnd.Failed, named))
    }

    /** The viewer gives up what was asked of him. */
    fun cancel() {
        mutableNaming.value = null
        forgetLocked()
    }

    /** The app is left: whoever comes back may not be the one who was asked, nor the one to take anything back. */
    fun leave() {
        cancel()
        forgetPin()
        showing?.cancel()
        mutableTold.value = null
        // What is still being written goes on; how it ends is told to nobody.
        last = null
    }

    private fun forgetLocked() {
        locked = null
        mutableLocked.value = null
    }

    private fun carryOut(asked: Asked, given: PinPass?) {
        val pass = given ?: kept
        last = asked
        showing?.cancel()
        mutableTold.value = null
        mutableWriting.value = true
        // Asked for here: a screen left at once would never start it.
        val end = write(if (pass == null) asked.gesture else Unlocked(asked.gesture, pass))
        scope.launch {
            val ended = end.await()
            // Another one came since, whose end is the one to tell: only that one can be taken back.
            // The app left since, there is none.
            if (last !== asked) {
                if (last == null) mutableWriting.value = false
                return@launch
            }
            mutableWriting.value = false
            if (ended == GestureEnd.Locked) {
                locked = asked
                mutableLocked.value = asked.gesture
                return@launch
            }
            tell(Told(asked.gesture, ended, asked.named))
        }
    }

    private fun tell(told: Told) {
        showing?.cancel()
        mutableTold.value = told
        showing = scope.launch {
            delay(TOLD_FOR)
            mutableTold.value = null
        }
    }

    companion object {
        val TOLD_FOR = 8.seconds
    }
}
