package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.LocalListShown
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.Unlocked
import io.github.zimbrel.qorvel.tv.organize.over
import io.github.zimbrel.qorvel.tv.organize.failure
import io.github.zimbrel.qorvel.tv.profiles.PinDialog
import kotlinx.coroutines.launch

private class Asked(val gesture: OrganizeGesture<Channel>, val done: Said)

/**
 * Writes the gestures of a panel of the settings, each with what [notice] says once it is done. From a child's profile the PIN is asked for
 * once, for as long as the panel is open and the app in front, or at each gesture when it [asksEachTime].
 */
@Composable
internal fun rememberGestures(organizer: ListOrganizer, notice: ListNotice, asksEachTime: Boolean = false): (OrganizeGesture<Channel>, Said) -> Unit {
    var pass by remember { mutableStateOf<PinPass?>(null) }
    var locked by remember { mutableStateOf<Asked?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        pass = null
        locked = null
    }
    val scope = rememberCoroutineScope()
    val sourceId = LocalListShown.current
    fun write(asked: Asked) {
        // Asked for here: a screen left at once would never start it.
        val end = organizer.write((pass?.let { Unlocked(asked.gesture, it) } ?: asked.gesture).over(sourceId))
        scope.launch {
            when (val ended = end.await()) {
                GestureEnd.Done, is GestureEnd.GroupMade, GestureEnd.GroupKept, GestureEnd.GroupRenamed -> notice.show(asked.done)
                GestureEnd.Locked -> locked = asked
                else -> ended.failure()?.let { notice.show(it) }
            }
        }
    }
    locked?.let { asked ->
        PinDialog(
            organizer.pin,
            // The app may be left while it is looked at.
            onRight = {
                if (locked === asked) {
                    locked = null
                    pass = it
                    write(asked)
                    if (asksEachTime) pass = null
                }
            },
            onCancel = { locked = null },
        )
    }
    return { gesture, done -> write(Asked(gesture, done)) }
}
