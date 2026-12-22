package io.github.zimbrel.qorvel.tv.vault

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.soon_help
import io.github.zimbrel.qorvel.resources.vault_keys_not_kept
import io.github.zimbrel.qorvel.resources.vault_open
import io.github.zimbrel.qorvel.resources.vault_title
import io.github.zimbrel.qorvel.resources.vault_unreadable
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.rememberStepBackPast
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/**
 * The vault of the household. No screen, menu, setting or gesture opens it: the encryption is to be reviewed first.
 *
 * It is hidden from screenshots, from the recordings of the screen and from the list of the recent apps as long as it shows: the words of the
 * recovery code come up in it.
 *
 * Where there is none, it makes one, step by step; the words are forgotten as the app is left.
 *
 * @param state null until it is known.
 * @param prepare the words of a new vault, for [VaultState.NONE] alone; null when none can be made after all.
 * @param onMade there is a vault from now on: [state] is to be read again.
 * @param onTop Back, or the arrow to the start, once there is no step to go back to.
 */
@Composable
internal fun VaultScreen(state: VaultState?, prepare: suspend () -> ShownWords?, onMade: () -> Unit, onTop: () -> Unit, modifier: Modifier = Modifier) {
    HiddenFromScreenshots()
    val currentPrepare by rememberUpdatedState(prepare)
    val currentOnMade by rememberUpdatedState(onMade)
    val currentOnTop by rememberUpdatedState(onTop)
    val scope = rememberCoroutineScope()
    val flow = remember { NewVaultFlow(scope, { currentPrepare() }) { currentOnMade() } }
    DisposableEffect(flow) { onDispose(flow::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { flow.restart() }
    val shown = if (flow.step == NewVaultStep.Made && state == VaultState.NONE) VaultState.OPEN else state
    val back = { if (shown != VaultState.NONE || !flow.back()) currentOnTop() }
    val currentBack by rememberUpdatedState(back)
    val detector = rememberGestureDetector { action, _ -> if (action == RemoteAction.GO_BACK) currentBack() }
    RemoteBack(RemoteContext.BROWSE, detector)
    val stepBack = rememberStepBackPast(back)
    Box(
        modifier.fillMaxSize().backgroundAround(null).testTag(VAULT_TAG).remoteKeys(RemoteContext.BROWSE, detector).onKeyEvent(stepBack::onKey),
    ) {
        Brand(Modifier.padding(start = 32.dp, top = 22.dp))
        val text = when (shown) {
            null -> null
            VaultState.NONE -> return@Box WithBoundedText { NewVaultPane(flow, onTop) }
            VaultState.KEYS_NOT_KEPT -> Res.string.vault_keys_not_kept
            VaultState.UNREADABLE -> Res.string.vault_unreadable
            VaultState.OPEN -> Res.string.vault_open
        }
        val focus = remember { FocusRequester() }
        LaunchedEffect(focus) { focus.requestFocus() }
        WithBoundedText {
            // Read in one go as the remote comes to it.
            Column(
                Modifier.padding(start = 235.dp, top = 150.dp).widthIn(max = 480.dp).focusRequester(focus).semantics(mergeDescendants = true) {}.focusable(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(Res.string.vault_title), color = CadranColors.Text, style = cadranTitle(30.sp))
                if (text != null) Text(stringResource(text), color = CadranColors.TextSecondary, style = cadranText(15.sp))
            }
            Text(
                helpWithArrows(Res.string.soon_help), Modifier.align(Alignment.BottomStart).padding(start = 235.dp, end = 20.dp, bottom = 6.dp),
                color = CadranColors.TextSecondary, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Has Android refuse to copy the picture of the window as long as this is shown. */
@Composable
private fun HiddenFromScreenshots() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val wasHidden = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (!wasHidden) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

internal const val VAULT_TAG = "vault"
