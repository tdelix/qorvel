package io.github.zimbrel.qorvel.mobile

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import io.github.zimbrel.qorvel.tv.update.DeviceUpdates
import io.github.zimbrel.qorvel.tv.update.SelfUpdate
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.UpdateState
import io.github.zimbrel.qorvel.tv.update.isUnderWay
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.settings.UpdateSettings
import io.github.zimbrel.qorvel.ui.update.UpdateSheet
import io.github.zimbrel.qorvel.ui.update.updateMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The in-app update as the application that has these screens gives it, the same as on the TV: what is downloaded is checked in one place alone.
 *
 * @param apiUrl where releases are read, none in a build its store updates.
 * @param make makes it out of what looks for a newer version; null in a build its store updates.
 */
class UpdateParts(val apiUrl: () -> String?, val make: (scope: CoroutineScope, net: NetClient, check: suspend () -> UpdateCheck) -> SelfUpdate?)

/**
 * When the messages of [flow] are on the screen: never over what plays, unless the viewer asked for them. A version found meanwhile waits for the
 * end of it, or for the next time the app comes in front, where it is offered before anything plays. One that is there stays until it is
 * answered, and nothing plays by itself under it.
 *
 * @param isPlaying whether something plays, or is about to go on.
 * @param played tells each time that may have changed.
 */
internal class MobileUpdates(val flow: UpdateFlow, scope: CoroutineScope, private val isPlaying: () -> Boolean, played: Flow<*>) {
    private val shown = MutableStateFlow(false)
    val isShown: StateFlow<Boolean> = shown.asStateFlow()

    /** The version that waits for an answer. */
    val waiting: StateFlow<UpdateOffer?> = flow.state.map { (it as? UpdateState.Offered)?.offer }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Whether the viewer has to come back to what is on the screen, whoever asks who watches. */
    val isUnderWay: Boolean get() = flow.state.value.isUnderWay

    init {
        scope.launch { merge(flow.state, played).collect { look(isAsked = false) } }
    }

    /** The app comes in front: before its screens are told, which open a channel. */
    fun comesInFront() = look(isAsked = false)

    /** The viewer asks for what waits, over what plays too. */
    fun show() = look(isAsked = true)

    private fun look(isAsked: Boolean) {
        shown.value = flow.state.value != UpdateState.Idle && (shown.value || isAsked || !isPlaying())
    }

    /** What the settings show of it, and change for the whole device. */
    fun settings(versions: DeviceUpdates, data: AppData) = UpdateSettings(
        waiting, ::show, flow::search,
        takesTestVersions = {
            try {
                versions.takesTestVersions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The class alone: no message is trusted in a log.
                Log.w("QorvelUpdate", "channel not read: ${e::class.simpleName}")
                false
            }
        },
        takeTestVersions = { takes, pass -> data.settingTheDevice(pass) { versions.takeTestVersions(takes); true } },
    )
}

/** The messages of the update over the screens. A version is looked for once they are drawn, so as not to delay them, and each time the app is back. */
@Composable
internal fun UpdateMessages(graph: MobileGraph) {
    val updates = graph.updates ?: return
    val front by graph.inFront.collectAsState()
    LaunchedEffect(updates, front) {
        if (!front) return@LaunchedEffect
        withFrameNanos { }
        updates.flow.opened()
    }
    val isShown by updates.isShown.collectAsState()
    val isSmall by graph.inSmallWindow.collectAsState()
    val state by updates.flow.state.collectAsState()
    // No finger reaches inside the small window.
    if (isShown && !isSmall) updateMessage(state, updates.flow, LocalUiFormats.current::number)?.let { UpdateSheet(it) }
}
