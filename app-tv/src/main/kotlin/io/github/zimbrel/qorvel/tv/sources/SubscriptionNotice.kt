package io.github.zimbrel.qorvel.tv.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.subscription_notice_close
import io.github.zimbrel.qorvel.resources.subscription_notice_ends
import io.github.zimbrel.qorvel.resources.subscription_notice_title
import io.github.zimbrel.qorvel.resources.subscription_notice_today
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.util.TimeZone
import kotlin.time.Instant

/**
 * Each time the app opens or comes back to the front, asks [read] for the subscriptions to tell of, and gives what it found to [onFound].
 * An opening waits for a screen where it may be told ([isOnScreen]: not an import, nor a PIN) and for the first frame of it; one made
 * on a child's profile ([isChild]) is used up without a reading, the profile in use unknown while [isChild] is null.
 */
@Composable
internal fun SubscriptionChecks(isOnScreen: Boolean, isChild: Boolean?, read: suspend () -> List<EndingSubscription>, onFound: (List<EndingSubscription>) -> Unit) {
    // Counted, not flagged: a start while the reading of the previous one is under way would find the flag already up, and that
    // reading, made before it, would stand for it. A new start replaces it.
    var starts by remember { mutableIntStateOf(0) }
    var checked by remember { mutableIntStateOf(0) }
    val found by rememberUpdatedState(onFound)
    // Each start, from the lifecycle's own events: a state read after a short stay behind may never have seen it go.
    LifecycleStartEffect(Unit) {
        starts++
        onStopOrDispose { }
    }
    LaunchedEffect(starts, isOnScreen, isChild) {
        // The start this reading is for: another one may come before it ends, and before this effect is replaced.
        val start = starts
        if (checked == start || !isOnScreen || isChild == null) return@LaunchedEffect
        if (!isChild) {
            withFrameNanos { }
            read().takeIf { it.isNotEmpty() }?.let(found)
        }
        checked = start
    }
}

/** The subscriptions that end soon, the nearest first, until OK or Back; [onShown] once it shows, for the day to be counted then. */
@Composable
internal fun SubscriptionNotice(ending: List<EndingSubscription>, onShown: () -> Unit, onClose: () -> Unit) {
    LaunchedEffect(ending) { onShown() }
    CadranDialog(onClose, Modifier.testTag(SUBSCRIPTION_NOTICE_TAG).asking(pluralStringResource(Res.plurals.subscription_notice_title, ending.size))) {
        Text(pluralStringResource(Res.plurals.subscription_notice_title, ending.size), style = MaterialTheme.typography.titleLarge)
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp)) {
            ending.forEach { Text(line(it), style = MaterialTheme.typography.bodyLarge) }
        }
        val focus = remember { FocusRequester() }
        Button(onClose, Modifier.focusRequester(focus), colors = cadranButtonColors()) { Text(stringResource(Res.string.subscription_notice_close)) }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
private fun line(ending: EndingSubscription): String = if (ending.daysLeft == 0) {
    stringResource(Res.string.subscription_notice_today, ending.sourceName)
} else {
    pluralStringResource(Res.plurals.subscription_notice_ends, ending.daysLeft, ending.sourceName, LocalFormats.current.date(ending.endsAt), ending.daysLeft)
}

/** The number of the local day [at] falls on, in the time zone the device is in now. */
internal fun localDay(at: Instant): Long {
    val millis = at.toEpochMilliseconds()
    return Math.floorDiv(millis + TimeZone.getDefault().getOffset(millis), DAY_MS)
}

private const val DAY_MS = 86_400_000L

internal const val SUBSCRIPTION_NOTICE_TAG = "subscription-notice"
