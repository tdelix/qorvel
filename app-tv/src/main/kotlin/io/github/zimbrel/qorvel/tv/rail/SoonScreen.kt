package io.github.zimbrel.qorvel.tv.rail

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.soon_help
import io.github.zimbrel.qorvel.resources.soon_movies
import io.github.zimbrel.qorvel.resources.soon_series
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/**
 * In the place of [entry], films or series, until the app has them: it says so, and asks nothing of any source.
 *
 * @param onTop Back, or the arrow to the start: only the rail is above.
 * @param hasRemote false while the rail over it has the keys.
 * @param inset where the channel that plays on under it has its picture: nothing is painted there.
 */
@Composable
internal fun SoonScreen(entry: RailEntry, onTop: () -> Unit, modifier: Modifier = Modifier, hasRemote: Boolean = true, inset: LiveInset? = null) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus, hasRemote) { if (hasRemote) focus.requestFocus() }
    val currentOnTop by rememberUpdatedState(onTop)
    val detector = rememberGestureDetector { action, _ -> if (action == RemoteAction.GO_BACK) currentOnTop() }
    RemoteBack(RemoteContext.BROWSE, detector)
    val stepBack = rememberStepBack(onTop)
    Box(modifier.fillMaxSize().backgroundAround(inset).testTag(SOON_TAG).remoteKeys(RemoteContext.BROWSE, detector).onKeyEvent(stepBack::onKey)) {
        Brand(Modifier.padding(start = 32.dp, top = 22.dp))
        WithBoundedText {
            // Read in one go as the remote comes to it.
            Column(
                Modifier.padding(start = 235.dp, top = 190.dp).widthIn(max = 360.dp).focusRequester(focus).semantics(mergeDescendants = true) {}.focusable(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(entry.title), color = CadranColors.Text, style = cadranTitle(30.sp))
                Text(
                    stringResource(if (entry == RailEntry.SERIES) Res.string.soon_series else Res.string.soon_movies),
                    color = CadranColors.TextSecondary, style = cadranText(15.sp),
                )
            }
            if (hasRemote) {
                Text(
                    helpWithArrows(Res.string.soon_help), Modifier.align(Alignment.BottomStart).padding(start = 235.dp, end = 20.dp, bottom = 6.dp),
                    color = CadranColors.TextSecondary, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal const val SOON_TAG = "soon"
