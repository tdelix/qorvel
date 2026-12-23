package io.github.zimbrel.qorvel.tv.device

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.zimbrel.qorvel.core.net.HomeNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The network the device is on; null where nothing keeps the app away from it. */
internal val LocalHomeNetwork = staticCompositionLocalOf<HomeNetwork?> { null }

/**
 * Asks the user to let the app reach the home [network], when something there is wanted and the system keeps it away: never otherwise.
 * One question at a time; [launch] shows it.
 */
@Stable
internal class HomeNetworkAsk(private val network: HomeNetwork?, private val scope: CoroutineScope, private val launch: () -> Unit) {
    private var whenAnswered: ((isAllowed: Boolean) -> Unit)? = null

    /** The user said no here: only what they do themselves asks again. */
    private var isRefused by mutableStateOf(false)

    /** Does [then] once the user answered, whatever the answer: a refusal is told where it makes [host] fail. At once when there is nothing to ask. */
    fun before(host: String?, then: () -> Unit) {
        if (network == null || host == null || !network.isShut) return then()
        if (whenAnswered != null) return
        val go = { _: Boolean -> then() }
        whenAnswered = go
        scope.launch {
            if (network.isShutOff(host)) {
                launch()
            } else {
                whenAnswered = null
                then()
            }
        }
    }

    /** Something of the home network failed for it, without having been asked about: does [onAllowed] if the user allows it now. Asked once. */
    fun afterFailure(onAllowed: () -> Unit) {
        if (network?.isShut != true || isRefused || whenAnswered != null) return
        whenAnswered = { isAllowed -> if (isAllowed) onAllowed() }
        launch()
    }

    fun answered(isAllowed: Boolean) {
        isRefused = !isAllowed
        val go = whenAnswered
        whenAnswered = null
        go?.invoke(isAllowed)
    }
}

@Composable
internal fun rememberHomeNetworkAsk(): HomeNetworkAsk {
    val network = LocalHomeNetwork.current
    val scope = rememberCoroutineScope()
    if (network == null) return remember { HomeNetworkAsk(null, scope) {} }
    val made = remember { arrayOfNulls<HomeNetworkAsk>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { made[0]?.answered(it) }
    return remember(network, launcher) { HomeNetworkAsk(network, scope) { launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) } }.also { made[0] = it }
}

/** Whether the app is kept away from [host] now; read again each time the screen comes back in front, from the settings of the device or from the question. */
@Composable
internal fun isShutOff(host: String?): Boolean {
    val network = LocalHomeNetwork.current ?: return false
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isShutOff by produceState(false, network, host, lifecycle) { value = host != null && network.isShutOff(host) }
    return isShutOff
}
