package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.idle_stop_left
import io.github.zimbrel.qorvel.resources.idle_stop_title
import io.github.zimbrel.qorvel.resources.idle_stop_touch
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import kotlin.time.Duration
import org.jetbrains.compose.resources.stringResource

/**
 * Over any screen: in how long playback stops, [left], unless the window is touched, wherever that is: the touch does nothing else. Where no
 * finger reaches ([isSmall], the small window of the system) the time alone is said.
 */
@Composable
fun IdleWarning(left: Duration, onTouch: () -> Unit, modifier: Modifier = Modifier, isSmall: Boolean = false) {
    val currentOnTouch by rememberUpdatedState(onTouch)
    val seconds = stringResource(Res.string.idle_stop_left, LocalUiFormats.current.number((left.inWholeMilliseconds + 999) / 1000))
    if (isSmall) {
        Box(modifier.fillMaxSize().padding(4.dp), Alignment.BottomCenter) {
            BasicText(seconds, style = text(12, CadranColors.Text, FontWeight.Bold, TextAlign.Center), modifier = Modifier.background(CadranColors.Banner).padding(4.dp))
        }
        return
    }
    val veil = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(pass = PointerEventPass.Initial).consume()
            currentOnTouch()
        }
    }
    Box(modifier.fillMaxSize().then(veil), Alignment.TopCenter) {
        val accent = LocalUiAppColors.current.accent
        val shape = RoundedCornerShape(14.dp)
        // Said once as it comes, the seconds aside: they would be read again each time they change.
        Column(
            Modifier.padding(10.dp).widthIn(max = 520.dp).fillMaxWidth().background(CadranColors.Banner, shape).border(1.dp, accent, shape)
                .clickable(role = Role.Button) { currentOnTouch() }.semantics { liveRegion = LiveRegionMode.Polite }.verticalScroll(rememberScrollState()).padding(16.dp),
            Arrangement.spacedBy(6.dp),
        ) {
            BasicText(stringResource(Res.string.idle_stop_title), style = text(20, CadranColors.Text, FontWeight.ExtraBold))
            BasicText(seconds, style = text(16, accent), modifier = Modifier.semantics(mergeDescendants = true) {})
            BasicText(stringResource(Res.string.idle_stop_touch), style = text(14, CadranColors.TextSecondary))
        }
    }
}
